from __future__ import annotations

from datetime import date
from typing import Any

from pydantic import Field, model_validator

from app.schemas.common import StrictModel


_DATE_FIELDS = {
    "event_date",
    "order_by_date",
    "observation_date",
    "target_date",
    "as_of",
}


def _parse_nested_dates(value: Any) -> Any:
    if isinstance(value, dict):
        return {
            key: date.fromisoformat(item) if key in _DATE_FIELDS and isinstance(item, str) else
            _parse_nested_dates(item)
            for key, item in value.items()
        }
    if isinstance(value, list):
        return [_parse_nested_dates(item) for item in value]
    return value


def _validate_items(value: Any) -> Any:
    if not isinstance(value, list):
        return value
    for index, item in enumerate(value):
        if not isinstance(item, dict):
            raise ValueError(f"items[{index}] must be an object")
        for key in ("store_id", "product_id", "product_name"):
            if item.get(key) is None:
                raise ValueError(f"items[{index}].{key} is required")
    return _parse_nested_dates(value)


class ProcurementExplanationRequest(StrictModel):
    items: list[dict[str, Any]] = Field(min_length=1, max_length=5000)
    as_of: date | None = None

    @model_validator(mode="before")
    @classmethod
    def validate_items(cls, value: Any) -> Any:
        if isinstance(value, dict) and "items" in value:
            value = dict(value)
            value["items"] = _validate_items(value["items"])
        return value


class AlertConfigRequest(StrictModel):
    stockout_warning_buffer_days: float = Field(default=3.0, ge=0)
    seasonal_warning_days: int = Field(default=21, ge=0)
    seasonal_min_change_pct: float = Field(default=10.0, ge=0)


class AlertGenerationRequest(ProcurementExplanationRequest):
    config: AlertConfigRequest = Field(default_factory=AlertConfigRequest)


class AlertReconcileRequest(AlertGenerationRequest):
    active_keys: list[str] = Field(default_factory=list, max_length=50000)
