"""Stockout estimation and Critical/High/Medium/Low replenishment priority.

Pure Python (standard library only) so it can be tested without FastAPI.
The AI service is read-only: this module only calculates and explains.

Method
------
1. Daily demand rate = forecast daily demand when supplied, otherwise average
   daily sales. The basis used is always reported.
2. Stock is depleted at that constant rate. Incoming purchases add stock on
   their expected arrival day. Overdue purchases (expected date already past)
   are NOT counted, because their arrival is unknown.
3. days_until_stockout is the first moment stock reaches zero.
4. Priority compares days_until_stockout (D) with supplier lead time (L):
     Critical : out of stock, or D < L (an order placed today arrives too late)
     High     : L <= D < L + safety_buffer_days
     Medium   : L + buffer <= D < L + buffer + review_window_days
     Low      : D is later than that, or no demand is expected
   A product at or below its minimum stock level is raised to at least Medium.
5. Sensitivity: the estimate is re-run with demand +/- demand_uncertainty_pct.
   This is a what-if range, not a statistical confidence interval.
"""
from __future__ import annotations

from dataclasses import dataclass, field

PRIORITY_RANK = {"CRITICAL": 0, "HIGH": 1, "MEDIUM": 2, "LOW": 3}
DEFAULT_LEAD_TIME_DAYS = 1.0


@dataclass
class IncomingPurchase:
    quantity: float
    days_until_arrival: float  # negative = overdue


@dataclass
class StockoutConfig:
    safety_buffer_days: float = 3.0
    review_window_days: float = 7.0
    demand_uncertainty_pct: float = 20.0
    horizon_days: float = 365.0


@dataclass
class StockoutInput:
    product_id: int
    name: str
    unit: str
    current_stock: float
    avg_daily_sales: float | None = None
    forecast_daily_demand: float | None = None
    lead_time_days: float | None = None
    min_stock_level: float | None = None
    incoming: list[IncomingPurchase] = field(default_factory=list)


@dataclass
class StockoutResult:
    product_id: int
    name: str
    unit: str
    priority: str
    current_stock: float
    daily_demand_used: float
    demand_basis: str  # "forecast" | "average_sales" | "none"
    lead_time_days: float
    days_until_stockout: float | None  # None = no stockout within horizon / no demand
    days_until_stockout_without_incoming: float | None
    days_until_stockout_range: list[float | None]  # [pessimistic, optimistic]
    order_within_days: float | None
    priority_if_demand_higher: str
    incoming_counted_quantity: float
    explanation: list[str]
    warnings: list[str]


def _simulate(stock: float, rate: float, arrivals: list[tuple[float, float]], horizon: float) -> float | None:
    """Days until stock reaches zero, or None if not within horizon. rate must be > 0."""
    level = stock
    t = 0.0
    later: list[tuple[float, float]] = []
    for at, qty in sorted(arrivals):
        if at <= 0:
            level += qty
        else:
            later.append((at, qty))
    if level <= 0:
        return 0.0
    for at, qty in later:
        if at >= horizon:
            break
        depletion = t + level / rate
        if depletion < at:
            return depletion
        level -= rate * (at - t)
        t = at
        level += qty
    total = t + level / rate
    return total if total <= horizon else None


def _classify(days: float | None, lead: float, stock: float, min_stock: float | None,
              rate: float, cfg: StockoutConfig) -> tuple[str, str]:
    has_min = min_stock is not None and min_stock > 0
    below_min = has_min and stock <= (min_stock or 0)

    if rate <= 0:
        if stock <= 0 and has_min:
            return "CRITICAL", "out of stock and a minimum level is set, so the owner expects it to be stocked"
        if below_min:
            return "MEDIUM", "at or below the minimum stock level (no recent demand to estimate stockout)"
        return "LOW", "no demand expected, so no stockout is projected"

    if stock <= 0 and (days is None or days <= 0):
        return "CRITICAL", "out of stock now while demand continues"
    if days is not None and days < lead:
        return "CRITICAL", (f"stock runs out in {days:.1f} days, before a new order placed today "
                            f"could arrive ({lead:g} days)")
    high_limit = lead + cfg.safety_buffer_days
    med_limit = high_limit + cfg.review_window_days
    if days is not None and days < high_limit:
        return "HIGH", (f"stock lasts {days:.1f} days, only {days - lead:.1f} days more than the "
                        f"{lead:g}-day lead time (safety buffer is {cfg.safety_buffer_days:g} days)")
    if days is not None and days < med_limit:
        return "MEDIUM", f"stock lasts {days:.1f} days; reorder within the next review window"
    if below_min:
        return "MEDIUM", "stock covers demand for a long time but is at or below the minimum stock level"
    if days is None:
        return "LOW", f"no stockout expected within {cfg.horizon_days:g} days"
    return "LOW", f"stock lasts {days:.1f} days, comfortably beyond lead time plus buffer"


