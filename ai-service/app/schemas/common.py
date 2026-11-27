from datetime import date
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

Id = Annotated[str, Field(min_length=1, max_length=64, pattern=r"^[A-Za-z0-9_\-:.]+$")]


class StrictModel(BaseModel):
    """Base for all request bodies: unknown fields are rejected."""

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)


class DateRange(StrictModel):
    start: date
    end: date

    @model_validator(mode="after")
    def check_order(self):
        if self.end < self.start:
            raise ValueError("end must be on or after start")
        return self


class ErrorDetail(BaseModel):
    field: str
    message: str


class ErrorResponse(BaseModel):
    error: str
    details: list[ErrorDetail] = []


class HealthResponse(BaseModel):
    status: Literal["ok"] = "ok"
    service: str = "smartstock-ai-service"
    version: str
    modules: list[str]


class SalesPoint(BaseModel):
    """One day of sales for one product."""

    model_config = ConfigDict(extra="forbid")

    day: date
    quantity: float = Field(ge=0, description="Net units sold that day (never negative)")


class SalesHistory(BaseModel):
    """Validated daily sales history used by forecasting endpoints."""

    model_config = ConfigDict(extra="forbid")

    store_id: int = Field(gt=0)
    product_id: int = Field(gt=0)
    points: list[SalesPoint] = Field(default_factory=list, max_length=3650)

    @field_validator("points")
    @classmethod
    def days_must_be_unique_and_sorted(cls, points: list[SalesPoint]) -> list[SalesPoint]:
        days = [point.day for point in points]
        if len(days) != len(set(days)):
            raise ValueError("duplicate dates in sales history")
        if days != sorted(days):
            raise ValueError("sales history must be in chronological order")
        return points


class ValidationProbeResponse(BaseModel):
    store_id: int
    product_id: int
    days_received: int
    first_day: date | None
    last_day: date | None
    total_quantity: float
