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

Procurement recommendations currently use a transparent trailing-30-day sales
baseline and recorded stock levels. They are rule-based, not machine-learning
forecasts. No external market-price feed is configured, so market prices and
price trends are unavailable.

## Running locally

1. Install MySQL 8.0.16 or later and apply `database/001_init_schema.sql`
   through `database/005_operating_expenses.sql` in numeric order.
2. Install Java 25 and Maven, then set `DB_USERNAME` and `DB_PASSWORD`.
   `DB_URL` is optional; the default is
   `jdbc:mysql://localhost:3306/smartstock` with UTC session time.
3. Start the API from `backend/` with `mvn spring-boot:run`.
4. In another terminal, run `npm ci` and `npm run dev` from `frontend/`.
   The Vite development server proxies API requests to `http://localhost:8080`.

The Java sources compile against the dependencies in the existing backend
package, and the frontend production build succeeds. A live MySQL integration
run has not been performed in this environment, so configure the database and
verify login, billing, and receiving flows before using real store data.

The frontend now includes stock alerts backed by dashboard data, supplier
creation/deactivation backed by the supplier API, and an owner-only finance
summary with a selectable date range. The AI predictions screen links to the
rule-based procurement recommendations and explicitly does not claim to use
machine learning. Market intelligence is informational because no external
price provider is configured; settings currently shows store context only.
Supplier price-history UI, store/staff configuration, and editable tax settings
are not implemented.
