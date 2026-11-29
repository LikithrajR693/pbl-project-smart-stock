# SmartStock frontend

## Run

```sh
npm install
npm run dev
```

`npm run build` runs the strict TypeScript check and creates a Vite production
build. Copy `.env.example` to `.env.local` and set a development store ID if a
backend is available. The authenticated session should ultimately supply the
store and role; environment values are only a local development bridge.

## Product and inventory APIs

The Products and Inventory pages share `src/api/stockApi.ts` for API calls,
normalization, CSRF headers, and error messages. This workspace has inventory
DTOs and service rules, but no `InventoryController` or `ProductController`.
Consequently, endpoint paths are assumptions and must be reconciled with the
controllers before connecting to a deployed backend.

Inventory requests follow the Java DTO field names: `productId`, `quantity`,
`unitCost`, `countedQuantity`, `type`, and `reason`. Stock updates are
server-validated and require written reasons where the backend DTO specifies.
Opening stock and batch detail are available only for new opening activity.

## Billing and purchases

The Billing page supports product search, a cart, payment method and customer
details, bill-level amount or percentage discounts, and idempotent invoice
submission. The Purchases page supports supplier and product search, purchase
order creation, order history, and partial goods receipts. Money calculations
are previews only; the server remains the source of truth for prices, totals,
and tax.

The matching API calls live in `src/api/tradeApi.ts`. Their invoice, supplier,
purchase-order, and receipt routes are assumed because the corresponding
backend controllers do not exist yet. Confirm these paths against the
controllers before connecting to a deployed backend. Purchase-order draft
creation, editing/cancellation, and invoice cancellation are not supported.

## Dashboard

The Dashboard page shows active product count, role-visible sales/profit and
inventory figures, stock alerts, and product rankings for a selectable
7/30/90-day window. Its API normalizer follows the dashboard response records
in `backend/src/main/java/com/smartstock/dashboard/DashboardDtos.java` and
`backend/src/main/java/com/smartstock/finance/ProfitCalculator.java`.
`DashboardController` and `DashboardService` have not been implemented yet,
so the endpoint is not available until that backend work is complete.

## Procurement forecasts

The Procurement page displays priority-ranked recommendations, stockout
estimates, market prices, and observed/forecast series. Its store-scoped
recommendation and product-detail API routes are assumptions; no matching
backend controller exists yet. The AI service currently exposes a separate
`POST /v1/procurement/stockout` calculation endpoint, which the UI does not
call directly. A backend integration layer must provide the documented
store-scoped responses before these pages can load live recommendations.
