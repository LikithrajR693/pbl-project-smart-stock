"""CAPI - Context-Aware Procurement Intelligence (methodology CAPI-RAPS-1.0).

Pure functions, no I/O, no database writes, no supplier orders. The output is
advisory: `requires_owner_approval` is always True and `orders_placed` is 0.

Pipeline per product
--------------------
1. Demand      forecast (or recent average) x seasonal adjustment
                 seasonal_factor = 1 + uplift% x confidence   (skipped when the
                 forecast already includes seasonality, to avoid double counting)
2. Lead time   effective_lead = lead x (1 + reliability_lead_buffer x (1 - reliability))
3. Coverage    days until stockout, arrival-aware for open purchase orders
4. Quantity    target = max(min_stock, demand x (effective_lead + cover_days_used) + safety)
                 need   = target - (stock + incoming)
                 then: order multiple / MOQ -> storage cap -> shelf-life cap -> budget
                 cover_days_used grows when prices are rising (buy ahead) and
                 shrinks when they are falling, scaled by price confidence.
5. Timing      deadline = coverage - effective_lead   (<= 0 means order now)
6. RAPS        0..100, built only from normalized (0..1) factors:
                 stockout  = clamp((H - coverage) / H),  H = effective_lead + high_buffer_days
                 context   = weighted mean of demand_risk, price_risk, supplier_risk
                 urgency   = stockout + (1 - stockout) x context_influence x context
                 damping   = 1 - (p_exp x expiry + p_bud x budget + p_sto x storage)
                 RAPS      = 100 x urgency x damping
7. Priority    base priority from stock coverage vs lead time (the original
                 Critical/High/Medium/Low rules); RAPS may escalate it up to HIGH
                 but never to CRITICAL and never lowers it.
8. Budget      spent in priority order (CRITICAL first, then RAPS descending).

Confidence is a heuristic data-completeness score, not a statistical probability.
"""
from __future__ import annotations

import math
from dataclasses import dataclass
from datetime import timedelta
from typing import Optional

from app.schemas.procurement import (
    Action,
    CAPIConfig,
    CAPIRequest,
    CAPIResponse,
    CAPISummary,
    Priority,
    ProductContext,
    QuantityBreakdown,
    Recommendation,
    ScoreComponents,
)

METHODOLOGY_VERSION = "CAPI-RAPS-1.0"
_RANK = {Priority.LOW: 0, Priority.MEDIUM: 1, Priority.HIGH: 2, Priority.CRITICAL: 3}
_BY_RANK = {v: k for k, v in _RANK.items()}


# ---------------------------------------------------------------- helpers
def _clamp(x: float, lo: float = 0.0, hi: float = 1.0) -> float:
    return max(lo, min(hi, x))


def _max_priority(a: Priority, b: Priority) -> Priority:
    return _BY_RANK[max(_RANK[a], _RANK[b])]


def _ceil_mult(x: float, m: float) -> float:
    return round(math.ceil(x / m - 1e-9) * m, 3)


def _floor_mult(x: float, m: float) -> float:
    return round(math.floor(x / m + 1e-9) * m, 3) if x > 0 else 0.0


def _n(x: float) -> str:
    return f"{x:,.2f}".rstrip("0").rstrip(".")


# ------------------------------------------------------------ draft stage
@dataclass
class _Draft:
    p: ProductContext
    demand: float
    demand_basis: str
    season_factor: float
    reliability: float
    eff_lead: float
    coverage: Optional[float]
    incoming_after_stockout: bool
    position: float
    safety: float
    cover_used: float
    target: float
    raw_need: float
    q_rounded: float
    q_storage: float
    q_shelf: float
    q_pre_budget: float
    components: ScoreComponents
    raps: float
    coverage_priority: Priority
    priority: Priority
    price_conf: float
    price_rising: bool
    price_falling: bool
    expiry_units_at_risk: float
    constraints: list[str]
    assumptions: list[str]
    uncertainty: list[str]


