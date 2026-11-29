"""SmartStock AI service entry point.

Run from the ai-service folder:  uvicorn app.main:app --reload --port 8000
"""
from dataclasses import asdict
from datetime import date, timedelta

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.procurement.stockout import (PRIORITY_RANK, IncomingPurchase, StockoutConfig,
                                      StockoutInput, analyze_product)
from app.schemas.common import HealthResponse, SalesHistory, ValidationProbeResponse
from app.schemas.stockout import StockoutItem, StockoutRequest, StockoutResponse, StockoutSummary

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


METHOD_NOTE = (
    "Calculated estimate, not a guarantee. Demand is assumed constant at the forecast (or average sales) rate; "
    "overdue purchases are not counted; the range is a +/- demand what-if, not a statistical interval."
)


@app.post("/v1/procurement/stockout", response_model=StockoutResponse, tags=["procurement"])
def estimate_stockout(body: StockoutRequest) -> StockoutResponse:
    """Estimate days until stockout and Critical/High/Medium/Low priority per product."""
    as_of = body.as_of or date.today()
    cfg = StockoutConfig(**body.config.model_dump())
    results = []
    for p in body.products:
        incoming = [IncomingPurchase(i.quantity, float((i.expected_date - as_of).days))
                    for i in p.incoming_purchases]
        results.append(analyze_product(StockoutInput(
            product_id=p.product_id, name=p.name, unit=p.unit, current_stock=p.current_stock,
            avg_daily_sales=p.avg_daily_sales, forecast_daily_demand=p.forecast_daily_demand,
            lead_time_days=p.lead_time_days, min_stock_level=p.min_stock_level, incoming=incoming), cfg))
    results.sort(key=lambda r: (PRIORITY_RANK[r.priority],
                                r.days_until_stockout if r.days_until_stockout is not None else float("inf")))
    items = [StockoutItem(**asdict(r),
                          estimated_stockout_date=(as_of + timedelta(days=r.days_until_stockout))
                          if r.days_until_stockout is not None else None) for r in results]
    count = lambda k: sum(1 for r in results if r.priority == k)
    return StockoutResponse(
        store_id=body.store_id, as_of=as_of, method_note=METHOD_NOTE,
        summary=StockoutSummary(critical=count("CRITICAL"), high=count("HIGH"),
                                medium=count("MEDIUM"), low=count("LOW")),
        items=items)
