"""Demand forecasting methods.

Every method has the same signature: fn(train, start, horizon) -> array of
`horizon` non-negative daily forecasts, where `train` is a daily series that
begins on `start`. Methods see only the data they are given, so the validation
code in evaluation.py can hand them a truncated history without leakage.
"""
from __future__ import annotations

import warnings
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Callable, Iterable

import numpy as np

Forecaster = Callable[[np.ndarray, date, int], np.ndarray]

SEASON = 7  # weekly pattern: shops sell differently on different weekdays


class ModelError(RuntimeError):
    """A method could not produce a forecast for this series."""


@dataclass(frozen=True)
class ModelSpec:
    name: str
    label: str
    min_points: int  # fewest days of history the method needs
    fn: Forecaster
    description: str


def to_daily_series(points: Iterable) -> tuple[date, np.ndarray, int]:
    """Turn sales records into a gap-free daily array.

    Days with no record between the first and last record are treated as
    zero sales (the backend only sends days that had sales). The number of
    filled days is returned so the caller can warn about it.
    """
    def point_day(point) -> date:
        day = getattr(point, "day", None)
        if day is None:
            day = getattr(point, "date", None)
        if not isinstance(day, date):
            raise ModelError("sales point must expose a date-valued 'day' or 'date' field")
        return day

    ordered = sorted(points, key=point_day)
    start, end = point_day(ordered[0]), point_day(ordered[-1])
    n = (end - start).days + 1
    y = np.zeros(n)
    for p in ordered:
        y[(point_day(p) - start).days] = p.quantity
    return start, y, n - len(ordered)


def moving_average(y: np.ndarray, start: date, h: int) -> np.ndarray:
    """Flat forecast: mean of the last 7 days (or fewer if history is short)."""
    return np.full(h, float(np.mean(y[-SEASON:])))


def seasonal_naive(y: np.ndarray, start: date, h: int) -> np.ndarray:
    """Each future day repeats the same weekday of the most recent week."""
    if len(y) < SEASON:
        raise ModelError("seasonal naive needs at least 7 days")
    last = y[-SEASON:]
    return np.array([last[i % SEASON] for i in range(h)], dtype=float)


# ARIMA: only d=0 orders are searched, so AIC values are comparable across
# candidates. Weekly seasonality is deliberately left to seasonal naive and
# the ML model; this is plain ARIMA as requested.
_ARIMA_ORDERS = [(1, 0, 0), (2, 0, 0), (0, 0, 1), (1, 0, 1), (2, 0, 1)]


def arima(y: np.ndarray, start: date, h: int) -> np.ndarray:
    if float(np.std(y)) == 0.0:
        raise ModelError("series is constant; ARIMA is not appropriate")
    from statsmodels.tsa.arima.model import ARIMA

    best = None
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        for order in _ARIMA_ORDERS:
            try:
                res = ARIMA(y, order=order, trend="c").fit()
            except Exception:  # noqa: BLE001 - non-convergence etc.; try next order
                continue
            if np.isfinite(res.aic) and (best is None or res.aic < best.aic):
                best = res
    if best is None:
        raise ModelError("no ARIMA order converged")
    out = np.asarray(best.forecast(h), dtype=float)
    if not np.all(np.isfinite(out)):
        raise ModelError("ARIMA produced non-finite values")
    return np.clip(out, 0, None)


_MIN_ROWS_LAG = 28  # features look back up to 28 days


def _features(hist: list[float], day: date) -> list[float]:
    return [
        hist[-1], hist[-2], hist[-7], hist[-14],
        float(np.mean(hist[-7:])), float(np.mean(hist[-28:])),
        float(day.weekday()), float(day.day),
    ]


def random_forest(y: np.ndarray, start: date, h: int) -> np.ndarray:
    """Random forest on lag, rolling-mean and calendar features, forecasting
    recursively (each prediction feeds the next day's lag features)."""
    from sklearn.ensemble import RandomForestRegressor

    hist = [float(v) for v in y]
    X = [_features(hist[:t], start + timedelta(days=t)) for t in range(_MIN_ROWS_LAG, len(hist))]
    if len(X) < 30:
        raise ModelError("not enough training rows for the ML model")
    model = RandomForestRegressor(
        n_estimators=150, min_samples_leaf=2, random_state=42, n_jobs=1
    ).fit(np.array(X), hist[_MIN_ROWS_LAG:])

    out: list[float] = []
    for i in range(h):
        day = start + timedelta(days=len(hist))
        pred = max(0.0, float(model.predict(np.array([_features(hist, day)]))[0]))
        out.append(pred)
        hist.append(pred)
    return np.array(out)


# Eligibility thresholds. ML needs ~13 weeks so that, after the 28-day feature
# warm-up, it still has enough rows to learn from.
MODELS: list[ModelSpec] = [
    ModelSpec("moving_average", "Moving average (7-day)", 3, moving_average,
              "Average of the last 7 days, held flat."),
    ModelSpec("seasonal_naive", "Seasonal naive (weekly)", 14, seasonal_naive,
              "Repeats the last week's weekday pattern."),
    ModelSpec("arima", "ARIMA", 30, arima,
              "Best of a small set of ARIMA(p,0,q) models chosen by AIC."),
    ModelSpec("random_forest", "Random forest (ML)", 90, random_forest,
              "Lag, rolling-mean and weekday features; only used with 90+ days."),
]
