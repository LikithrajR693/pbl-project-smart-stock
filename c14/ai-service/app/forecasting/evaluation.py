"""Chronological (rolling-origin) validation: MAE, RMSE and WAPE.

For each fold the model is fitted on days [0, origin) only and asked to
forecast the next `horizon` days, which are then compared with what actually
happened. Origins move forward in time; the data is never shuffled.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import date

import numpy as np

from app.forecasting.methods import ModelError, ModelSpec

VALIDATION_HORIZON = 7
MAX_FOLDS = 4
FOLD_STEP = 7


@dataclass(frozen=True)
class BacktestResult:
    folds: int
    points: int
    mae: float
    rmse: float
    wape: float | None  # None when actual sales in the test windows were all zero
    errors: np.ndarray  # actual - forecast, chronological


def mae(actual: np.ndarray, forecast: np.ndarray) -> float:
    return float(np.mean(np.abs(actual - forecast)))


def rmse(actual: np.ndarray, forecast: np.ndarray) -> float:
    return float(np.sqrt(np.mean((actual - forecast) ** 2)))


def wape(actual: np.ndarray, forecast: np.ndarray) -> float | None:
    """Sum of absolute errors divided by total actual sales (0.25 = 25%)."""
    total = float(np.sum(np.abs(actual)))
    return None if total == 0 else float(np.sum(np.abs(actual - forecast)) / total)


def fold_origins(n: int, min_train: int, horizon: int = VALIDATION_HORIZON) -> list[int]:
    """Origins (train-set sizes), oldest first, ending with the latest 7 days held out."""
    origins = [n - horizon - FOLD_STEP * i for i in range(MAX_FOLDS)]
    return sorted(o for o in origins if o >= min_train)


def backtest(spec: ModelSpec, y: np.ndarray, start: date,
             horizon: int = VALIDATION_HORIZON) -> BacktestResult | None:
    """Returns None if the history is too short for even one fold.

    Raises ModelError if the method fails on any fold, so a half-validated
    model is never reported as validated.
    """
    origins = fold_origins(len(y), spec.min_points, horizon)
    if not origins:
        return None
    actuals, forecasts = [], []
    for o in origins:
        pred = spec.fn(y[:o], start, horizon)
        if len(pred) != horizon:
            raise ModelError("method returned the wrong number of days")
        actuals.append(y[o:o + horizon])
        forecasts.append(pred)
    a, f = np.concatenate(actuals), np.concatenate(forecasts)
    return BacktestResult(len(origins), len(a), mae(a, f), rmse(a, f), wape(a, f), a - f)