def _cap(q: float, room: float, p: ProductContext, msg: str, constraints: list[str]) -> float:
    """Reduce q to `room` (floored to the order multiple) and record why."""
    if q <= room + 1e-9:
        return q
    new_q = _floor_mult(max(room, 0.0), p.order_multiple)
    if new_q < p.min_order_quantity:
        new_q = 0.0
    constraints.append(f"{msg}: reduced from {_n(q)} to {_n(new_q)} {p.unit}")
    return new_q


def _coverage_priority(p: ProductContext, demand: float, coverage: Optional[float],
                       eff_lead: float, cfg: CAPIConfig) -> Priority:
    if demand > 0 and coverage is not None:
        if p.current_stock <= 0 or coverage < eff_lead:
            pr = Priority.CRITICAL
        elif coverage < eff_lead + cfg.high_buffer_days:
            pr = Priority.HIGH
        elif coverage < eff_lead + cfg.medium_buffer_days:
            pr = Priority.MEDIUM
        else:
            pr = Priority.LOW
    else:
        pr = Priority.HIGH if (p.current_stock <= 0 and p.min_stock_level > 0) else Priority.LOW
    if p.min_stock_level > 0 and p.current_stock <= p.min_stock_level:
        pr = _max_priority(pr, Priority.MEDIUM)
    return pr


