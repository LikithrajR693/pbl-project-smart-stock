"""Datasets for the Prompt 28 experiments.

Every Scenario carries a `provenance` label:
  "SYNTHETIC" - generated here; all parameters are ASSUMPTIONS listed in `assumptions`
  "REAL"      - daily demand aggregated from a user-supplied transaction CSV;
                costs / lead times / shelf life are still ASSUMED unless the CSV has them.

No real dataset is bundled or downloaded (no network in this environment).
Real-data caveat: recorded sales are not true demand (stockout days under-report
it), and zero-filled gaps assume the item was on offer.
"""
from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

from .simulator import SkuParams

SYNTHETIC_KINDS = ["stable", "seasonal_trend", "promo_spikes", "intermittent",
                   "supplier_delay", "perishable"]


@dataclass
class Scenario:
    name: str
    provenance: str                       # "SYNTHETIC" | "REAL"
    source: str
    demand: dict = field(default_factory=dict)   # sku -> np.ndarray of daily demand
    params: dict = field(default_factory=dict)   # sku -> SkuParams
    assumptions: dict = field(default_factory=dict)


def _weekly(T, amp, rng):
    phase = rng.uniform(0, 7)
    return 1 + amp * np.sin(2 * np.pi * (np.arange(T) + phase) / 7)


def synthetic_scenario(kind: str, n_skus: int = 20, days: int = 365, seed: int = 0) -> Scenario:
    if kind not in SYNTHETIC_KINDS:
        raise ValueError(f"unknown kind {kind}; choose from {SYNTHETIC_KINDS}")
    rng = np.random.default_rng(seed)
    t = np.arange(days)
    plan_lt, plan_sd, act_mu, act_sd, shelf = 3.0, 0.5, None, None, None
    if kind == "supplier_delay":
        act_mu, act_sd = 5.0, 2.0         # supplier is slower/more erratic than planned
    if kind == "perishable":
        plan_lt, shelf = 2.0, 5
    sc = Scenario(
        name=f"synthetic_{kind}", provenance="SYNTHETIC",
        source=f"generated, seed={seed}",
        assumptions={
            "demand_model": "Poisson around a per-SKU mean (see kind)",
            "base_level": "lognormal, median 12 units/day (4 for perishable)",
            "unit_cost": "uniform 20-200", "markup": "uniform 1.10-1.35",
            "planned_lead_time_days": f"{plan_lt} +/- {plan_sd}",
            "actual_lead_time_days": f"{act_mu} +/- {act_sd}" if act_mu else "same as planned",
            "shelf_life_days": shelf or "none",
            "holding_rate_annual": 0.20, "order_fixed_cost": 5.0,
        })
    for i in range(n_skus):
        sku = f"S{i:03d}"
        base = rng.lognormal(np.log(4 if kind == "perishable" else 12), 0.6)
        mu = base * _weekly(days, 0.15, rng)
        if kind == "seasonal_trend":
            mu = mu * _weekly(days, 0.05, rng) * (1 + 0.4 * np.sin(2 * np.pi * t / 365 + rng.uniform(0, 6.28))) \
                 * (1 + rng.uniform(-0.2, 0.5) * t / 365)
        if kind == "promo_spikes":
            for s in np.nonzero(rng.random(days) < 0.03)[0]:
                mu[s:s + 3] *= rng.uniform(2, 4)
        if kind == "intermittent":
            p_on = 0.25
            d = (rng.random(days) < p_on) * rng.poisson(rng.uniform(0.5, 3) / p_on, days)
        else:
            d = rng.poisson(np.maximum(mu, 0.05))
        cost = float(rng.uniform(20, 200))
        sc.demand[sku] = d.astype(float)
        sc.params[sku] = SkuParams(
            sku=sku, unit_cost=cost, unit_price=cost * float(rng.uniform(1.10, 1.35)),
            lead_time_mean=plan_lt, lead_time_sd=plan_sd, shelf_life_days=shelf,
            holding_rate_annual=0.20, order_fixed_cost=5.0,
            actual_lt_mean=act_mu, actual_lt_sd=act_sd)
    return sc


def load_real_csv(path: str, date_col: str, sku_col: str, qty_col: str, *,
                  name: str = "real_dataset", cost_col: str | None = None,
                  price_col: str | None = None, top_n: int = 50, min_days: int = 120,
                  lead_time_mean: float = 3.0, lead_time_sd: float = 1.0,
                  shelf_life_days: int | None = None, assumed_markup: float = 1.25,
                  holding_rate_annual: float = 0.20, order_fixed_cost: float = 5.0) -> Scenario:
    """Aggregate a transaction CSV (one row per sale line) into daily demand per SKU.

    If cost_col/price_col are absent, unit cost is ASSUMED = median price / markup
    (or 1.0 / markup... see below) and every assumed field is recorded in `assumptions`.
    """
    import pandas as pd

    df = pd.read_csv(path, usecols=[c for c in [date_col, sku_col, qty_col, cost_col, price_col] if c])
    df[date_col] = pd.to_datetime(df[date_col], errors="coerce").dt.normalize()
    df = df.dropna(subset=[date_col, sku_col])
    df = df[df[qty_col] > 0]                       # drop returns / negatives
    top = df.groupby(sku_col)[qty_col].sum().nlargest(top_n).index
    df = df[df[sku_col].isin(top)]
    idx = pd.date_range(df[date_col].min(), df[date_col].max(), freq="D")

    assumed = ["lead_time", "holding_rate_annual", "order_fixed_cost"]
    if not shelf_life_days:
        assumed.append("shelf_life=none")
    if not price_col:
        assumed.append("unit_price (set to cost*markup)")
    if not cost_col:
        assumed.append("unit_cost (default 1.0 or price/markup)")
    sc = Scenario(name=name, provenance="REAL", source=path, assumptions={
        "ASSUMED_fields": assumed, "lead_time_days": f"{lead_time_mean} +/- {lead_time_sd}",
        "shelf_life_days": shelf_life_days or "none", "holding_rate_annual": holding_rate_annual,
        "order_fixed_cost": order_fixed_cost, "date_range": f"{idx[0].date()} to {idx[-1].date()}",
        "caveat": "sales used as demand; zero-filled gaps; stockout censoring not corrected"})
    for sku, g in df.groupby(sku_col):
        s = g.groupby(date_col)[qty_col].sum().reindex(idx, fill_value=0.0)
        if len(s) < min_days:
            continue
        price = float(g[price_col].median()) if price_col else None
        cost = float(g[cost_col].median()) if cost_col else (price / assumed_markup if price else 1.0)
        price = price if price else cost * assumed_markup
        key = str(sku)
        sc.demand[key] = s.to_numpy(float)
        sc.params[key] = SkuParams(
            sku=key, unit_cost=cost, unit_price=price, lead_time_mean=lead_time_mean,
            lead_time_sd=lead_time_sd, shelf_life_days=shelf_life_days,
            holding_rate_annual=holding_rate_annual, order_fixed_cost=order_fixed_cost)
    if not sc.demand:
        raise ValueError("no SKU had enough history; lower min_days or check column names")
    return sc
