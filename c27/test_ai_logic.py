"""Executed tests of the repo's ai-service logic (forecasting + stockout), run on the real source from main."""
import random, sys, traceback
from dataclasses import dataclass
from datetime import date, timedelta
from pathlib import Path
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ai-service"))

from app.forecasting.methods import (MODELS, ModelError, moving_average, seasonal_naive, random_forest, arima, to_daily_series)
from app.forecasting.evaluation import backtest, fold_origins, wape
from app.procurement.stockout import (IncomingPurchase, StockoutConfig, StockoutInput, analyze_product, PRIORITY_RANK)

RESULTS = []
def test(name):
    def deco(fn):
        try:
            detail = fn()
            RESULTS.append(("PASS", name, detail or ""))
        except Exception as e:  # noqa
            RESULTS.append(("FAIL", name, f"{type(e).__name__}: {e}"))
        return fn
    return deco
def skip(name, why): RESULTS.append(("SKIP", name, why))

SPEC = {m.name: m for m in MODELS}
@dataclass
class P: date: date; quantity: float
START = date(2026, 6, 1)
def weekly_series(n, base=10.0, amp=6.0, noise=0.0, seed=1):
    r = np.random.default_rng(seed)
    pat = np.array([0.6, 0.7, 0.8, 0.9, 1.3, 1.8, 1.4])  # Mon..Sun shop pattern (START is Monday)
    y = np.array([base * pat[i % 7] + (amp * 0 if noise == 0 else r.normal(0, noise)) for i in range(n)])
    return np.clip(y, 0, None)

# ---------------------------------------------------------------- demand prediction
@test("F1 to_daily_series fills gaps with zero and reports the count")
def _():
    s, y, filled = to_daily_series([P(START + timedelta(days=d), q) for d, q in [(0, 3), (1, 4), (4, 9)]])
    assert s == START and list(y) == [3, 4, 0, 0, 9] and filled == 2
@test("F2 to_daily_series sorts unsorted input")
def _():
    s, y, _f = to_daily_series([P(START + timedelta(days=2), 5), P(START, 1), P(START + timedelta(days=1), 2)])
    assert s == START and list(y) == [1, 2, 5]
@test("F3 seasonal naive is exact on a perfectly weekly series (weekday alignment)")
def _():
    y = weekly_series(70); f = seasonal_naive(y[:63], START, 7)
    assert np.allclose(f, y[63:70]), (f, y[63:70])
@test("F4 moving average: length, non-negative, flat")
def _():
    f = moving_average(weekly_series(30), START, 14); assert len(f) == 14 and (f >= 0).all() and len(set(f)) == 1
@test("F5 seasonal naive refuses < 7 days (ModelError, not a crash)")
def _():
    try: seasonal_naive(np.array([1., 2., 3.]), START, 7)
    except ModelError: return
    raise AssertionError("no ModelError")
@test("F6 single-day history: moving average works")
def _():
    s, y, _f = to_daily_series([P(START, 4)]); assert list(moving_average(y, s, 3)) == [4, 4, 4]
@test("F7 eligibility: 10 days of history -> only moving average has a backtest fold")
def _():
    y = weekly_series(10)
    got = {m.name: backtest(m, y, START) is not None for m in MODELS if m.name != "arima"}
    assert got == {"moving_average": True, "seasonal_naive": False, "random_forest": False}, got
@test("F8 no leakage: changing held-out days never changes a method's forecast")
def _():
    y = weekly_series(120, noise=1.5, seed=3)
    for name in ("moving_average", "seasonal_naive", "random_forest"):
        spec = SPEC[name]
        for o in fold_origins(len(y), spec.min_points):
            y2 = y.copy(); y2[o:] += 100
            assert np.allclose(spec.fn(y[:o], START, 7), spec.fn(y2[:o], START, 7)), name
@test("F9 random forest on 120 days: 14-day forecast, non-negative, finite")
def _():
    f = random_forest(weekly_series(120, noise=1.0, seed=5), START, 14)
    assert len(f) == 14 and np.isfinite(f).all() and (f >= 0).all()
