"""Replenishment simulator for the Prompt 28 research experiments.

Compares three procurement policies on identical demand and identical
lead-time random draws (common random numbers):

  A  FixedThreshold        - fixed minimum-stock rule of thumb
  B  SalesRateLeadTime     - trailing sales rate x supplier lead time + safety stock
  C  CapiAdapter           - wraps the project's real CAPI engine (Prompt 20)

IMPORTANT: this module contains NO CAPI logic. Policy C only runs if the real
CAPI engine is supplied as a callable. Without it, C is reported as NOT RUN.

CAPI callable contract:  fn(ctx: dict) -> dict
  ctx keys: t, history (np.ndarray of past daily demand), on_hand, on_order,
            unit_cost, unit_price, lead_time_mean, lead_time_sd,
            shelf_life_days (None if non-perishable), units_expiring_soon
  returns:  {"order_qty": float, "forecast": float | None}
            forecast = expected demand for the NEXT day (used for forecast error)

Event order each day t: arrivals -> expiry -> sales (FIFO) -> holding cost ->
policy decision -> order placed (arrives start of day t + lead time).
Unmet demand is lost (no backorders). Metrics count only days >= warmup.
"""
from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Callable, Optional

import numpy as np

RAW_KEYS = [
    "demand_units", "sold_units", "unmet_units", "stockout_days", "sku_days",
    "abs_err", "signed_err", "fc_demand", "fc_n",
    "purchase_spend", "order_fixed_cost", "orders", "received_units",
    "holding_cost", "wasted_units", "wasted_cost",
    "inv_value_sum", "cogs", "lost_margin",
]


@dataclass(frozen=True)
class SkuParams:
    sku: str
    unit_cost: float
    unit_price: float
    lead_time_mean: float            # planner's ESTIMATE of supplier lead time (days)
    lead_time_sd: float
    shelf_life_days: Optional[int] = None
    holding_rate_annual: float = 0.20  # ASSUMPTION unless supplied: fraction of unit cost per year
    order_fixed_cost: float = 0.0
    actual_lt_mean: Optional[float] = None  # realised lead time; defaults to the estimate
    actual_lt_sd: Optional[float] = None


class FixedThreshold:
    """Policy A: order a fixed quantity when inventory position <= fixed minimum.
    Min/qty are set once from the warm-up window and never updated."""
    name = "A_fixed_threshold"

    def __init__(self, threshold_days: float = 7, order_days: float = 14):
        self.threshold_days, self.order_days = threshold_days, order_days
        self.min_stock = self.qty = 1

    def reset(self, warmup, p):
        avg = float(np.mean(warmup))
        self.min_stock = max(1, math.ceil(avg * self.threshold_days))
        self.qty = max(1, math.ceil(avg * self.order_days))

    def decide(self, t, history, on_hand, on_order, p, expiring):
        return self.qty if on_hand + on_order <= self.min_stock else 0

    def forecast(self, history):
        return None  # A has no forecasting component -> error not applicable


class SalesRateLeadTime:
    """Policy B: reorder point = rate*L + z*sigma_L; order up to rate*(L+R) + z*sigma_L."""
    name = "B_sales_rate_lead_time"

    def __init__(self, window: int = 28, z: float = 1.65, review_days: int = 1):
        self.window, self.z, self.review_days = window, z, review_days
        self._warm = np.zeros(1)

    def reset(self, warmup, p):
        self._warm = np.asarray(warmup, float)

    def _stats(self, history):
        h = history if len(history) >= 7 else np.concatenate([self._warm, history])
        w = h[-self.window:]
        return float(np.mean(w)), float(np.std(w))

    def decide(self, t, history, on_hand, on_order, p, expiring):
        rate, sd = self._stats(history)
        L = p.lead_time_mean
        sigma = math.sqrt(L * sd ** 2 + (rate * p.lead_time_sd) ** 2)
        reorder_point = rate * L + self.z * sigma
        target = rate * (L + self.review_days) + self.z * sigma
        pos = on_hand + on_order
        return max(0.0, target - pos) if pos <= reorder_point else 0

    def forecast(self, history):
        return self._stats(history)[0]


class CapiAdapter:
    """Policy C: delegates to the real CAPI engine; contains no CAPI logic itself."""
    name = "C_capi"

    def __init__(self, fn: Callable[[dict], dict]):
        self.fn = fn
        self._next_forecast: Optional[float] = None

    def reset(self, warmup, p):
        self._next_forecast = None

    def decide(self, t, history, on_hand, on_order, p, expiring):
        out = self.fn({
            "t": t, "history": history, "on_hand": on_hand, "on_order": on_order,
            "unit_cost": p.unit_cost, "unit_price": p.unit_price,
            "lead_time_mean": p.lead_time_mean, "lead_time_sd": p.lead_time_sd,
            "shelf_life_days": p.shelf_life_days, "units_expiring_soon": expiring,
        })
        self._next_forecast = out.get("forecast")
        return float(out.get("order_qty", 0.0))

    def forecast(self, history):
        return self._next_forecast  # made at end of previous day; None on first day