def _r(x: float | None) -> float | None:
    return None if x is None else round(x, 2)


def analyze_product(p: StockoutInput, cfg: StockoutConfig) -> StockoutResult:
    warnings: list[str] = []
    expl: list[str] = []

    # 1. demand rate
    if p.forecast_daily_demand is not None:
        rate, basis = p.forecast_daily_demand, "forecast"
    elif p.avg_daily_sales is not None:
        rate, basis = p.avg_daily_sales, "average_sales"
    else:
        rate, basis = 0.0, "none"
    if basis == "none" or rate <= 0:
        rate = max(rate, 0.0)
        warnings.append("No sales or forecast demand available; stockout cannot be estimated from demand.")
    if p.forecast_daily_demand is not None and p.avg_daily_sales is not None:
        hi = max(p.forecast_daily_demand, p.avg_daily_sales)
        if hi > 0 and abs(p.forecast_daily_demand - p.avg_daily_sales) / hi > 0.5:
            warnings.append(
                f"Forecast demand ({p.forecast_daily_demand:g}/day) differs from average sales "
                f"({p.avg_daily_sales:g}/day) by more than 50%; check for a seasonal or data issue.")

    # 2. lead time
    if p.lead_time_days is None:
        lead = DEFAULT_LEAD_TIME_DAYS
        warnings.append(f"No supplier lead time recorded; assumed {lead:g} day.")
    else:
        lead = p.lead_time_days

    # 3. incoming purchases
    arrivals: list[tuple[float, float]] = []
    for inc in p.incoming:
        if inc.days_until_arrival < 0:
            warnings.append(f"Overdue purchase of {inc.quantity:g} {p.unit} (expected "
                            f"{abs(inc.days_until_arrival):g} days ago) was not counted as incoming stock.")
        elif inc.quantity > 0:
            arrivals.append((inc.days_until_arrival, inc.quantity))
    counted = sum(q for _, q in arrivals)

    # 4. estimate
    if rate > 0:
        days = _simulate(p.current_stock, rate, arrivals, cfg.horizon_days)
        no_inc = p.current_stock / rate
        no_inc = no_inc if no_inc <= cfg.horizon_days else None
        u = cfg.demand_uncertainty_pct / 100.0
        pess = _simulate(p.current_stock, rate * (1 + u), arrivals, cfg.horizon_days)
        opt_rate = rate * (1 - u)
        opt = _simulate(p.current_stock, opt_rate, arrivals, cfg.horizon_days) if opt_rate > 0 else None
        rng = [_r(pess), _r(opt)]
        pr_high, _ = _classify(pess, lead, p.current_stock, p.min_stock_level, rate * (1 + u), cfg)
    else:
        days, no_inc, rng = None, None, [None, None]
        pr_high = None

    priority, reason = _classify(days, lead, p.current_stock, p.min_stock_level, rate, cfg)
    if pr_high is None:
        pr_high = priority

    # 5. explanation
    if rate > 0:
        label = "forecast demand" if basis == "forecast" else "average daily sales"
        expl.append(f"Stock is {p.current_stock:g} {p.unit}; {label} is {rate:g} {p.unit}/day, "
                    f"so stock alone lasts {_r(p.current_stock / rate)} days.")
    else:
        expl.append(f"Stock is {p.current_stock:g} {p.unit} and no demand rate is available.")
    if arrivals:
        parts = ", ".join(f"{q:g} {p.unit} in {d:g} days" for d, q in sorted(arrivals))
        expl.append(f"Incoming purchases counted: {parts}.")
        if rate > 0 and days is not None:
            expl.append(f"With incoming stock, the estimate is {days:.1f} days until stockout.")
    else:
        expl.append("No valid incoming purchases are counted.")
    expl.append(f"Supplier lead time is {lead:g} days.")
    expl.append(f"Priority {priority}: {reason}.")
    if rate > 0 and pr_high != priority:
        expl.append(f"Sensitivity: if demand were {cfg.demand_uncertainty_pct:g}% higher, "
                    f"priority would become {pr_high}.")

    order_in = max(0.0, days - lead) if (days is not None and rate > 0) else None
    return StockoutResult(
        product_id=p.product_id, name=p.name, unit=p.unit, priority=priority,
        current_stock=p.current_stock, daily_demand_used=_r(rate) or 0.0, demand_basis=basis,
        lead_time_days=lead, days_until_stockout=_r(days),
        days_until_stockout_without_incoming=_r(no_inc), days_until_stockout_range=rng,
        order_within_days=_r(order_in), priority_if_demand_higher=pr_high,
        incoming_counted_quantity=counted, explanation=expl, warnings=warnings,
    )
