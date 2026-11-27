from fastapi import APIRouter

from app.forecasting.router import router as forecasting_router

api_router = APIRouter(prefix="/api/v1")
api_router.include_router(forecasting_router)
# pricing, procurement and analytics routers are registered here in later stages