def _evaluate(p: ProductContext, cfg: CAPIConfig, budget: Optional[float]) -> _Draft:
    assumptions: list[str] = []
    uncertainty: list[str] = []
    constraints: list[str] = []

    # 1. demand ---------------------------------------------------------
    if p.forecast_daily_demand is not None:
        base, basis = p.forecast_daily_demand, "forecast"
    else:
        base, basis = p.avg_daily_sales, "recent_average"
        assumptions.append("No forecast supplied; used recent average daily sales as the demand estimate")
        uncertainty.append("Demand is based on recent average sales, not a forecast")
    if p.history_days < 14:
        uncertainty.append(f"Only {p.history_days} day(s) of sales history; demand estimate is weak")

    season_factor = 1.0
    if p.seasonal_uplift_pct is not None:
        sconf = p.seasonal_confidence
        if sconf is None:
            sconf = cfg.default_seasonal_confidence
            assumptions.append(f"Seasonal confidence not supplied; assumed {_n(sconf)}")
        if sconf < 0.5:
            uncertainty.append("Seasonal signal has low confidence")
        if p.forecast_includes_seasonality:
            assumptions.append("Forecast already includes seasonality; seasonal uplift not applied again")
        else:
            season_factor = max(0.0, 1.0 + (p.seasonal_uplift_pct / 100.0) * sconf)
    demand = base * season_factor

    # 2. supplier reliability and effective lead time --------------------
    rel = p.supplier_reliability
    if rel is None:
        rel = cfg.default_reliability
        assumptions.append(f"Supplier reliability not supplied; assumed {_n(rel)}")
        uncertainty.append("Supplier reliability is an assumption")
    eff_lead = p.lead_time_days * (1.0 + cfg.reliability_lead_buffer * (1.0 - rel))

    # 3. coverage (arrival-aware) ---------------------------------------
    coverage: Optional[float] = None
    incoming_after = False
    if demand > 0:
        cov0 = p.current_stock / demand
        coverage = cov0
        if p.incoming_quantity > 0:
            eta = p.incoming_eta_days
            if eta is None:
                eta = p.lead_time_days
                assumptions.append("Open order has no ETA; assumed it arrives after one lead time")
            if eta <= cov0:
                coverage = (p.current_stock + p.incoming_quantity) / demand
            else:
                incoming_after = True
    position = p.current_stock + p.incoming_quantity

    # 4. price adjustment of cover ---------------------------------------
    pct = p.price_change_pct
    pconf = 0.0
    price_rising = price_falling = False
    cover_used = cfg.cover_days
    if pct is not None:
        pconf = p.price_confidence
        if pconf is None:
            pconf = (cfg.default_forecast_price_confidence if p.price_trend_is_forecast
                     else cfg.default_observed_price_confidence)
            assumptions.append(f"Price confidence not supplied; assumed {_n(pconf)}")
        if p.price_trend_is_forecast:
            uncertainty.append("Price movement is a forecast, not a confirmed market price")
        if pct >= cfg.price_action_threshold_pct:
            price_rising = True
            extra = min(cfg.max_buy_ahead_fraction, (pct / 100.0) * cfg.price_buy_ahead_gain * pconf)
            cover_used = cfg.cover_days * (1.0 + extra)
        elif pct <= -cfg.price_action_threshold_pct:
            price_falling = True
            less = min(cfg.max_defer_fraction, (abs(pct) / 100.0) * cfg.price_buy_ahead_gain * pconf)
            cover_used = cfg.cover_days * (1.0 - less)

    # 5. target level and raw need ---------------------------------------
    if p.demand_std_daily is not None:
        safety = cfg.service_level_z * p.demand_std_daily * math.sqrt(max(eff_lead, 1.0))
    else:
        safety = cfg.safety_stock_factor * demand * eff_lead
    target = max(p.min_stock_level, demand * (eff_lead + cover_used) + safety)
    raw_need = max(0.0, target - position)

    # 6. rounding and hard caps ------------------------------------------
    q = 0.0
    if raw_need > 1e-9:
        q = _ceil_mult(max(raw_need, p.min_order_quantity), p.order_multiple)
    q_rounded = q
    if p.max_storage_quantity is not None and q > 0:
        q = _cap(q, p.max_storage_quantity - position, p, "Storage capacity", constraints)
    q_storage = q
    if p.shelf_life_days is not None and q > 0:
        sellable = demand * p.shelf_life_days * cfg.shelf_life_usable_fraction
        q = _cap(q, sellable - position, p, "Shelf life (stock must sell before expiry)", constraints)
    q_shelf = q

    # 7. normalized risk components --------------------------------------
    horizon = eff_lead + cfg.high_buffer_days
    if demand <= 0 or coverage is None:
        stockout_risk = 0.0
    elif horizon <= 0:
        stockout_risk = 1.0 if coverage <= 0 else 0.0
    else:
        stockout_risk = _clamp((horizon - coverage) / horizon)

    growth = (demand / p.avg_daily_sales - 1.0) if p.avg_daily_sales > 0 else 0.0
    demand_risk = _clamp(max(0.0, growth) / cfg.demand_growth_cap)
    price_risk = _clamp(max(0.0, pct or 0.0) / cfg.price_trend_cap_pct * pconf)
    supplier_risk = _clamp(1.0 - rel)

    expiry_existing = 0.0
    units_at_risk = 0.0
    if p.nearest_expiry_days is not None:
        exp_qty = p.expiring_quantity
        if exp_qty is None:
            exp_qty = p.current_stock
            assumptions.append("Expiring quantity not supplied; assumed all current stock expires on the nearest date")
        if exp_qty > 0:
            units_at_risk = max(0.0, exp_qty - demand * p.nearest_expiry_days)
            expiry_existing = _clamp(units_at_risk / exp_qty)
            if units_at_risk > 0:
                uncertainty.append("Part of current stock may expire unsold")
    expiry_new = 0.0
    if p.shelf_life_days is not None and q > 0:
        expiry_new = 1.0 if demand <= 0 else _clamp(((position + q) / demand) / p.shelf_life_days)
    expiry_risk = max(expiry_existing, expiry_new)

    raw_cost = q_shelf * p.unit_cost
    if budget is None:
        budget_pressure = 0.0
    elif budget <= 0:
        budget_pressure = 1.0 if raw_cost > 0 else 0.0
    else:
        budget_pressure = _clamp(raw_cost / budget)
    storage_pressure = 0.0
    if p.max_storage_quantity is not None:
        storage_pressure = _clamp((position + q_rounded) / p.max_storage_quantity)

    # 8. RAPS --------------------------------------------------------------
    wsum = cfg.weight_demand + cfg.weight_price + cfg.weight_supplier
    context = (cfg.weight_demand * demand_risk + cfg.weight_price * price_risk
               + cfg.weight_supplier * supplier_risk) / wsum
    urgency = stockout_risk + (1.0 - stockout_risk) * cfg.context_influence * context
    damping = 1.0 - (cfg.penalty_expiry * expiry_risk + cfg.penalty_budget * budget_pressure
                     + cfg.penalty_storage * storage_pressure)
    raps = round(100.0 * _clamp(urgency) * _clamp(damping), 2)

    # 9. priority -----------------------------------------------------------
    cov_pr = _coverage_priority(p, demand, coverage, eff_lead, cfg)
    priority = cov_pr
    if raw_need > 1e-9:
        if raps >= cfg.raps_high_threshold:
            priority = _max_priority(priority, Priority.HIGH)
        elif raps >= cfg.raps_medium_threshold:
            priority = _max_priority(priority, Priority.MEDIUM)

    comps = ScoreComponents(
        stockout_risk=round(stockout_risk, 4), demand_risk=round(demand_risk, 4),
        price_risk=round(price_risk, 4), supplier_risk=round(supplier_risk, 4),
        expiry_risk=round(expiry_risk, 4), budget_pressure=round(budget_pressure, 4),
        storage_pressure=round(storage_pressure, 4),
    )
    return _Draft(
        p=p, demand=demand, demand_basis=basis, season_factor=season_factor, reliability=rel,
        eff_lead=eff_lead, coverage=coverage, incoming_after_stockout=incoming_after,
        position=position, safety=safety, cover_used=cover_used, target=target, raw_need=raw_need,
        q_rounded=q_rounded, q_storage=q_storage, q_shelf=q_shelf, q_pre_budget=q_shelf,
        components=comps, raps=raps, coverage_priority=cov_pr, priority=priority,
        price_conf=pconf, price_rising=price_rising, price_falling=price_falling,
        expiry_units_at_risk=units_at_risk, constraints=constraints,
        assumptions=assumptions, uncertainty=uncertainty,
    )


