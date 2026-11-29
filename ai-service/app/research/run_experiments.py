"""Run the Prompt 28 comparison: A fixed threshold vs B sales-rate/lead-time vs C CAPI.

Examples (from ai-service/):
  python -m app.research.run_experiments --kinds stable perishable --seeds 5
  python -m app.research.run_experiments --real-csv data/sales.csv \
      --date-col date --sku-col item --qty-col qty --capi app.procurement.capi_engine:run

Outputs (in --out): results_raw.csv (one row per scenario x seed x policy) and
summary.md (mean +/- sd over seeds, with provenance and assumptions per scenario).
Nothing is reported for policy C unless --capi supplies the real engine.
"""
from __future__ import annotations

import argparse
import csv
import importlib
import math
from pathlib import Path

import numpy as np

from .datasets import SYNTHETIC_KINDS, Scenario, load_real_csv, synthetic_scenario
from .simulator import CapiAdapter, FixedThreshold, SalesRateLeadTime, aggregate, derive, simulate

METRICS = ["wape", "bias", "lost_sales_rate", "stockout_day_rate", "procurement_cost", "orders",
           "holding_cost", "wastage_rate", "wastage_cost", "avg_inventory_value",
           "inventory_turnover", "lost_margin"]


def load_capi(spec: str | None):
    if not spec:
        return None
    mod, _, fn = spec.partition(":")
    return getattr(importlib.import_module(mod), fn)


def run_scenario(sc: Scenario, seed: int, capi_fn, warmup: int) -> list:
    makers = {"A_fixed_threshold": FixedThreshold, "B_sales_rate_lead_time": SalesRateLeadTime}
    if capi_fn:
        makers["C_capi"] = lambda: CapiAdapter(capi_fn)
    rows = []
    for pname, make in makers.items():
        raws = []
        for i, (sku, d) in enumerate(sc.demand.items()):
            # same seed per SKU across policies -> identical lead-time draws
            raws.append(simulate(d, sc.params[sku], make(), seed * 100003 + i, warmup))
        rows.append({"scenario": sc.name, "provenance": sc.provenance, "seed": seed,
                     "policy": pname, **derive(aggregate(raws))})
    return rows


def _fmt(vals):
    v = np.array([x for x in vals if not math.isnan(x)])
    if not len(v):
        return "n/a"
    return f"{v.mean():,.3f} ± {v.std(ddof=1) if len(v) > 1 else 0:,.3f}"


def write_outputs(rows, scenarios, capi_given, out: Path, seeds):
    out.mkdir(parents=True, exist_ok=True)
    with open(out / "results_raw.csv", "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["scenario", "provenance", "seed", "policy"] + METRICS)
        w.writeheader()
        w.writerows(rows)
    md = ["# Prompt 28 - procurement policy comparison", "",
          f"Seeds per scenario: {seeds}. Cells are mean ± sd over seeds. Lower is better except "
          "inventory_turnover (higher = capital works harder).", ""]
    if not capi_given:
        md += ["> **Policy C (CAPI) NOT RUN** - no CAPI engine was supplied via `--capi`. "
               "Only A and B are shown.", ""]
    for sc in scenarios.values():
        md += [f"## {sc.name}  [{sc.provenance}]", f"Source: {sc.source}  |  SKUs: {len(sc.demand)}", "",
               "Assumptions: " + "; ".join(f"{k}={v}" for k, v in sc.assumptions.items()), "",
               "| policy | " + " | ".join(METRICS) + " |", "|---|" + "---|" * len(METRICS)]
        for pol in sorted({r["policy"] for r in rows if r["scenario"] == sc.name}):
            rs = [r for r in rows if r["scenario"] == sc.name and r["policy"] == pol]
            md.append(f"| {pol} | " + " | ".join(_fmt([r[m] for r in rs]) for m in METRICS) + " |")
        md.append("")
    md += ["Notes: wape/bias are n/a for A (no forecaster). Procurement cost = purchase spend + "
           "fixed order cost. Holding cost = on-hand x unit cost x annual rate / 365. "
           "Differences are single-simulator results, not significance tests.", ""]
    (out / "summary.md").write_text("\n".join(md), encoding="utf-8")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--kinds", nargs="*", default=SYNTHETIC_KINDS)
    ap.add_argument("--seeds", type=int, default=10)
    ap.add_argument("--skus", type=int, default=20)
    ap.add_argument("--days", type=int, default=365)
    ap.add_argument("--warmup", type=int, default=28)
    ap.add_argument("--real-csv")
    ap.add_argument("--real-name", default="real_dataset")
    ap.add_argument("--date-col"), ap.add_argument("--sku-col"), ap.add_argument("--qty-col")
    ap.add_argument("--cost-col"), ap.add_argument("--price-col")
    ap.add_argument("--capi", help="module:function implementing the CAPI callable contract")
    ap.add_argument("--out", default="reports/research")
    a = ap.parse_args()

    capi_fn = load_capi(a.capi)
    rows, scenarios = [], {}
    for kind in a.kinds:
        for seed in range(a.seeds):
            sc = synthetic_scenario(kind, a.skus, a.days, seed)
            sc.source = f"generated, seeds 0..{a.seeds - 1} (regenerated per seed)"
            scenarios[sc.name] = sc
            rows += run_scenario(sc, seed, capi_fn, a.warmup)
    if a.real_csv:
        if not (a.date_col and a.sku_col and a.qty_col):
            ap.error("--real-csv needs --date-col, --sku-col and --qty-col")
        sc = load_real_csv(a.real_csv, a.date_col, a.sku_col, a.qty_col, name=a.real_name,
                           cost_col=a.cost_col, price_col=a.price_col)
        scenarios[sc.name] = sc
        for seed in range(a.seeds):
            rows += run_scenario(sc, seed, capi_fn, a.warmup)
    write_outputs(rows, scenarios, capi_fn is not None, Path(a.out), a.seeds)
    print(f"wrote {len(rows)} rows -> {a.out}/results_raw.csv and summary.md")


if __name__ == "__main__":
    main()
