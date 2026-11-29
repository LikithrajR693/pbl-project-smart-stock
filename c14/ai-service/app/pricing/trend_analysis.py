"""
Price trend analysis for SmartStock (Prompt 19).

Pure Python (standard library only). No FastAPI, no database, no network.
It receives recorded market-price observations and returns:

  * OBSERVED   - the latest real observation, with its source and date.
  * CALCULATED - price changes (daily / weekly / monthly) and a trend label,
                 both derived only from recorded observations.
  * FORECAST   - an estimated future price. Only produced when the data passes
                 the sufficiency checks, and always shown with a horizon, a
                 prediction interval and back-test accuracy. It is never a
                 confirmed market price.

Nothing here invents prices. If the data is not good enough, the relevant
section says INSUFFICIENT_DATA / WITHHELD and gives the reasons.
"""
from __future__ import annotations

import math
import statistics
from collections import Counter
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Optional


class PriceSeriesError(ValueError):
    """The observations cannot be treated as one comparable price series."""


@dataclass(frozen=True)
class PriceObservation:
    commodity: str
    market: str
    observation_date: date
    modal_price: float
    unit: str
    source: str
    location: Optional[str] = None
    min_price: Optional[float] = None
    max_price: Optional[float] = None


@dataclass(frozen=True)
class TrendConfig:
    """All thresholds in one place so they can be documented and tuned."""
    history_days: int = 365            # only the latest year is used
    stale_after_days: int = 7          # latest observation older than this is stale
    flat_threshold_pct: float = 0.5    # |change| below this is labelled FLAT
    # (name, days back, tolerance in days when matching the reference observation)
    change_periods: tuple = (("daily", 1, 1), ("weekly", 7, 3), ("monthly", 30, 7))
    # trend detection
    trend_window_days: int = 30
    trend_min_points: int = 8
    trend_min_span_days: int = 14
    trend_significance: float = 0.10   # Mann-Kendall p-value limit
    trend_min_change_pct: float = 2.0  # smaller moves are reported as STABLE
    # forecasting
    forecast_min_points: int = 20
    forecast_min_span_days: int = 28
    forecast_max_horizon_days: int = 14
    backtest_min_history: int = 10
    backtest_min_cases: int = 8
    backtest_match_tolerance_days: int = 2
    interval_level: float = 0.80       # 10th to 90th percentile of back-test errors
    confidence_high_mape: float = 5.0
    confidence_medium_mape: float = 10.0


DEFAULT_CONFIG = TrendConfig()

DISCLAIMER = (
    "Estimated future price from past observations. It is not a market quote "
    "and may be wrong."
)


# --------------------------------------------------------------------------
# Small statistics helpers
# --------------------------------------------------------------------------
def _theil_sen(points):
    """Robust line fit. Returns (slope per day, value at first date, first date)."""
    x0 = points[0][0]
    xs = [(d - x0).days for d, _ in points]
    ys = [p for _, p in points]
    slopes = []
    for i in range(len(points)):
        for j in range(i + 1, len(points)):
            dx = xs[j] - xs[i]
            if dx > 0:
                slopes.append((ys[j] - ys[i]) / dx)
    slope = statistics.median(slopes)
    intercept = statistics.median(y - slope * x for x, y in zip(xs, ys))
    return slope, intercept, x0


def _mann_kendall(ys):
    """Mann-Kendall S statistic and two-sided p-value (normal approximation)."""
    n = len(ys)
    s = 0
    for i in range(n - 1):
        for j in range(i + 1, n):
            diff = ys[j] - ys[i]
            s += (diff > 0) - (diff < 0)
    ties = sum(t * (t - 1) * (2 * t + 5) for t in Counter(ys).values() if t > 1)
    var = (n * (n - 1) * (2 * n + 5) - ties) / 18.0
    if var <= 0:
        return s, 1.0
    if s > 0:
        z = (s - 1) / math.sqrt(var)
    elif s < 0:
        z = (s + 1) / math.sqrt(var)
    else:
        z = 0.0
    return s, math.erfc(abs(z) / math.sqrt(2))


def _quantile(sorted_vals, q):
    pos = (len(sorted_vals) - 1) * q
    lo, hi = math.floor(pos), math.ceil(pos)
    if lo == hi:
        return sorted_vals[lo]
    return sorted_vals[lo] + (sorted_vals[hi] - sorted_vals[lo]) * (pos - lo)


def _r(value, digits=2):
    return None if value is None else round(value, digits)


