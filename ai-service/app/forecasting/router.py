from fastapi import APIRouter, Depends, HTTPException, status

from app.core.security import require_api_key
from app.schemas.forecasting import ForecastRequest

router = APIRouter(
    prefix="/forecasting", tags=["forecasting"], dependencies=[Depends(require_api_key)]
)


@router.post("/predict")
def predict(payload: ForecastRequest):
    """Validates the request, then reports that forecasting is not built yet."""
    raise HTTPException(status.HTTP_501_NOT_IMPLEMENTED, "Forecasting is not implemented yet")
