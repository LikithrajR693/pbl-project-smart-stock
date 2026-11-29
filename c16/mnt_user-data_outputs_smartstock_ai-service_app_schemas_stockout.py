"""Request/response schemas for stockout estimation (Prompt 16)."""
from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

Priority = Literal["CRITICAL", "HIGH", "MEDIUM", "LOW"]


class IncomingPurchaseIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    quantity: float = Field(gt=0, description="Quantity still to be received (open order balance)")
    expected_date: date


class StockoutConfigIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    safety_buffer_days: float = Field(default=3.0, ge=0, le=60)
    review_window_days: float = Field(default=7.0, gt=0, le=90)
    demand_uncertainty_pct: float = Field(default=20.0, ge=0, lt=100)
    horizon_days: float = Field(default=365.0, gt=0, le=730)


class StockoutProductIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    product_id: int = Field(gt=0)
    name: str = Field(min_length=1, max_length=200)
    unit: str = Field(default="unit", max_length=20)
    current_stock: float = Field(ge=0)
    avg_daily_sales: float | None = Field(default=None, ge=0)
    forecast_daily_demand: float | None = Field(default=None, ge=0)
    lead_time_days: float | None = Field(default=None, ge=0, le=365)
    min_stock_level: float | None = Field(default=None, ge=0)
    incoming_purchases: list[IncomingPurchaseIn] = Field(default_factory=list, max_length=50)


class StockoutRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    store_id: int = Field(gt=0)
    as_of: date | None = Field(default=None, description="Defaults to the service's current date")
    config: StockoutConfigIn = Field(default_factory=StockoutConfigIn)
    products: list[StockoutProductIn] = Field(min_length=1, max_length=2000)

    @model_validator(mode="after")
    def product_ids_unique(self) -> "StockoutRequest":
        ids = [p.product_id for p in self.products]
        if len(ids) != len(set(ids)):
            raise ValueError("duplicate product_id in products")
        return self


class StockoutItem(BaseModel):
    product_id: int
    name: str
    unit: str
    priority: Priority
    current_stock: float
    daily_demand_used: float
    demand_basis: Literal["forecast", "average_sales", "none"]
    lead_time_days: float
    days_until_stockout: float | None
    estimated_stockout_date: date | None
    days_until_stockout_without_incoming: float | None
    days_until_stockout_range: list[float | None]
    order_within_days: float | None
    priority_if_demand_higher: Priority
    incoming_counted_quantity: float
    explanation: list[str]
    warnings: list[str]


class StockoutSummary(BaseModel):
    critical: int
    high: int
    medium: int
    low: int


class StockoutResponse(BaseModel):
    store_id: int
    as_of: date
    method_note: str
    summary: StockoutSummary
    items: list[StockoutItem]
