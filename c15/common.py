"""Shared request/response schemas for the SmartStock AI service.

The AI service is stateless and read-only: it receives data from the Spring Boot
backend, returns results, and never writes stock or financial records.
"""
from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator


class HealthResponse(BaseModel):
    status: Literal["ok"] = "ok"
    service: str = "smartstock-ai-service"
    version: str
    modules: list[str]


class ErrorResponse(BaseModel):
    error: str
    detail: str | None = None


class SalesPoint(BaseModel):
    """One day of sales for one product. Units are the product's own unit (kg, litre, piece)."""

    model_config = ConfigDict(extra="forbid")

    day: date
    quantity: float = Field(ge=0, description="Net units sold that day (never negative)")


class SalesHistory(BaseModel):
    """Validated daily sales history for one product, used by later forecasting prompts."""

    model_config = ConfigDict(extra="forbid")

    store_id: int = Field(gt=0)
    product_id: int = Field(gt=0)
    points: list[SalesPoint] = Field(default_factory=list, max_length=3650)

    @field_validator("points")
    @classmethod
    def days_must_be_unique_and_sorted(cls, pts: list[SalesPoint]) -> list[SalesPoint]:
        days = [p.day for p in pts]
        if len(days) != len(set(days)):
            raise ValueError("duplicate dates in sales history")
        if days != sorted(days):
            raise ValueError("sales history must be in chronological order")
        return pts


class ValidationProbeResponse(BaseModel):
    store_id: int
    product_id: int
    days_received: int
    first_day: date | None
    last_day: date | None
    total_quantity: float