# --------------------------------------------------------- finalize stage
def _confidence(d: _Draft, cfg: CAPIConfig) -> tuple[float, str]:
    p = d.p
    score = 0.30
    score += 0.30 if p.forecast_daily_demand is not None else 0.0
    score += 0.25 * min(1.0, p.history_days / 28.0)
    score += 0.15 if p.supplier_reliability is not None else 0.0
    if p.price_trend_is_forecast and (d.price_rising or d.price_falling):
        score -= 0.10
    if p.seasonal_uplift_pct is not None and not p.forecast_includes_seasonality:
        sconf = p.seasonal_confidence if p.seasonal_confidence is not None else cfg.default_seasonal_confidence
        if sconf < 0.5:
            score -= 0.10
    score = round(_clamp(score), 2)
    return score, ("LOW" if score < 0.4 else "MEDIUM" if score < 0.7 else "HIGH")


def _finalize(d: _Draft, q_final: float, as_of, cfg: CAPIConfig) -> Recommendation:
    p = d.p
    constraints = list(d.constraints)
    deadline: Optional[float] = None
    if d.coverage is not None:
        deadline = round(d.coverage - d.eff_lead, 2)

    # action ---------------------------------------------------------------
    if q_final <= 0:
        if d.raw_need > 1e-9:
            action = Action.CONSTRAINED
        elif d.coverage_priority == Priority.CRITICAL and p.incoming_quantity > 0:
            action = Action.EXPEDITE_INCOMING
        else:
            action = Action.NO_ACTION
    elif deadline is None:
        action = Action.ORDER_NOW if p.current_stock <= p.min_stock_level else Action.PLAN_ORDER
    elif deadline <= 0 or d.price_rising:
        action = Action.ORDER_NOW
    elif d.price_falling and deadline > cfg.order_soon_days:
        action = Action.DEFER
    elif deadline <= cfg.order_soon_days:
        action = Action.ORDER_SOON
    else:
        action = Action.PLAN_ORDER

    order_by = None
    if q_final > 0:
        order_by = as_of if action == Action.ORDER_NOW or deadline is None else \
            as_of + timedelta(days=max(0, math.floor(deadline)))
    stockout_date = None
    if d.coverage is not None and d.demand > 0:
        stockout_date = as_of + timedelta(days=math.floor(d.coverage))

    cost = round(q_final * p.unit_cost, 2)
    conf, label = _confidence(d, cfg)

    # reasons (plain language, every number comes from the inputs above) ----
    u = p.unit
    reasons: list[str] = []
    if d.demand > 0 and d.coverage is not None:
        gap = d.eff_lead - d.coverage
        line = (f"Stock of {_n(p.current_stock)} {u} covers about {_n(d.coverage)} days at "
                f"{_n(d.demand)} {u}/day; delivery takes about {_n(d.eff_lead)} days")
        if gap > 0:
            line += f", so stock is projected to run out about {_n(gap)} days before a new order could arrive."
        else:
            line += f", leaving about {_n(-gap)} days before an order must be placed."
        reasons.append(line)
    elif p.current_stock <= 0:
        reasons.append("The product is out of stock and no demand estimate is available.")
    else:
        reasons.append(f"No demand is expected; stock is {_n(p.current_stock)} {u}.")
    if p.min_stock_level > 0 and p.current_stock <= p.min_stock_level:
        reasons.append(f"Stock is at or below the minimum level of {_n(p.min_stock_level)} {u}.")
    if d.demand_basis == "forecast":
        reasons.append(f"Demand uses the forecast of {_n(p.forecast_daily_demand or 0)} {u}/day.")
    if d.season_factor != 1.0 and p.seasonal_uplift_pct is not None:
        event = f" for {p.seasonal_event}" if p.seasonal_event else ""
        reasons.append(f"Seasonal adjustment{event}: {p.seasonal_uplift_pct:+.0f}% scaled by confidence "
                       f"gives a demand factor of {_n(d.season_factor)}.")
    if p.price_change_pct is not None and (d.price_rising or d.price_falling):
        kind = "forecast" if p.price_trend_is_forecast else "observed"
        src = f" (source: {p.price_trend_source})" if p.price_trend_source else ""
        if d.price_rising:
            reasons.append(f"The {kind} price change is {p.price_change_pct:+.1f}%{src}; buying ahead raises the "
                           f"target cover from {_n(cfg.cover_days)} to {_n(d.cover_used)} days.")
        else:
            reasons.append(f"The {kind} price change is {p.price_change_pct:+.1f}%{src}; target cover is trimmed "
                           f"from {_n(cfg.cover_days)} to {_n(d.cover_used)} days and the order can wait.")
    if d.reliability < 1.0:
        reasons.append(f"Supplier reliability {_n(d.reliability)} extends the lead time from "
                       f"{_n(p.lead_time_days)} to {_n(d.eff_lead)} days.")
    if p.incoming_quantity > 0:
        if d.incoming_after_stockout:
            reasons.append(f"An open order of {_n(p.incoming_quantity)} {u} arrives after the projected stockout.")
        else:
            reasons.append(f"An open order of {_n(p.incoming_quantity)} {u} is counted toward stock.")
    if d.raw_need > 1e-9:
        reasons.append(f"Target stock is {_n(d.target)} {u} (demand x (lead + cover) + safety stock "
                       f"{_n(d.safety)}); position is {_n(d.position)} {u}, so the shortfall is {_n(d.raw_need)} {u}.")
    else:
        reasons.append(f"Stock position of {_n(d.position)} {u} already meets the target of {_n(d.target)} {u}.")
    if d.expiry_units_at_risk > 0:
        reasons.append(f"About {_n(d.expiry_units_at_risk)} {u} of current stock may expire before it sells.")
    reasons.append(f"Priority {d.priority.value} (stock coverage rule: {d.coverage_priority.value}); "
                   f"RAPS {d.raps:.1f}/100.")

    if q_final < d.q_pre_budget:
        constraints.append(f"Budget: reduced from {_n(d.q_pre_budget)} to {_n(q_final)} {u}")
    uncertainty = list(d.uncertainty)
    uncertainty.append("Advisory only: the owner must approve and place any supplier order")

    bd = QuantityBreakdown(
        demand_per_day=round(d.demand, 4), effective_lead_time_days=round(d.eff_lead, 3),
        days_until_stockout=None if d.coverage is None else round(d.coverage, 3),
        inventory_position=round(d.position, 3), safety_stock=round(d.safety, 3),
        cover_days_used=round(d.cover_used, 3), target_stock_level=round(d.target, 3),
        raw_need=round(d.raw_need, 3), after_rounding=d.q_rounded, after_storage_cap=d.q_storage,
        after_shelf_life_cap=d.q_shelf, after_budget_cap=q_final, final_quantity=q_final,
    )
    data_used = {
        "demand_basis": d.demand_basis, "demand_per_day": round(d.demand, 4),
        "history_days": p.history_days, "lead_time_days": p.lead_time_days,
        "supplier_reliability": round(d.reliability, 3), "unit_cost": p.unit_cost,
        "price_change_pct": p.price_change_pct, "price_source": p.price_trend_source,
        "price_is_forecast": p.price_trend_is_forecast, "seasonal_event": p.seasonal_event,
        "seasonal_uplift_pct": p.seasonal_uplift_pct, "incoming_quantity": p.incoming_quantity,
        "as_of_date": as_of.isoformat(),
    }
    return Recommendation(
        product_id=p.product_id, name=p.name, unit=p.unit, priority=d.priority, action=action,
        raps=d.raps, components=d.components, recommended_quantity=q_final, estimated_cost=cost,
        order_by_date=order_by, days_until_order_deadline=deadline, expected_stockout_date=stockout_date,
        confidence=conf, confidence_label=label, reasons=reasons, constraints_applied=constraints,
        uncertainty=uncertainty, assumptions=list(d.assumptions), data_used=data_used, breakdown=bd,
    )


