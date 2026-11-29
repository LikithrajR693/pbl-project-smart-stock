# API documentation (extracted from source)

Routes are read from annotations/decorators; request/response schemas are NOT extracted. If the AI service is running, its generated docs at `/docs` (OpenAPI) are the authoritative reference.

## Spring Boot endpoints

| Method | Path | Handler | File |
|---|---|---|---|
| GET | `/api/auth/csrf` | csrf | backend/src/main/java/com/smartstock/auth/AuthController.java |
| POST | `/api/auth/login` | login | backend/src/main/java/com/smartstock/auth/AuthController.java |
| POST | `/api/auth/logout` | logout | backend/src/main/java/com/smartstock/auth/AuthController.java |
| GET | `/api/auth/me` | me | backend/src/main/java/com/smartstock/auth/AuthController.java |
| POST | `/api/auth/register` | register | backend/src/main/java/com/smartstock/auth/AuthController.java |
| POST | `/api/stores/{storeId}/invoices` | create | backend/src/main/java/com/smartstock/billing/BillingController.java |
| GET | `/api/stores/{storeId}/invoices` | search | backend/src/main/java/com/smartstock/billing/BillingController.java |
| GET | `/api/stores/{storeId}/invoices/{invoiceId}` | get | backend/src/main/java/com/smartstock/billing/BillingController.java |
| GET | `/api/stores/{storeId}/dashboard` | get | backend/src/main/java/com/smartstock/dashboard/DashboardController.java |
| GET | `/api/stores/{storeId}/finance/expenses` | listExpenses | backend/src/main/java/com/smartstock/finance/FinanceController.java |
| POST | `/api/stores/{storeId}/finance/expenses` | recordExpense | backend/src/main/java/com/smartstock/finance/FinanceController.java |
| GET | `/api/stores/{storeId}/finance/expenses/{expenseId}` | getExpense | backend/src/main/java/com/smartstock/finance/FinanceController.java |
| POST | `/api/stores/{storeId}/finance/expenses/{expenseId}/void` | voidExpense | backend/src/main/java/com/smartstock/finance/FinanceController.java |
| GET | `/api/stores/{storeId}/finance/product-profit` | productProfit | backend/src/main/java/com/smartstock/finance/FinanceController.java |
| GET | `/api/stores/{storeId}/finance/profit-loss` | profitLoss | backend/src/main/java/com/smartstock/finance/FinanceController.java |
| GET | `/api/stores/{storeId}/products/{productId}/forecast` | forecast | backend/src/main/java/com/smartstock/forecasting/ForecastController.java |
| GET | `/api/stores/{storeId}/stock` | listStock | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| POST | `/api/stores/{storeId}/stock/adjust` | adjust | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| POST | `/api/stores/{storeId}/stock/decrease` | decrease | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| POST | `/api/stores/{storeId}/stock/increase` | increase | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| GET | `/api/stores/{storeId}/stock/movements` | listMovements | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| POST | `/api/stores/{storeId}/stock/opening` | openingStock | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| POST | `/api/stores/{storeId}/stock/write-off` | writeOff | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| GET | `/api/stores/{storeId}/stock/{productId}` | getStock | backend/src/main/java/com/smartstock/inventory/InventoryController.java |
| GET | `/api/stores/{storeId}/market-prices` | search | backend/src/main/java/com/smartstock/market/MarketPriceController.java |
| POST | `/api/stores/{storeId}/market-prices/import` | importCsv | backend/src/main/java/com/smartstock/market/MarketPriceController.java |
| POST | `/api/stores/{storeId}/market-prices/manual` | addManual | backend/src/main/java/com/smartstock/market/MarketPriceController.java |
| GET | `/api/stores/{storeId}/products` | search | backend/src/main/java/com/smartstock/product/ProductController.java |
| POST | `/api/stores/{storeId}/products` | create | backend/src/main/java/com/smartstock/product/ProductController.java |
| GET | `/api/stores/{storeId}/products/{productId}` | get | backend/src/main/java/com/smartstock/product/ProductController.java |
| PUT | `/api/stores/{storeId}/products/{productId}` | update | backend/src/main/java/com/smartstock/product/ProductController.java |
| POST | `/api/stores/{storeId}/products/{productId}/activate` | activate | backend/src/main/java/com/smartstock/product/ProductController.java |
| POST | `/api/stores/{storeId}/products/{productId}/deactivate` | deactivate | backend/src/main/java/com/smartstock/product/ProductController.java |
| GET | `/api/stores/{storeId}/procurement/recommendations` | list | backend/src/main/java/com/smartstock/purchasing/ProcurementController.java |
| GET | `/api/stores/{storeId}/procurement/recommendations/{productId}` | detail | backend/src/main/java/com/smartstock/purchasing/ProcurementController.java |
| GET | `/api/stores/{storeId}/purchase-orders` | search | backend/src/main/java/com/smartstock/purchasing/PurchaseController.java |
| POST | `/api/stores/{storeId}/purchase-orders` | create | backend/src/main/java/com/smartstock/purchasing/PurchaseController.java |
| GET | `/api/stores/{storeId}/purchase-orders/{orderId}` | get | backend/src/main/java/com/smartstock/purchasing/PurchaseController.java |
| POST | `/api/stores/{storeId}/purchase-orders/{orderId}/receipts` | receive | backend/src/main/java/com/smartstock/purchasing/PurchaseController.java |
| GET | `/api/stores/{storeId}/suppliers` | list | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| POST | `/api/stores/{storeId}/suppliers` | create | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| GET | `/api/stores/{storeId}/suppliers/{supplierId}` | get | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| PUT | `/api/stores/{storeId}/suppliers/{supplierId}` | update | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| POST | `/api/stores/{storeId}/suppliers/{supplierId}/deactivate` | deactivate | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| GET | `/api/stores/{storeId}/suppliers/{supplierId}/prices` | currentPrices | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| POST | `/api/stores/{storeId}/suppliers/{supplierId}/prices` | recordPrice | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| GET | `/api/stores/{storeId}/suppliers/{supplierId}/products/{productId}/prices` | priceHistory | backend/src/main/java/com/smartstock/purchasing/SupplierController.java |
| GET | `/api/stores/{storeId}/settings` | get | backend/src/main/java/com/smartstock/store/StoreSettingsController.java |
| PUT | `/api/stores/{storeId}/settings` | update | backend/src/main/java/com/smartstock/store/StoreSettingsController.java |

