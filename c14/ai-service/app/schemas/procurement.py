"""Schemas for the CAPI (Context-Aware Procurement Intelligence) engine.

Every field the engine uses is either supplied by the caller (the Spring Boot
backend, which reads it from MySQL / the forecasting and price modules) or is
explicitly optional. The engine never invents data: when an optional input is
missing it falls back to a documented default AND records that fact in the
recommendation's `assumptions` list.
"""
from __future__ import annotations

from datetime import date
from enum import Enum
from typing import Optional, Union

from pydantic import BaseModel, ConfigDict, Field, model_validator


class Priority(str, Enum):
    CRITICAL = "CRITICAL"
    HIGH = "HIGH"
    MEDIUM = "MEDIUM"
    LOW = "LOW"


class Action(str, Enum):
    ORDER_NOW = "ORDER_NOW"                  # place the order today
    ORDER_SOON = "ORDER_SOON"                # deadline within `order_soon_days`
    PLAN_ORDER = "PLAN_ORDER"                # needed, but the deadline is further away
    DEFER = "DEFER"                          # needed later; prices are falling, so wait
    EXPEDITE_INCOMING = "EXPEDITE_INCOMING"  # no new order, but an open order arrives too late
    CONSTRAINED = "CONSTRAINED"              # stock is needed but budget/storage/shelf life block it
    NO_ACTION = "NO_ACTION"


# --------------------------------------------------------------------------
# Configuration (all RAPS factors are normalized and configurable here)
# --------------------------------------------------------------------------
class CAPIConfig(BaseModel):
    """Tunable parameters. Defaults are starting points, not validated optima.

    Calibrate them in the Prompt 28 experiments before claiming any result.
    """

    model_config = ConfigDict(extra="forbid")

    # RAPS context weights (demand, price, supplier). Normalized to sum to 1.
    weight_demand: float = Field(0.40, ge=0)
    weight_price: float = Field(0.35, ge=0)
    weight_supplier: float = Field(0.25, ge=0)
    # How much the context factors can add on top of stockout risk (0..1).
    context_influence: float = Field(0.60, ge=0, le=1)

    # RAPS penalties (multiplicative damping). Their sum must be <= 1.
    penalty_expiry: float = Field(0.30, ge=0, le=1)
    penalty_budget: float = Field(0.15, ge=0, le=1)
    penalty_storage: float = Field(0.15, ge=0, le=1)

    # Quantity model
    cover_days: float = Field(14.0, ge=0, description="Days of demand to hold beyond the lead time")
    safety_stock_factor: float = Field(0.25, ge=0, description="Used only when demand std-dev is unknown")
    service_level_z: float = Field(1.65, ge=0, description="z-score used when demand std-dev is known")

    # Supplier reliability
    default_reliability: float = Field(0.80, ge=0, le=1)
    reliability_lead_buffer: float = Field(0.50, ge=0, description="Extra lead time fraction at reliability 0")

    # Price handling
    price_action_threshold_pct: float = Field(5.0, ge=0)
    price_trend_cap_pct: float = Field(20.0, gt=0, description="Price rise that maps to price_risk = 1")
    price_buy_ahead_gain: float = Field(1.0, ge=0)
    max_buy_ahead_fraction: float = Field(0.50, ge=0, le=2)
    max_defer_fraction: float = Field(0.30, ge=0, le=1)
    default_observed_price_confidence: float = Field(0.80, ge=0, le=1)
    default_forecast_price_confidence: float = Field(0.50, ge=0, le=1)

    # Demand / seasonality
    demand_growth_cap: float = Field(1.0, gt=0, description="Demand growth (as a fraction) that maps to demand_risk = 1")
    default_seasonal_confidence: float = Field(0.50, ge=0, le=1)

    # Priority thresholds
    high_buffer_days: float = Field(3.0, ge=0)
    medium_buffer_days: float = Field(7.0, ge=0)
    raps_high_threshold: float = Field(70.0, ge=0, le=100)
    raps_medium_threshold: float = Field(40.0, ge=0, le=100)
    order_soon_days: float = Field(3.0, ge=0)

    # Shelf life
    shelf_life_usable_fraction: float = Field(0.70, gt=0, le=1)

    @model_validator(mode="after")
    def _check(self) -> "CAPIConfig":
        if self.weight_demand + self.weight_price + self.weight_supplier <= 0:
            raise ValueError("At least one RAPS context weight must be greater than 0")
        if self.penalty_expiry + self.penalty_budget + self.penalty_storage > 1.0 + 1e-9:
            raise ValueError("RAPS penalty weights must sum to at most 1")
        if self.raps_medium_threshold >= self.raps_high_threshold:
            raise ValueError("raps_medium_threshold must be below raps_high_threshold")
        if self.high_buffer_days > self.medium_buffer_days:
            raise ValueError("high_buffer_days must not exceed medium_buffer_days")
        return self


