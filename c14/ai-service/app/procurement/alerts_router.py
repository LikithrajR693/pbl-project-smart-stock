"""HTTP endpoints for procurement alerts and active-alert reconciliation."""
from fastapi import APIRouter, Depends

from app.core.security import require_api_key
from app.procurement.alerts import AlertConfig, generate_alerts, reconcile
from app.schemas.explanations import AlertGenerationRequest, AlertReconcileRequest

router = APIRouter(
    prefix="/alerts", tags=["alerts"], dependencies=[Depends(require_api_key)]
)


def _generate(request: AlertGenerationRequest) -> list[dict]:
    return generate_alerts(
        request.items,
        as_of=request.as_of,
        config=AlertConfig(**request.config.model_dump()),
    )


@router.post("")
def procurement_alerts(request: AlertGenerationRequest) -> list[dict]:
    """Generate current alerts; the AI service does not persist notifications."""
    return _generate(request)


@router.post("/reconcile")
def reconcile_procurement_alerts(request: AlertReconcileRequest) -> dict:
    """Return alert changes for the backend to persist transactionally."""
    alerts = _generate(request)
    state = reconcile(request.active_keys, alerts, request.items)
    return {"alerts": alerts, **state}
