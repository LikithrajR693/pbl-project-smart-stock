"""Request and response schemas for POST /pricing/trends (Prompt 19)."""
from __future__ import annotations

from datetime import date
from typing import List, Literal, Optional

from pydantic import BaseModel, Field, model_validator


# ----------------------------------------------------------------- request
class PriceObservationIn(BaseModel):
    """One recorded market-price observation (same fields as Prompt 18 stores)."""
    commodity: str = Field(min_length=1, max_length=100)
    market: str = Field(min_length=1, max_length=150)
    location: Optional[str] = Field(default=None, max_length=150)
    observation_date: date
    min_price: Optional[float] = Field(default=None, ge=0)
    max_price: Optional[float] = Field(default=None, ge=0)
    modal_price: float = Field(gt=0)
    unit: str = Field(min_length=1, max_length=30)
    source: str = Field(min_length=1, max_length=100)

    @model_validator(mode="after")
    def _check_price_range(self):
        if self.min_price is not None and self.min_price > self.modal_price:
            raise ValueError("min_price cannot be greater than modal_price")
        if self.max_price is not None and self.max_price < self.modal_price:
            raise ValueError("max_price cannot be less than modal_price")
        return self


class PriceTrendRequest(BaseModel):
    commodity: str = Field(min_length=1, max_length=100)
    market: Optional[str] = Field(default=None, max_length=150)
    unit: Optional[str] = Field(default=None, max_length=30)
    as_of: Optional[date] = Field(default=None, description="Defaults to today.")
    horizon_days: int = Field(default=7, ge=1, le=14, description="Days after as_of.")
    observations: List[PriceObservationIn] = Field(default_factory=list, max_length=5000)


# ---------------------------------------------------------------- response
class LatestObservation(BaseModel):
    """OBSERVED: a real recorded price."""
    kind: Literal["OBSERVED"]
    commodity: str
    market: str
    location: Optional[str] = None
    observation_date: date
    modal_price: float
    min_price: Optional[float] = None
    max_price: Optional[float] = None
    unit: str
    source: str
    age_days: int
    is_stale: bool


class SeriesSummary(BaseModel):
    points_used: int
    first_date: date
    last_date: date
    span_days: int
    sources: List[str]
    duplicate_dates_collapsed: int


class PriceChange(BaseModel):
    """CALCULATED: derived from recorded observations only."""
    kind: Literal["CALCULATED"]
    period: Literal["daily", "weekly", "monthly"]
    days: int
    status: Literal["OK", "INSUFFICIENT_DATA"]
    direction: Optional[Literal["UP", "DOWN", "FLAT"]] = None
    from_date: Optional[date] = None
    from_price: Optional[float] = None
    to_date: date
    to_price: float
    absolute_change: Optional[float] = None
    percent_change: Optional[float] = None
    reason: Optional[str] = None


class TrendInfo(BaseModel):
    """CALCULATED: trend label for the recent window."""
    kind: Literal["CALCULATED"]
    status: Literal["OK", "INSUFFICIENT_DATA"]
    direction: Optional[Literal["INCREASING", "DECREASING", "STABLE"]] = None
    method: str
    window_days: int
    window_start: date
    window_end: date
    points_used: int
    slope_per_day: Optional[float] = None
    percent_change_over_window: Optional[float] = None
    p_value: Optional[float] = None
    explanation: Optional[str] = None


class BacktestInfo(BaseModel):
    cases: int
    mape_pct: float
    mae: float
    naive_mae: float
    beats_naive: bool


class ForecastInfo(BaseModel):
    """FORECAST: an estimate, never a confirmed market price."""
    kind: Literal["FORECAST"]
    status: Literal["AVAILABLE", "WITHHELD"]
    reasons: List[str] = Field(default_factory=list)
    horizon_days: int
    target_date: date
    days_from_last_observation: int
    method: Optional[Literal["THEIL_SEN_TREND", "LAST_OBSERVED_PRICE"]] = None
    point_estimate: Optional[float] = None
    interval_low: Optional[float] = None
    interval_high: Optional[float] = None
    interval_level: float
    unit: Optional[str] = None
    expected_change_pct: Optional[float] = None
    confidence: Optional[Literal["LOW", "MEDIUM", "HIGH"]] = None
    backtest: Optional[BacktestInfo] = None
    is_confirmed_price: bool
    disclaimer: str
    notes: List[str] = Field(default_factory=list)


class PriceTrendResponse(BaseModel):
    commodity: str
    market: Optional[str] = None
    unit: Optional[str] = None
    as_of: date
    status: Literal["OK", "NO_DATA"]
    latest_observation: Optional[LatestObservation] = None
    series_summary: Optional[SeriesSummary] = None
    changes: List[PriceChange] = Field(default_factory=list)
    trend: Optional[TrendInfo] = None
    forecast: Optional[ForecastInfo] = None
    warnings: List[str] = Field(default_factory=list)