# --------------------------------------------------------------------------
# Series preparation
# --------------------------------------------------------------------------
def _select_series(observations, commodity, market, unit):
    """Keep one comparable series: one commodity, one market, one unit."""
    warnings = []
    com = commodity.strip().lower()
    rows = [o for o in observations if o.commodity.strip().lower() == com]
    excluded = len(observations) - len(rows)
    if excluded:
        warnings.append(f"{excluded} observation(s) for other commodities were ignored.")

    if market:
        mk = market.strip().lower()
        before = len(rows)
        rows = [o for o in rows if o.market.strip().lower() == mk]
        if before - len(rows):
            warnings.append(f"{before - len(rows)} observation(s) from other markets were ignored.")
    else:
        markets = sorted({o.market.strip() for o in rows})
        if len(markets) > 1:
            raise PriceSeriesError(
                "Observations come from several markets (" + ", ".join(markets)
                + "). Specify 'market' so prices from different markets are not mixed."
            )

    if unit:
        un = unit.strip().lower()
        before = len(rows)
        rows = [o for o in rows if o.unit.strip().lower() == un]
        if before - len(rows):
            warnings.append(f"{before - len(rows)} observation(s) in other units were ignored.")
    else:
        units = sorted({o.unit.strip() for o in rows})
        if len(units) > 1:
            raise PriceSeriesError(
                "Observations use several units (" + ", ".join(units)
                + "). Specify 'unit' so prices in different units are not mixed."
            )
    return rows, warnings


def _prepare(rows, as_of, cfg, warnings):
    """Drop future / non-positive rows, collapse duplicate dates, sort, trim."""
    future = sum(1 for o in rows if o.observation_date > as_of)
    if future:
        warnings.append(f"{future} observation(s) dated after {as_of} were ignored.")
    rows = [o for o in rows if o.observation_date <= as_of]

    bad = sum(1 for o in rows if o.modal_price is None or o.modal_price <= 0)
    if bad:
        warnings.append(f"{bad} observation(s) without a positive modal price were ignored.")
    rows = [o for o in rows if o.modal_price is not None and o.modal_price > 0]

    by_date = {}
    dupes = 0
    for o in rows:
        if o.observation_date in by_date:
            dupes += 1
        by_date[o.observation_date] = o       # the later row in the input wins
    if dupes:
        warnings.append(
            f"{dupes} duplicate observation date(s) found; the last row for each date was used."
        )

    ordered = [by_date[d] for d in sorted(by_date)]
    if ordered:
        cutoff = ordered[-1].observation_date - timedelta(days=cfg.history_days)
        ordered = [o for o in ordered if o.observation_date >= cutoff]
    return ordered, dupes


# --------------------------------------------------------------------------
# Changes (daily / weekly / monthly)
# --------------------------------------------------------------------------
def _changes(series, cfg):
    last_d, last_p = series[-1]
    out = []
    for name, days, tol in cfg.change_periods:
        target = last_d - timedelta(days=days)
        ref = next(((d, p) for d, p in reversed(series[:-1]) if d <= target), None)
        item = {
            "kind": "CALCULATED", "period": name, "days": days, "status": "INSUFFICIENT_DATA",
            "direction": None, "from_date": None, "from_price": None,
            "to_date": last_d, "to_price": _r(last_p),
            "absolute_change": None, "percent_change": None, "reason": None,
        }
        if ref is None:
            item["reason"] = f"No observation on or before {target} to compare with."
        elif (target - ref[0]).days > tol:
            item["reason"] = (
                f"Closest earlier observation is {ref[0]}, more than {tol} day(s) "
                f"before the comparison date {target}."
            )
        else:
            pct = (last_p - ref[1]) / ref[1] * 100.0
            item.update(
                status="OK",
                direction="UP" if pct > cfg.flat_threshold_pct
                else "DOWN" if pct < -cfg.flat_threshold_pct else "FLAT",
                from_date=ref[0], from_price=_r(ref[1]),
                absolute_change=_r(last_p - ref[1]), percent_change=_r(pct),
            )
        out.append(item)
    return out


# --------------------------------------------------------------------------
# Trend
# --------------------------------------------------------------------------
def _window(series, cfg):
    start = series[-1][0] - timedelta(days=cfg.trend_window_days)
    return [pt for pt in series if pt[0] >= start]


def _window_ok(points, cfg):
    return (len(points) >= cfg.trend_min_points
            and (points[-1][0] - points[0][0]).days >= cfg.trend_min_span_days)


