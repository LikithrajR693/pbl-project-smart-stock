import logging
from dataclasses import asdict
from datetime import date, timedelta

from fastapi import Depends, FastAPI

from app.api.health import router as health_router
from app.api.router import api_router
from app.core.config import get_settings
from app.core.errors import register_exception_handlers
from app.core.security import require_api_key
from app.procurement.stockout import (
    PRIORITY_RANK,
    IncomingPurchase,
    StockoutConfig,
    StockoutInput,
    analyze_product,
)
from app.schemas.common import (
    SalesHistory,
    ValidationProbeResponse,
)
from app.schemas.stockout import (
    StockoutItem,
    StockoutRequest,
    StockoutResponse,
    StockoutSummary,
)

METHOD_NOTE = (
    "Calculated estimate, not a guarantee. Demand is assumed constant at the forecast "
    "(or average sales) rate; overdue purchases are not counted; the range is a +/- "
    "demand what-if, not a statistical interval."
)


def create_app() -> FastAPI:
    settings = get_settings()
    logging.basicConfig(level=settings.log_level)

    app = FastAPI(title=settings.app_name, version=settings.app_version)
    register_exception_handlers(app)
    app.include_router(health_router)
    app.include_router(api_router)
    return app


app = create_app()


@app.post(
    "/v1/validate/sales-history",
    response_model=ValidationProbeResponse,
    dependencies=[Depends(require_api_key)],
)
def validate_sales_history(body: SalesHistory) -> ValidationProbeResponse:
    points = body.points
    return ValidationProbeResponse(
        store_id=body.store_id,
        product_id=body.product_id,
        days_received=len(points),
        first_day=points[0].day if points else None,
        last_day=points[-1].day if points else None,
        total_quantity=round(sum(point.quantity for point in points), 3),
    )


@app.post(
    "/v1/procurement/stockout",
    response_model=StockoutResponse,
    dependencies=[Depends(require_api_key)],
)
def estimate_stockout(body: StockoutRequest) -> StockoutResponse:
    as_of = body.as_of or date.today()
    config = StockoutConfig(**body.config.model_dump())
    results = []
    for product in body.products:
        incoming = [
            IncomingPurchase(
                purchase.quantity,
                float((purchase.expected_date - as_of).days),
            )
            for purchase in product.incoming_purchases
        ]
        results.append(
            analyze_product(
                StockoutInput(
                    product_id=product.product_id,
                    name=product.name,
                    unit=product.unit,
                    current_stock=product.current_stock,
                    avg_daily_sales=product.avg_daily_sales,
                    forecast_daily_demand=product.forecast_daily_demand,
                    lead_time_days=product.lead_time_days,
                    min_stock_level=product.min_stock_level,
                    incoming=incoming,
                ),
                config,
            )
        )

    results.sort(
        key=lambda result: (
            PRIORITY_RANK[result.priority],
            result.days_until_stockout
            if result.days_until_stockout is not None
            else float("inf"),
        )
    )
    items = [
        StockoutItem(
            **asdict(result),
            estimated_stockout_date=(
                as_of + timedelta(days=result.days_until_stockout)
                if result.days_until_stockout is not None
                else None
            ),
        )
        for result in results
    ]
    count = lambda priority: sum(1 for result in results if result.priority == priority)
    return StockoutResponse(
        store_id=body.store_id,
        as_of=as_of,
        method_note=METHOD_NOTE,
        summary=StockoutSummary(
            critical=count("CRITICAL"),
            high=count("HIGH"),
            medium=count("MEDIUM"),
            low=count("LOW"),
        ),
        items=items,
    )
