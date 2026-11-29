"""HTTP endpoints for procurement recommendations, explanations and alerts.

All endpoints are stateless and advisory: the Spring Boot backend sends the data it
read from MySQL and decides what to store. Nothing here places an order.
"""
from __future__ import annotations

from datetime import date
from typing import Any, Optional

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from app.core.security import require_api_key
from app.procurement.alerts import AlertConfig, generate_alerts, reconcile
from app.procurement.capi import run_capi
from app.procurement.explanations import build_explanations
from app.schemas.procurement import CAPIRequest, CAPIResponse

router = APIRouter(
    prefix="/procurement",
    tags=["procurement"],
    dependencies=[Depends(require_api_key)],
)

MAX_ITEMS = 500


class ItemsRequest(BaseModel):
    """Recommendation items in the contract documented in explanations.py."""

    model_config = ConfigDict(extra="forbid")
    items: list[dict[str, Any]] = Field(min_length=1, max_length=MAX_ITEMS)
    as_of: Optional[date] = None


class AlertConfigIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    stockout_warning_buffer_days: float = Field(default=3.0, ge=0, le=60)
    seasonal_warning_days: int = Field(default=21, ge=1, le=120)
    seasonal_min_change_pct: float = Field(default=10.0, ge=0, le=500)


class AlertsRequest(ItemsRequest):
    config: AlertConfigIn = Field(default_factory=AlertConfigIn)
    # Dedupe keys of OPEN/ACKNOWLEDGED notifications. When supplied, the response
    # also says which alerts are new and which active ones should be resolved.
    active_keys: Optional[list[str]] = Field(default=None, max_length=5000)


@router.post("/recommendations", response_model=CAPIResponse)
def recommendations(body: CAPIRequest) -> CAPIResponse:
    """Run the CAPI engine. Advisory only: requires_owner_approval is always true."""
    return run_capi(body)


@router.post("/explanations")
def explanations(body: ItemsRequest) -> dict[str, Any]:
    try:
        return {"explanations": build_explanations(body.items, body.as_of)}
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc


@router.post("/alerts")
def alerts(body: AlertsRequest) -> dict[str, Any]:
    try:
        current = generate_alerts(body.items, body.as_of, AlertConfig(**body.config.model_dump()))
        result: dict[str, Any] = {"alerts": current}
        if body.active_keys is not None:
            result["reconciliation"] = reconcile(body.active_keys, current, body.items)
        return result
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
