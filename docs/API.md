# API documentation (extracted from source)

Routes are read from annotations/decorators; request/response schemas are NOT extracted. If the AI service is running, its generated docs at `/docs` (OpenAPI) are the authoritative reference.

## Spring Boot endpoints

None detected.

## FastAPI endpoints

| Method | Path | Handler | File |
|---|---|---|---|
| GET | `/health` | health | ai-service/app/api/health.py |
| POST | `/forecasting/predict` | predict | ai-service/app/forecasting/router.py |
| POST | `/v1/procurement/stockout` | estimate_stockout | ai-service/app/main.py |
| POST | `/v1/validate/sales-history` | validate_sales_history | ai-service/app/main.py |

## FastAPI router mounting (prefixes added here are not resolved in the table above)

- `app.include_router(health_router)` (ai-service/app/main.py)
- `app.include_router(api_router)` (ai-service/app/main.py)
- `api_router.include_router(forecasting_router)` (ai-service/app/api/router.py)