# --------------------------------------------------------------------------
# Request
# --------------------------------------------------------------------------
class ProductContext(BaseModel):
    """Everything CAPI may know about one product. Optional means 'may be unknown'."""

    model_config = ConfigDict(extra="forbid")

    product_id: Union[int, str]
    name: str = Field(min_length=1, max_length=200)
    unit: str = "unit"

    # Stock and sales (from MySQL)
    current_stock: float = Field(ge=0)
    min_stock_level: float = Field(0, ge=0)
    avg_daily_sales: float = Field(0, ge=0)
    history_days: int = Field(0, ge=0, description="Days of sales history behind avg_daily_sales")

    # Forecast (from the forecasting module, Prompt 15)
    forecast_daily_demand: Optional[float] = Field(None, ge=0)
    forecast_includes_seasonality: bool = False
    demand_std_daily: Optional[float] = Field(None, ge=0)

    # Open purchase orders (from MySQL)
    incoming_quantity: float = Field(0, ge=0)
    incoming_eta_days: Optional[float] = Field(None, ge=0)

    # Supplier
    lead_time_days: float = Field(ge=0)
    supplier_reliability: Optional[float] = Field(None, ge=0, le=1)
    unit_cost: float = Field(gt=0, description="Current supplier purchase price per unit")
    order_multiple: float = Field(1, gt=0)
    min_order_quantity: float = Field(0, ge=0)

    # Market price movement (from the price module, Prompts 18-19)
    price_change_pct: Optional[float] = Field(None, gt=-100)
    price_trend_source: Optional[str] = None
    price_trend_is_forecast: bool = False
    price_confidence: Optional[float] = Field(None, ge=0, le=1)

    # Seasonal / festival signal (from Prompt 17)
    seasonal_uplift_pct: Optional[float] = Field(None, gt=-100)
    seasonal_event: Optional[str] = None
    seasonal_confidence: Optional[float] = Field(None, ge=0, le=1)

    # Expiry and storage
    shelf_life_days: Optional[float] = Field(None, gt=0)
    nearest_expiry_days: Optional[float] = Field(None, ge=0)
    expiring_quantity: Optional[float] = Field(None, ge=0)
    max_storage_quantity: Optional[float] = Field(None, gt=0)


class CAPIRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    store_id: Optional[int] = None
    as_of_date: date = Field(default_factory=date.today)
    available_budget: Optional[float] = Field(None, ge=0)
    products: list[ProductContext] = Field(min_length=1, max_length=5000)
    config: CAPIConfig = Field(default_factory=CAPIConfig)

    @model_validator(mode="after")
    def _unique_ids(self) -> "CAPIRequest":
        ids = [str(p.product_id) for p in self.products]
        if len(ids) != len(set(ids)):
            raise ValueError("product_id values must be unique within a request")
        return self


# --------------------------------------------------------------------------
# Response
# --------------------------------------------------------------------------
class ScoreComponents(BaseModel):
    """All normalized to 0..1."""

    stockout_risk: float
    demand_risk: float
    price_risk: float
    supplier_risk: float
    expiry_risk: float
    budget_pressure: float
    storage_pressure: float


class QuantityBreakdown(BaseModel):
    demand_per_day: float
    effective_lead_time_days: float
    days_until_stockout: Optional[float]
    inventory_position: float
    safety_stock: float
    cover_days_used: float
    target_stock_level: float
    raw_need: float
    after_rounding: float
    after_storage_cap: float
    after_shelf_life_cap: float
    after_budget_cap: float
    final_quantity: float


class Recommendation(BaseModel):
    product_id: Union[int, str]
    name: str
    unit: str
    priority: Priority
    action: Action
    raps: float = Field(description="Risk-Adjusted Procurement Score, 0-100")
    components: ScoreComponents
    recommended_quantity: float
    estimated_cost: float
    order_by_date: Optional[date]
    days_until_order_deadline: Optional[float]
    expected_stockout_date: Optional[date]
    confidence: float = Field(description="Heuristic data-completeness score 0-1, NOT a statistical probability")
    confidence_label: str
    reasons: list[str]
    constraints_applied: list[str]
    uncertainty: list[str]
    assumptions: list[str]
    data_used: dict[str, Union[float, int, str, bool, None]]
    breakdown: QuantityBreakdown


class CAPISummary(BaseModel):
    products_evaluated: int
    products_to_order: int
    total_estimated_cost: float
    available_budget: Optional[float]
    budget_remaining: Optional[float]
    by_priority: dict[str, int]
    by_action: dict[str, int]


class CAPIResponse(BaseModel):
    methodology_version: str
    as_of_date: date
    store_id: Optional[int]
    requires_owner_approval: bool = True
    orders_placed: int = 0
    summary: CAPISummary
    items: list[Recommendation]
    config_used: CAPIConfig
