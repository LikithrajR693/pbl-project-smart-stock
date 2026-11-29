# SmartStock 2.0

Inventory and procurement decision support for small grocery and retail shops.

## Structure

| Folder | Purpose | Technology |
|---|---|---|
| `frontend/` | Web UI | React + TypeScript + Vite |
| `backend/` | REST API, business logic, MySQL access | Java 25 + Spring Boot |
| `ai-service/` | Forecasting and procurement intelligence | Python + FastAPI |
| `database/` | SQL schema and migration scripts | MySQL 8 |
| `documentation/` | Architecture, API docs, research notes | Markdown |

## Backend status

The Spring API now includes session authentication and store-role authorization,
product and stock operations, supplier management, dashboard data, invoice
creation, purchase orders and goods receipts, finance reports and expenses, and
store-scoped procurement recommendations. Invoice, receipt and purchase-order
writes are transactional and use idempotency keys; invoice and receipt stock
changes are recorded in the stock ledger.

Procurement recommendations use a transparent trailing-30-day sales baseline
and recorded stock levels. The separate demand-predictions screen calls the
Python forecasting service through the authenticated Java API. Its eligible
methods are compared using chronological backtests; a random-forest model is
only eligible when enough history exists. Forecasts are limited to recorded
sales and explicitly report data gaps, validation error and confidence. They
are estimates, not guarantees. Market intelligence compares current quotes
recorded by the store; it is not external competitor-price data.

## Running locally

1. Install MySQL 8.0.16 or later and apply `database/001_init_schema.sql`
   through `database/007_notifications.sql` in numeric order (006 adds market prices,
   007 adds notifications).
2. Install Python 3.11+, create a virtual environment in `ai-service/`, and
   install `requirements.txt`. Copy `.env.example` to `.env` and set a long,
   random `API_KEY`. Start the service with
   `uvicorn app.main:app --host 127.0.0.1 --port 8000`.
3. Install Java 25 and Maven. Set `DB_USERNAME`, `DB_PASSWORD`,
   `AI_SERVICE_URL=http://localhost:8000`, and `AI_SERVICE_API_KEY` to the same
   secret configured for the AI service. `DB_URL` is optional; the default is
   `jdbc:mysql://localhost:3306/smartstock` with UTC session time. Start the API
   from `backend/` with `mvn spring-boot:run`.
4. In another terminal, run `npm ci` and `npm run dev` from `frontend/`.
   The Vite development server proxies API requests to `http://localhost:8080`.

### AI service endpoints

All are authenticated with the shared API key and stateless (the Java API sends the
data; nothing is stored in the AI service):

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/forecasting/predict` | Backtested demand forecast |
| `POST /api/v1/procurement/recommendations` | CAPI purchase recommendations (advisory; never places orders) |
| `POST /api/v1/procurement/explanations` | Plain-language explanation of each recommendation |
| `POST /api/v1/procurement/alerts` | Stock, price and seasonal alerts, with de-duplication against active alerts |
| `POST /api/v1/pricing/trends` | Market-price trend analysis for one commodity |
| `POST /api/v1/analytics/seasonality` | Festival/season demand uplift learned from the store's own sales |
| `POST /v1/procurement/stockout` | Stockout-date estimates |

The Java API exposes market prices at `/api/stores/{storeId}/market-prices`
(CSV import and manual entry for owners/managers, search for every role, and a
`/trends` endpoint for owners/managers backed by the AI trend analysis). The Java
API does not yet call the recommendation, alert or seasonality endpoints,
and there is no notifications controller or UI yet; see `HANDOFF.md`.

The frontend includes stock alerts, supplier management and price history,
supplier-quote comparisons, an owner-only finance summary, store profile and
tax settings, and demand predictions. Settings are owner-only; staff
invitation and role-management workflows are not implemented. Market quotes
are store-recorded supplier data only; no external market-price provider is
configured.

The AI service test suite and frontend production build/lint can be run
independently. A live MySQL integration run has not been performed in this
environment: MySQL and Docker are unavailable, so configure the database and
verify login, billing, receiving, settings and forecast workflows before using
real store data.
