"""HTTP endpoint for price trend analysis (Prompt 19)."""
from fastapi import APIRouter, Depends, HTTPException

from app.core.security import require_api_key
from app.pricing.trend_analysis import PriceObservation, PriceSeriesError, analyze_price_trend
from app.schemas.price_trends import PriceTrendRequest, PriceTrendResponse

router = APIRouter(
    prefix="/pricing", tags=["pricing"], dependencies=[Depends(require_api_key)]
)


@router.post("/trends", response_model=PriceTrendResponse)
def price_trends(req: PriceTrendRequest) -> dict:
    """
    Analyse recorded market-price observations for one commodity.

    The service is stateless: the caller sends the observations. Nothing is
    stored, and no prices are fetched or invented here. Plain `def` so FastAPI
    runs the CPU-bound calculation in its thread pool.
    """
    observations = [PriceObservation(**o.model_dump()) for o in req.observations]
    try:
        return analyze_price_trend(
            observations,
            commodity=req.commodity,
            market=req.market,
            unit=req.unit,
            as_of=req.as_of,
            horizon_days=req.horizon_days,
        )
    except PriceSeriesError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
