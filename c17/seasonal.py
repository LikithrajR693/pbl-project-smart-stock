"""Request/response schemas for seasonal and festival intelligence (Prompt 17)."""
from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from app.schemas.common import SalesPoint

Status = Literal["INCREASING", "DECREASING", "NO_CLEAR_CHANGE", "INSUFFICIENT_DATA"]


class OccurrenceIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    start: date
    end: date

    @model_validator(mode="after")
    def check(self) -> "OccurrenceIn":
        if self.end < self.start:
            raise ValueError("occurrence end is before start")
        if (self.end - self.start).days > 120:
            raise ValueError("an occurrence cannot be longer than 120 days")
        return self


class RecurringIn(BaseModel):
    """Fixed yearly date range, e.g. a season. May wrap the year end (Dec to Feb)."""
    model_config = ConfigDict(extra="forbid")
    start_month: int = Field(ge=1, le=12)
    start_day: int = Field(ge=1, le=31)
    end_month: int = Field(ge=1, le=12)
    end_day: int = Field(ge=1, le=31)

    @model_validator(mode="after")
    def valid_dates(self) -> "RecurringIn":
        for m, d in ((self.start_month, self.start_day), (self.end_month, self.end_day)):
            try:
                date(2000, m, d)
            except ValueError:
                raise ValueError(f"invalid month/day: {m}/{d}")
        return self


class EventIn(BaseModel):
    """Owner-configured event. Give explicit `occurrences` (best for festivals whose dates move
    each year) OR a `recurring` yearly range (seasons). Include past years so patterns can be learned."""
    model_config = ConfigDict(extra="forbid")
    name: str = Field(min_length=1, max_length=100)
    kind: Literal["festival", "season"] = "festival"
    occurrences: list[OccurrenceIn] = Field(default_factory=list, max_length=30)
    recurring: RecurringIn | None = None
    lead_in_days: int | None = Field(default=None, ge=0, le=30)
    product_ids: list[int] | None = Field(default=None, max_length=500)

    @model_validator(mode="after")
    def exactly_one_source(self) -> "EventIn":
        if bool(self.occurrences) == (self.recurring is not None):
            raise ValueError("provide either occurrences or recurring (not both, not neither)")
        return self


class SeasonalConfigIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    lead_in_days: int = Field(default=7, ge=0, le=30)
    baseline_days: int = Field(default=28, ge=14, le=90)
    change_threshold_pct: float = Field(default=15.0, ge=1, le=200)
    min_baseline_units: float = Field(default=5.0, ge=0)
    lookahead_days: int = Field(default=60, ge=1, le=365)


class ProductSalesIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    product_id: int = Field(gt=0)
    name: str = Field(min_length=1, max_length=200)
    unit: str = Field(default="unit", max_length=20)
    points: list[SalesPoint] = Field(default_factory=list, max_length=1830)

    @field_validator("points")
    @classmethod
    def unique_sorted(cls, pts: list[SalesPoint]) -> list[SalesPoint]:
        days = [p.day for p in pts]
        if len(days) != len(set(days)):
            raise ValueError("duplicate dates in sales history")
        return pts


class SeasonalRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    store_id: int = Field(gt=0)
    as_of: date | None = None
    config: SeasonalConfigIn = Field(default_factory=SeasonalConfigIn)
    events: list[EventIn] = Field(min_length=1, max_length=50)
    products: list[ProductSalesIn] = Field(min_length=1, max_length=500)

    @model_validator(mode="after")
    def unique(self) -> "SeasonalRequest":
        if len({e.name for e in self.events}) != len(self.events):
            raise ValueError("duplicate event names")
        if len({p.product_id for p in self.products}) != len(self.products):
            raise ValueError("duplicate product_id in products")
        return self


class ObservationOut(BaseModel):
    event_start: date
    event_end: date
    baseline_daily_avg: float
    event_daily_avg: float
    ratio: float


class SeasonalProductOut(BaseModel):
    product_id: int
    name: str
    unit: str
    status: Status
    estimated_demand_change_pct: float | None
    observed_change_range_pct: list[float] | None
    occurrences_used: int
    evidence_level: Literal["none", "very_limited", "limited", "moderate"]
    base_daily_average: float | None
    expected_daily_demand_during_event: float | None
    observations: list[ObservationOut]
    explanation: list[str]
    warnings: list[str]


class SeasonalEventOut(BaseModel):
    name: str
    kind: str
    start: date
    end: date
    lead_in_start: date
    days_until_start: int
    phase: Literal["upcoming", "in_progress"]
    past_occurrences_in_history: int
    increasing_products: int
    insufficient_data_products: int
    products: list[SeasonalProductOut]
    warnings: list[str]


class SeasonalResponse(BaseModel):
    store_id: int
    as_of: date
    method_note: str
    events: list[SeasonalEventOut]