@test("F10 random forest refuses a series that is too short")
def _():
    try: random_forest(weekly_series(50), START, 7)
    except ModelError: return
    raise AssertionError("no ModelError")
@test("F11 backtest metrics on a weekly shop (120 days, noise): MAE/RMSE/WAPE per method")
def _():
    y = weekly_series(120, noise=1.2, seed=7); out = []
    res = {}
    for name in ("moving_average", "seasonal_naive", "random_forest"):
        r = backtest(SPEC[name], y, START); res[name] = r
        assert r.folds >= 1 and r.rmse >= r.mae >= 0 and r.wape is not None
        out.append(f"{name}: folds={r.folds} MAE={r.mae:.2f} RMSE={r.rmse:.2f} WAPE={100*r.wape:.1f}%")
    assert res["seasonal_naive"].wape < res["moving_average"].wape, "weekly pattern should beat flat average"
    return "; ".join(out)
@test("F12 WAPE is None (not a crash / not 0) when actual sales are all zero")
def _():
    r = backtest(SPEC["moving_average"], np.zeros(40), START); assert r is not None and r.wape is None
try:
    import statsmodels  # noqa: F401
except ImportError:
    skip("F13 ARIMA forecaster", "statsmodels is not installed")
else:
    @test("F13 ARIMA forecaster: finite, non-negative 7-day forecast")
    def _():
        f = arima(weekly_series(60, noise=1.0, seed=13), START, 7)
        assert len(f) == 7 and np.isfinite(f).all() and (f >= 0).all()

# ----------------------------------------------------------------- procurement
CFG = StockoutConfig()
def run(stock, rate, lead=2.0, minimum=None, incoming=(), cfg=CFG, forecast=None):
    return analyze_product(StockoutInput(1, "Rice", "kg", stock, avg_daily_sales=rate, forecast_daily_demand=forecast,
                                         lead_time_days=lead, min_stock_level=minimum, incoming=list(incoming)), cfg)
@test("S1 out of stock with demand -> CRITICAL, order now")
def _(): r = run(0, 5); assert r.priority == "CRITICAL" and r.days_until_stockout == 0 and r.order_within_days == 0
@test("S2 D < L -> CRITICAL")
def _(): assert run(8, 5, lead=2).priority == "CRITICAL"   # 1.6 days < 2
@test("S3 boundary D == L -> HIGH (not CRITICAL)")
def _(): assert run(10, 5, lead=2).priority == "HIGH"
@test("S4 boundary D == L + buffer -> MEDIUM")
def _(): assert run(25, 5, lead=2).priority == "MEDIUM"      # 5 days
@test("S5 boundary D == L + buffer + window -> LOW")
def _(): assert run(60, 5, lead=2).priority == "LOW"         # 12 days
@test("S6 no demand, no minimum -> LOW with warning")
def _(): r = run(10, 0); assert r.priority == "LOW" and r.warnings and r.days_until_stockout is None
@test("S7 no demand, out of stock, minimum set -> CRITICAL")
def _(): assert run(0, 0, minimum=5).priority == "CRITICAL"
@test("S8 below minimum but long cover is raised to at least MEDIUM")
def _(): assert run(50, 0.1, minimum=60).priority == "MEDIUM"
@test("S9 incoming purchase is counted and delays stockout")
def _():
    a = run(10, 5, lead=2); b = run(10, 5, lead=2, incoming=[IncomingPurchase(50, 1.5)])
    assert b.days_until_stockout > a.days_until_stockout and b.incoming_counted_quantity == 50
@test("S10 overdue purchase is NOT counted and a warning is raised")
def _():
    r = run(10, 5, incoming=[IncomingPurchase(100, -3)]); assert r.incoming_counted_quantity == 0 and any("Overdue" in w for w in r.warnings)
@test("S11 forecast demand overrides average sales; >50% disagreement warns")
def _():
    r = run(30, 2, forecast=6); assert r.demand_basis == "forecast" and r.daily_demand_used == 6 and any("differs" in w for w in r.warnings)
@test("S12 missing lead time assumes 1 day and warns")
def _():
    r = analyze_product(StockoutInput(1, "x", "kg", 10, avg_daily_sales=1), CFG); assert r.lead_time_days == 1.0 and any("lead time" in w for w in r.warnings)
