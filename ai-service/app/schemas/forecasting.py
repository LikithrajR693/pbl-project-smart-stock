import datetime as dt
from typing import Literal

from pydantic import BaseModel, Field, model_validator

from app.schemas.common import Id, StrictModel

HORIZONS = (7, 14, 30)


class SalesPoint(StrictModel):
    date: dt.date
    quantity: float = Field(ge=0, allow_inf_nan=False)


class ForecastRequest(StrictModel):
    """Daily units sold for one product. Days without a record between the first
    and last record are treated as zero sales. Short histories are accepted and
    answered with an insufficient-data status instead of an error."""

    tenant_id: Id
    product_id: Id
    horizon_days: Literal[7, 14, 30]
    history: list[SalesPoint] = Field(min_length=1, max_length=5000)

    @model_validator(mode="after")
    def unique_dates(self):
        dates = [p.date for p in self.history]
        if len(dates) != len(set(dates)):
            raise ValueError("history contains duplicate dates")
        return self


class HorizonForecast(BaseModel):
    horizon_days: int
    expected_total: float
    lower_80: float
    upper_80: float


class DailyForecast(BaseModel):
    date: dt.date
    expected: float
    lower_80: float
    upper_80: float


class ModelEvaluation(BaseModel):
    model: str
    label: str
    status: Literal["evaluated", "not_eligible", "failed"]
    reason: str | None = None
    folds: int | None = None
    mae: float | None = None
    rmse: float | None = None
    wape: float | None = None  # fraction, 0.25 = 25%


class ForecastResponse(BaseModel):
    tenant_id: str
    product_id: str
    status: Literal["ok", "limited", "insufficient_data"]
    confidence: Literal["none", "low", "medium", "high"]
    history_days: int
    zero_filled_days: int
    last_history_date: dt.date
    selected_model: str | None
    validation_horizon_days: int
    horizons: list[HorizonForecast]
    daily: list[DailyForecast]
    evaluation: list[ModelEvaluation]
    warnings: list[str]