# ------------------------------------------------------------------ entry
def run_capi(req: CAPIRequest) -> CAPIResponse:
    cfg = req.config
    budget = req.available_budget
    drafts = [_evaluate(p, cfg, budget) for p in req.products]

    # Budget is spent CRITICAL first, then by RAPS (highest first), then by name.
    order = sorted(range(len(drafts)),
                   key=lambda i: (-_RANK[drafts[i].priority], -drafts[i].raps, drafts[i].p.name.lower()))
    final_q = [0.0] * len(drafts)
    remaining = budget
    for i in order:
        d = drafts[i]
        q = d.q_pre_budget
        if q > 0 and remaining is not None:
            cost = q * d.p.unit_cost
            if cost > remaining + 1e-9:
                q = _floor_mult(remaining / d.p.unit_cost, d.p.order_multiple)
                if q < d.p.min_order_quantity:
                    q = 0.0
            remaining -= q * d.p.unit_cost
        final_q[i] = q

    items = [_finalize(d, final_q[i], req.as_of_date, cfg) for i, d in enumerate(drafts)]
    items.sort(key=lambda r: (-_RANK[r.priority], -r.raps, r.name.lower()))

    total = round(sum(r.estimated_cost for r in items), 2)
    by_pr = {k.value: 0 for k in Priority}
    by_act = {k.value: 0 for k in Action}
    for r in items:
        by_pr[r.priority.value] += 1
        by_act[r.action.value] += 1
    summary = CAPISummary(
        products_evaluated=len(items),
        products_to_order=sum(1 for r in items if r.recommended_quantity > 0),
        total_estimated_cost=total,
        available_budget=budget,
        budget_remaining=None if budget is None else round(budget - total, 2),
        by_priority=by_pr, by_action=by_act,
    )
    return CAPIResponse(
        methodology_version=METHODOLOGY_VERSION, as_of_date=req.as_of_date, store_id=req.store_id,
        summary=summary, items=items, config_used=cfg,
    )
