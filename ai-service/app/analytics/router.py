"""HTTP endpoint for seasonal and festival demand analysis."""
from fastapi import APIRouter, Depends

from app.analytics.service import run_seasonality
from app.core.security import require_api_key
from app.schemas.seasonal import SeasonalRequest, SeasonalResponse

router = APIRouter(
    prefix="/analytics", tags=["analytics"], dependencies=[Depends(require_api_key)]
)


@router.post("/seasonality", response_model=SeasonalResponse)
def seasonality(body: SeasonalRequest) -> SeasonalResponse:
    return run_seasonality(body)