def simulate(demand, p: SkuParams, policy, seed: int, warmup: int = 28) -> dict:
    """Simulate one SKU under one policy; return raw (additive) metrics."""
    demand = np.asarray(demand, float)
    T = len(demand)
    if T <= warmup + 1:
        raise ValueError("series too short for warm-up")
    rng = np.random.default_rng(seed)
    mu = p.actual_lt_mean if p.actual_lt_mean is not None else p.lead_time_mean
    sd = p.actual_lt_sd if p.actual_lt_sd is not None else p.lead_time_sd
    lt = np.maximum(1, np.rint(rng.normal(mu, sd, T))).astype(int)  # same for every policy

    policy.reset(demand[:warmup], p)
    shelf = p.shelf_life_days if p.shelf_life_days else math.inf
    hold_daily = p.unit_cost * p.holding_rate_annual / 365.0
    start = math.ceil(float(np.mean(demand[:warmup])) * (p.lead_time_mean + 7))
    batches = [[start, warmup + shelf]]          # [qty, expiry_day]
    pipeline: list = []                          # (arrival_day, qty)
    m = dict.fromkeys(RAW_KEYS, 0.0)

    for t in range(warmup, T):
        for arr, q in [x for x in pipeline if x[0] <= t]:
            batches.append([q, t + shelf])
            m["received_units"] += q
        pipeline = [x for x in pipeline if x[0] > t]
        batches.sort(key=lambda b: b[1])
        expired = sum(b[0] for b in batches if b[1] <= t)
        batches = [b for b in batches if b[1] > t]
        m["wasted_units"] += expired
        m["wasted_cost"] += expired * p.unit_cost

        d = demand[t]
        f = policy.forecast(demand[:t])
        if f is not None:
            m["abs_err"] += abs(f - d)
            m["signed_err"] += f - d
            m["fc_demand"] += d
            m["fc_n"] += 1

        need, sold = d, 0.0
        for b in batches:
            take = min(b[0], need)
            b[0] -= take
            need -= take
            sold += take
            if need <= 0:
                break
        batches = [b for b in batches if b[0] > 0]
        unmet = d - sold
        on_hand = sum(b[0] for b in batches)
        m["demand_units"] += d
        m["sold_units"] += sold
        m["unmet_units"] += unmet
        m["stockout_days"] += 1 if unmet > 0 else 0
        m["sku_days"] += 1
        m["holding_cost"] += on_hand * hold_daily
        m["inv_value_sum"] += on_hand * p.unit_cost
        m["cogs"] += sold * p.unit_cost
        m["lost_margin"] += unmet * (p.unit_price - p.unit_cost)

        on_order = sum(q for _, q in pipeline)
        expiring = sum(b[0] for b in batches if b[1] - t <= 2)
        q = math.ceil(max(0.0, policy.decide(t, demand[:t + 1], on_hand, on_order, p, expiring)))
        if q > 0:
            pipeline.append((t + int(lt[t]), q))
            m["purchase_spend"] += q * p.unit_cost
            m["order_fixed_cost"] += p.order_fixed_cost
            m["orders"] += 1
    return m


def aggregate(raws: list) -> dict:
    """Sum raw metrics across SKUs (so ratios are volume-weighted)."""
    out = dict.fromkeys(RAW_KEYS, 0.0)
    for r in raws:
        for k in RAW_KEYS:
            out[k] += r[k]
    out["n_skus"] = len(raws)
    return out


def derive(raw: dict) -> dict:
    """Turn summed raw metrics into the six evaluation criteria."""
    nan = float("nan")
    dem = raw["demand_units"]
    days_per_sku = raw["sku_days"] / max(raw["n_skus"], 1)
    avg_inv = raw["inv_value_sum"] / days_per_sku if days_per_sku else nan
    return {
        # 1 forecasting error (nan when the policy has no forecaster)
        "wape": raw["abs_err"] / raw["fc_demand"] if raw["fc_n"] and raw["fc_demand"] else nan,
        "bias": raw["signed_err"] / raw["fc_demand"] if raw["fc_n"] and raw["fc_demand"] else nan,
        # 2 stockout
        "lost_sales_rate": raw["unmet_units"] / dem if dem else nan,
        "stockout_day_rate": raw["stockout_days"] / raw["sku_days"],
        # 3 procurement cost (purchase spend + fixed per-order cost)
        "procurement_cost": raw["purchase_spend"] + raw["order_fixed_cost"],
        "orders": raw["orders"],
        # 4 holding cost
        "holding_cost": raw["holding_cost"],
        # 5 wastage
        "wastage_rate": raw["wasted_units"] / raw["received_units"] if raw["received_units"] else 0.0,
        "wastage_cost": raw["wasted_cost"],
        # 6 working capital: average inventory value and annualised turnover (COGS / avg inventory)
        "avg_inventory_value": avg_inv,
        "inventory_turnover": (raw["cogs"] / avg_inv) * (365.0 / days_per_sku) if avg_inv else nan,
        # context
        "lost_margin": raw["lost_margin"],
    }
