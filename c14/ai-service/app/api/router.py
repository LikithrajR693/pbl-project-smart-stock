from fastapi import APIRouter

from app.forecasting.router import router as forecasting_router
from app.pricing.router import router as pricing_router
from app.procurement.alerts_router import router as alerts_router
from app.procurement.router import router as procurement_router

api_router = APIRouter(prefix="/api/v1")
api_router.include_router(forecasting_router)
api_router.include_router(pricing_router)
api_router.include_router(procurement_router)
api_router.include_router(alerts_router)