def _trend(series, cfg):
    pts = _window(series, cfg)
    result = {
        "kind": "CALCULATED", "status": "INSUFFICIENT_DATA", "direction": None,
        "method": "Theil-Sen slope with Mann-Kendall significance test",
        "window_days": cfg.trend_window_days,
        "window_start": pts[0][0], "window_end": pts[-1][0], "points_used": len(pts),
        "slope_per_day": None, "percent_change_over_window": None, "p_value": None,
        "explanation": None,
    }
    if not _window_ok(pts, cfg):
        result["explanation"] = (
            f"Needs at least {cfg.trend_min_points} observations spanning at least "
            f"{cfg.trend_min_span_days} days within the last {cfg.trend_window_days} days; "
            f"found {len(pts)} observation(s) spanning {(pts[-1][0] - pts[0][0]).days} day(s)."
        )
        return result

    slope, start_level, x0 = _theil_sen(pts)
    span = (pts[-1][0] - x0).days
    end_level = start_level + slope * span
    pct = (end_level - start_level) / start_level * 100.0 if start_level > 0 else 0.0
    _, p_value = _mann_kendall([p for _, p in pts])

    significant = p_value <= cfg.trend_significance
    if significant and pct >= cfg.trend_min_change_pct:
        direction = "INCREASING"
    elif significant and pct <= -cfg.trend_min_change_pct:
        direction = "DECREASING"
    else:
        direction = "STABLE"

    if direction == "STABLE":
        why = ("no statistically clear movement" if not significant
               else f"movement is smaller than {cfg.trend_min_change_pct}% over the window")
    else:
        why = "a consistent movement that is unlikely to be random"
    result.update(
        status="OK", direction=direction, slope_per_day=_r(slope, 4),
        percent_change_over_window=_r(pct), p_value=_r(p_value, 4),
        explanation=f"{direction}: {why} (about {pct:+.1f}% over {span} days, p = {p_value:.3f}).",
    )
    return result


# --------------------------------------------------------------------------
# Forecast
# --------------------------------------------------------------------------
def _predict_trend(history, target_date, cfg):
    pts = _window(history, cfg)
    if not _window_ok(pts, cfg):
        return None
    slope, start_level, x0 = _theil_sen(pts)
    return max(0.0, start_level + slope * (target_date - x0).days)


def _backtest(series, days_ahead, cfg):
    """Rolling-origin test: forecast from each past date, compare with what happened."""
    cases = []
    for i in range(cfg.backtest_min_history - 1, len(series) - 1):
        origin_d, origin_p = series[i]
        want = origin_d + timedelta(days=days_ahead)
        best = None
        for d, p in series[i + 1:]:
            if (d - want).days > cfg.backtest_match_tolerance_days:
                break
            gap = abs((d - want).days)
            if gap <= cfg.backtest_match_tolerance_days and (best is None or gap < best[0]):
                best = (gap, d, p)
        if best is None:
            continue
        pred = _predict_trend(series[:i + 1], best[1], cfg)
        if pred is None or pred <= 0:
            continue
        cases.append({"actual": best[2], "trend": pred, "naive": origin_p})
    return cases