## FastAPI endpoints

| Method | Path | Handler | File |
|---|---|---|---|
| POST | `/analytics/seasonality` | seasonality | ai-service/app/analytics/router.py |
| GET | `/health` | health | ai-service/app/api/health.py |
| POST | `/forecasting/predict` | predict | ai-service/app/forecasting/router.py |
| POST | `/v1/procurement/stockout` | estimate_stockout | ai-service/app/main.py |
| POST | `/v1/validate/sales-history` | validate_sales_history | ai-service/app/main.py |
| POST | `/pricing/trends` | price_trends | ai-service/app/pricing/router.py |
| POST | `/procurement/alerts` | alerts | ai-service/app/procurement/router.py |
| POST | `/procurement/explanations` | explanations | ai-service/app/procurement/router.py |
| POST | `/procurement/recommendations` | recommendations | ai-service/app/procurement/router.py |

## FastAPI router mounting (prefixes added here are not resolved in the table above)

- `app.include_router(health_router)` (ai-service/app/main.py)
- `app.include_router(api_router)` (ai-service/app/main.py)
- `api_router.include_router(forecasting_router)` (ai-service/app/api/router.py)
- `api_router.include_router(pricing_router)` (ai-service/app/api/router.py)
- `api_router.include_router(procurement_router)` (ai-service/app/api/router.py)
- `api_router.include_router(analytics_router)` (ai-service/app/api/router.py)
