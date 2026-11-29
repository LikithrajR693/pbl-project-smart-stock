"""Maps the seasonality API schemas to the analysis engine and back (no FastAPI)."""
from __future__ import annotations

from dataclasses import asdict
from datetime import date

from app.analytics.seasonality import (
    EventSpec,
    ProductSales,
    RecurringRule,
    SeasonalConfig,
    analyze,
)
from app.schemas.seasonal import SeasonalEventOut, SeasonalRequest, SeasonalResponse

METHOD_NOTE = (
    "Patterns are learned only from this store's own past sales around the events the owner "
    "configured. The estimate is the median of past uplifts and the range is the observed "
    "minimum to maximum, not a statistical interval. Past patterns may not repeat."
)



def run_seasonality(body: SeasonalRequest) -> SeasonalResponse:
    as_of = body.as_of or date.today()
    events = [
        EventSpec(
            name=e.name,
            kind=e.kind,
            occurrences=[(o.start, o.end) for o in e.occurrences],
            recurring=RecurringRule(**e.recurring.model_dump()) if e.recurring else None,
            lead_in_days=e.lead_in_days,
            product_ids=e.product_ids,
        )
        for e in body.events
    ]
    products = [
        ProductSales(
            product_id=p.product_id,
            name=p.name,
            unit=p.unit,
            daily={pt.day: float(pt.quantity) for pt in p.points},
        )
        for p in body.products
    ]
    results = analyze(events, products, as_of, SeasonalConfig(**body.config.model_dump()))

    out: list[SeasonalEventOut] = []
    for result in results:
        data = asdict(result)
        statuses = [p["status"] for p in data["products"]]
        out.append(
            SeasonalEventOut(
                **data,
                increasing_products=statuses.count("INCREASING"),
                insufficient_data_products=statuses.count("INSUFFICIENT_DATA"),
            )
        )
    return SeasonalResponse(
        store_id=body.store_id, as_of=as_of, method_note=METHOD_NOTE, events=out
    )
