"""SmartStock AI service entry point.

Run from the ai-service folder:  uvicorn app.main:app --reload --port 8000
"""
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.schemas.common import HealthResponse, SalesHistory, ValidationProbeResponse

VERSION = "0.1.0"
MODULES = ["forecasting", "pricing", "procurement", "analytics", "models", "schemas"]

app = FastAPI(
    title="SmartStock AI Service",
    version=VERSION,
    description="Stateless, read-only intelligence service. It recommends; the backend decides and records.",
)


@app.exception_handler(RequestValidationError)
async def validation_handler(_: Request, exc: RequestValidationError) -> JSONResponse:
    # Consistent, readable validation errors for the Spring Boot backend.
    problems = [f"{'.'.join(str(p) for p in e['loc'])}: {e['msg']}" for e in exc.errors()]
    return JSONResponse(status_code=422, content={"error": "invalid_request", "detail": "; ".join(problems)})


@app.get("/health", response_model=HealthResponse, tags=["system"])
def health() -> HealthResponse:
    return HealthResponse(version=VERSION, modules=MODULES)


@app.post("/v1/validate/sales-history", response_model=ValidationProbeResponse, tags=["system"])
def validate_sales_history(body: SalesHistory) -> ValidationProbeResponse:
    """Validation-only endpoint: checks the sales-history contract. No forecasting yet."""
    pts = body.points
    return ValidationProbeResponse(
        store_id=body.store_id,
        product_id=body.product_id,
        days_received=len(pts),
        first_day=pts[0].day if pts else None,
        last_day=pts[-1].day if pts else None,
        total_quantity=round(sum(p.quantity for p in pts), 3),
    )