def _forecast(series, as_of, horizon_days, cfg, unit):
    n = len(series)
    last_d, last_p = series[-1]
    span = (last_d - series[0][0]).days
    age = (as_of - last_d).days
    target = as_of + timedelta(days=horizon_days)
    days_ahead = (target - last_d).days

    out = {
        "kind": "FORECAST", "status": "WITHHELD", "reasons": [],
        "horizon_days": horizon_days, "target_date": target,
        "days_from_last_observation": days_ahead,
        "method": None, "point_estimate": None, "interval_low": None,
        "interval_high": None, "interval_level": cfg.interval_level, "unit": unit,
        "expected_change_pct": None, "confidence": None, "backtest": None,
        "is_confirmed_price": False, "disclaimer": DISCLAIMER, "notes": [],
    }
    reasons = out["reasons"]
    if horizon_days < 1 or horizon_days > cfg.forecast_max_horizon_days:
        reasons.append(f"Horizon must be between 1 and {cfg.forecast_max_horizon_days} days.")
    if n < cfg.forecast_min_points:
        reasons.append(f"Needs at least {cfg.forecast_min_points} observations; found {n}.")
    if span < cfg.forecast_min_span_days:
        reasons.append(
            f"Needs observations spanning at least {cfg.forecast_min_span_days} days; found {span}."
        )
    if age > cfg.stale_after_days:
        reasons.append(
            f"Latest observation is {age} days old (limit {cfg.stale_after_days}); "
            "a forecast from stale data would be misleading."
        )
    if reasons:
        return out

    trend_point = _predict_trend(series, target, cfg)
    if trend_point is None:
        reasons.append("Recent data (last 30 days) is too sparse to fit a trend.")
        return out

    cases = _backtest(series, days_ahead, cfg)
    if len(cases) < cfg.backtest_min_cases:
        reasons.append(
            f"Only {len(cases)} usable back-test case(s) for a {days_ahead}-day-ahead forecast; "
            f"at least {cfg.backtest_min_cases} are needed to measure uncertainty."
        )
        return out

    mae_trend = statistics.mean(abs(c["actual"] - c["trend"]) for c in cases)
    mae_naive = statistics.mean(abs(c["actual"] - c["naive"]) for c in cases)
    beats_naive = mae_trend < mae_naive
    key, method = ("trend", "THEIL_SEN_TREND") if beats_naive else ("naive", "LAST_OBSERVED_PRICE")
    point = trend_point if beats_naive else last_p
    if not beats_naive:
        out["notes"].append(
            "The trend model did not beat the simple 'price stays the same' baseline in "
            "back-testing, so the last observed price is used as the estimate."
        )

    ratios = sorted(c["actual"] / c[key] for c in cases)
    tail = (1.0 - cfg.interval_level) / 2.0
    low = min(point * _quantile(ratios, tail), point)
    high = max(point * _quantile(ratios, 1.0 - tail), point)
    mape = statistics.mean(abs(c["actual"] - c[key]) / c["actual"] for c in cases) * 100.0
    confidence = ("HIGH" if mape < cfg.confidence_high_mape
                  else "MEDIUM" if mape < cfg.confidence_medium_mape else "LOW")

    out["notes"].append(
        f"The {int(cfg.interval_level * 100)}% interval comes from the model's own past errors "
        f"on this series ({len(cases)} cases); it is an estimate, not a guarantee."
    )
    out.update(
        status="AVAILABLE", reasons=[], method=method, point_estimate=_r(point),
        interval_low=_r(low), interval_high=_r(high),
        expected_change_pct=_r((point - last_p) / last_p * 100.0), confidence=confidence,
        backtest={
            "cases": len(cases), "mape_pct": _r(mape), "mae": _r(mae_trend if beats_naive else mae_naive),
            "naive_mae": _r(mae_naive), "beats_naive": beats_naive,
        },
    )
    return out


# --------------------------------------------------------------------------
# Public entry point
# --------------------------------------------------------------------------
def analyze_price_trend(
    observations,
    commodity: str,
    market: Optional[str] = None,
    unit: Optional[str] = None,
    as_of: Optional[date] = None,
    horizon_days: int = 7,
    config: TrendConfig = DEFAULT_CONFIG,
) -> dict:
    as_of = as_of or date.today()
    rows, warnings = _select_series(list(observations), commodity, market, unit)
    ordered, dupes = _prepare(rows, as_of, config, warnings)

    result = {
        "commodity": commodity, "market": market, "unit": unit, "as_of": as_of,
        "status": "NO_DATA", "latest_observation": None, "series_summary": None,
        "changes": [], "trend": None, "forecast": None, "warnings": warnings,
    }
    if not ordered:
        warnings.append("No usable observations for this commodity, market and unit.")
        return result

    latest = ordered[-1]
    series = [(o.observation_date, o.modal_price) for o in ordered]
    age = (as_of - latest.observation_date).days
    unit_used = latest.unit
    result.update(
        status="OK", market=latest.market, unit=unit_used,
        latest_observation={
            "kind": "OBSERVED", "commodity": latest.commodity, "market": latest.market,
            "location": latest.location, "observation_date": latest.observation_date,
            "modal_price": _r(latest.modal_price), "min_price": _r(latest.min_price),
            "max_price": _r(latest.max_price), "unit": latest.unit, "source": latest.source,
            "age_days": age, "is_stale": age > config.stale_after_days,
        },
        series_summary={
            "points_used": len(series), "first_date": series[0][0], "last_date": series[-1][0],
            "span_days": (series[-1][0] - series[0][0]).days,
            "sources": sorted({o.source for o in ordered}),
            "duplicate_dates_collapsed": dupes,
        },
    )
    if age > config.stale_after_days:
        warnings.append(
            f"Latest observation is {age} days old. Changes and trend describe the period "
            "up to that date, not today."
        )
    if len(series) < 2:
        warnings.append("Only one observation available; no change, trend or forecast can be calculated.")

    result["changes"] = _changes(series, config) if len(series) > 1 else [
        {"kind": "CALCULATED", "period": n, "days": d, "status": "INSUFFICIENT_DATA",
         "direction": None, "from_date": None, "from_price": None, "to_date": series[0][0],
         "to_price": _r(series[0][1]), "absolute_change": None, "percent_change": None,
         "reason": "Only one observation available."}
        for n, d, _ in config.change_periods
    ]
    result["trend"] = _trend(series, config)
    result["forecast"] = _forecast(series, as_of, horizon_days, config, unit_used)
    return result