@test("S13 sensitivity range: pessimistic <= estimate <= optimistic")
def _():
    r = run(100, 5); lo, hi = r.days_until_stockout_range; assert lo <= r.days_until_stockout <= hi
@test("S14 FUZZ 30,000 random products: invariants hold")
def _():
    rnd = random.Random(42); bad = []
    for i in range(30000):
        stock = rnd.choice([0, rnd.uniform(0, 500)]); rate = rnd.choice([0, rnd.uniform(0.01, 60)])
        lead = rnd.choice([None, rnd.uniform(0.5, 20)]); mn = rnd.choice([None, 0, rnd.uniform(0, 200)])
        inc = [IncomingPurchase(rnd.uniform(1, 300), rnd.uniform(-5, 30)) for _ in range(rnd.randint(0, 3))]
        r = analyze_product(StockoutInput(i, "p", "u", stock, avg_daily_sales=rate, lead_time_days=lead, min_stock_level=mn, incoming=inc), CFG)
        ok = r.priority in PRIORITY_RANK and r.priority_if_demand_higher in PRIORITY_RANK
        ok &= PRIORITY_RANK[r.priority_if_demand_higher] <= PRIORITY_RANK[r.priority]       # higher demand is never less urgent
        ok &= r.order_within_days is None or r.order_within_days >= 0
        if r.days_until_stockout is not None: ok &= r.days_until_stockout >= 0
        lo, hi = r.days_until_stockout_range
        if lo is not None and r.days_until_stockout is not None: ok &= lo <= r.days_until_stockout + 0.011
        if hi is not None and r.days_until_stockout is not None: ok &= hi + 0.011 >= r.days_until_stockout
        ok &= len(r.explanation) >= 3
        # more stock never makes the priority MORE urgent
        r2 = analyze_product(StockoutInput(i, "p", "u", stock + 50, avg_daily_sales=rate, lead_time_days=lead, min_stock_level=mn, incoming=inc), CFG)
        ok &= PRIORITY_RANK[r2.priority] >= PRIORITY_RANK[r.priority]
        if not ok: bad.append((stock, rate, lead, mn, [(x.quantity, x.days_until_arrival) for x in inc], r.priority, r2.priority))
    assert not bad, f"{len(bad)} violations, first: {bad[0]}"
    return "30,000 random products, 5 invariants each"

# --------------------------------------- chain: sales history -> forecast -> procurement recommendation
@test("C1 chain: 120 days of sales -> best backtested method -> forecast demand -> stockout priority")
def _():
    y = weekly_series(120, base=10, noise=1.0, seed=11)
    cands = []
    for name in ("moving_average", "seasonal_naive", "random_forest"):
        r = backtest(SPEC[name], y, START); cands.append((r.wape, name))
    best = min(cands)[1]
    fc = SPEC[best].fn(y, START, 14); demand = float(np.mean(fc)); avg = float(np.mean(y[-30:]))
    out, ranks = [], []
    for stock, label in [(15, "low stock"), (90, "medium"), (400, "plenty")]:
        r = analyze_product(StockoutInput(1, "Rice", "kg", stock, avg_daily_sales=avg, forecast_daily_demand=demand, lead_time_days=3), CFG)
        out.append(f"{label}: {r.priority} ({r.days_until_stockout}d)"); ranks.append(PRIORITY_RANK[r.priority])
    assert ranks == sorted(ranks), out   # more stock -> equal or less urgent
    return f"best={best}, forecast demand={demand:.2f}/day, avg30={avg:.2f}/day; " + "; ".join(out)

for status, name, detail in RESULTS:
    print(f"{status:4}  {name}" + (f"\n        {detail}" if detail and status != 'PASS' or (status == 'PASS' and detail) else ""))
p = sum(1 for r in RESULTS if r[0] == "PASS"); f = sum(1 for r in RESULTS if r[0] == "FAIL"); s = sum(1 for r in RESULTS if r[0] == "SKIP")
print(f"\nTOTAL {len(RESULTS)}: {p} passed, {f} failed, {s} skipped")
sys.exit(1 if f else 0)
