# SmartStock 2.0 Handoff

> **Current status update (2026-11-29):** The old prompt-by-prompt notes below
> are historical and include gaps that have since been filled. For the current
> backend status, routes, local setup and verification limits, see `README.md`.
> Backend Java source compilation and the frontend production build now pass;
> live MySQL integration has not yet been verified.

## Integration pass (2026-11-29)
Work that existed only in prompt snapshot folders (`c17`-`c21`) or loose at the repo root was merged into the live tree:
- `ai-service`: CAPI engine (`procurement/capi.py`, `schemas/procurement.py`), explanations and alerts
  (`procurement/`), price trends (`pricing/`, `schemas/price_trends.py`), seasonality (`analytics/`,
  `schemas/seasonal.py`). New routers are registered in `app/api/router.py`, all behind the API key.
  `tests/test_capi.py` (28) and `tests/test_merged_modules.py` (new) pass: 53 passing in the environment that lacks FastAPI.
- `database/`: `006_market_prices.sql` and `007_notifications.sql` moved in from the repo root (007 is the renumbered,
  hardened version of the c21 `006_notifications.sql`; do not apply both).
- `backend/.../market/`: market-price package moved in. `MarketPriceController` was rewritten to the live
  `StoreAccessService.require(...)` pattern (the snapshot used a `hasAnyRole`/`currentUserId` contract that does not exist)
  and multipart limits were added to `application.properties`. `CsvPriceParser` was compiled and smoke-tested with plain
  javac; the Spring classes were NOT compiled (no Maven dependencies offline).
- `market-data-sources.md` moved to `documentation/`.

### Deep audit (2026-11-29, second pass)
Checked: every frontend API path and DTO field against the Spring controllers/records; every table and column used
in Java SQL against migrations 001-007 (script-checked, no mismatches); the Java-to-AI payload shapes against the
FastAPI schemas; security configuration; tracked files.
- Verified matching: billing, purchasing, suppliers, procurement, dashboard, finance, settings, auth paths; the
  `Idempotency-Key` header; forecast and price-trend payloads (Java output validates against the Pydantic schemas).
- FIXED: anonymous requests got 403 from Spring Security, but the frontend treats 401 as "not signed in"
  (`initializeSession` swallows only 401, so a first-time visitor saw "Could not reach the backend"). The filter
  chain now returns 401 for unauthenticated requests; signed-in users lacking a role still get 403.
- FIXED: the trend endpoint now tells the user which markets/units exist when a commodity has several, instead of a
  vague failure (the AI service refuses to mix markets or units).
- FIXED: 45 build artifacts (`__pycache__`, `*.pyc`, `tsbuildinfo`) were tracked; removed from git and ignored.
- ADDED: `CsvPriceParserTest` (7 tests). All 10 Java tests (3 classes) pass when run with minimal JUnit/Jakarta
  stand-ins and plain javac; real `mvn test` is still unverified.
- Known, not changed: `InvoiceItem.costOfGoodsSold` is not in the frontend `Invoice` type (cashiers must not see
  it, so this is correct); the `c*` snapshot folders and zips are still in the repo as history and can be deleted
  once you no longer need them.

### Still to do
- Java-to-AI wiring: DONE for price trends only: `GET /api/stores/{id}/market-prices/trends?commodity=&market=&unit=&horizonDays=`
  (`MarketTrendController`, OWNER/MANAGER; sends the store's own + public rows to `/api/v1/pricing/trends`; written to
  mirror `ForecastController`, syntax-checked only, not compiled). STILL TO DO: `/procurement/recommendations`,
  `/alerts` and `/analytics/seasonality`; `ProcurementService` still uses the trailing-30-day baseline.
- Notifications: table exists (007) but there is no repository/controller/service and no UI.
- Market-prices and seasonal-event configuration UI.
- Staff invitation and role management.
- Live verification: MySQL migrations 001-007, `mvn verify`, `npm ci && npm run build && npm run lint`, the AI
  endpoint tests that need FastAPI (`test_forecasting_endpoint.py`, `test_prompt27_*`, `test_health.py`), and one
  end-to-end flow.
- data.gov.in live import is off until a real API key is registered (see `documentation/market-data-sources.md` section 4).

## Completed
- Prompt 3 (batch 1): root structure, .gitignore, README, backend skeleton (Spring Boot 4.1.2, Maven; Java target later updated to 25).
- Prompt 5: database/001_init_schema.sql (users, stores, store_users, product_categories, suppliers, products).
  Applied and tested on MySQL 8.0.46: constraints verified (see test list in chat).
- Prompt 6: database/002_inventory_transactions.sql (purchase_orders, purchase_order_items, purchase_receipts,
  stock_batches, sales_invoices, sales_invoice_items, sales_returns, stock_movements).
  Applied after 001 on MySQL 8.0.46; 001 + 002 apply from scratch; 31 constraint/workflow tests run.

- Prompt 7 (batch 1 of 4): backend/pom.xml (security, validation, jdbc, mysql driver), application.properties
  (datasource from env vars, session cookie settings), auth/StoreRole.java.

- Prompt 8 (batch 1 of 2): product/ProductDtos, ProductRepository, ProductService (add, edit, view, search, deactivate,
  activate). SQL statements tested against MySQL 8.0.46. Java NOT compiled.
  Also changed application.properties DB_URL default to add forceConnectionTimeZoneToSession=true (timestamps in UTC).

## Prompt 8 plan
- Batch 2: product/ProductController (+ HANDOFF/test commands). Endpoints under /api/stores/{storeId}/products:
  POST (create), GET (search: q, categoryId, supplierId, status=active|inactive|all, sort, dir, page, size),
  GET /{id}, PUT /{id}, POST /{id}/deactivate, POST /{id}/activate.
- Roles: OWNER/MANAGER create, edit, deactivate; OWNER/MANAGER/CASHIER view and search.
  CASHIER responses have purchasePrice = null (cost prices hidden).
- CONTRACT the controller needs from Prompt 7 batch 4 (StoreAccessService, bean name "storeAccess"):
    boolean hasAnyRole(long storeId, String... roles)
    Optional<StoreRole> currentRole(long storeId)
  Prompt 8 endpoints will NOT work until Prompt 7 batches 2-4 exist (without SecurityConfig, Spring Security locks everything).

- Prompt 8 (batch 1 of 2): product/ProductDtos, ProductRepository, ProductService (CRUD, search, deactivate, cost masking).
  Also changed the default JDBC URL to add forceConnectionTimeZoneToSession=true (timestamps in UTC).
  STILL TO DO for Prompt 8: ProductController. The product SQL has not been run against MySQL yet.
- Prompt 9 (batch 1 of 2): inventory/InventoryDtos, InventoryRepository, InventoryService.
  SQL for FEFO batch order, guarded batch reduce, stock list, movement history and ledger/batch reconciliation
  was run on MySQL 8.0.46 and behaved as expected. STILL TO DO for Prompt 9: InventoryController.

- Prompt 10 (batch 1 of 2): database/003_billing_config.sql (stores.tax_rate_percent, stores.invoice_sequence),
  billing/BillingDtos.java, billing/InvoiceCalculator.java (pure Java, no Spring).
  InvoiceCalculator was compiled with JDK 21 and fuzz-tested (200,000 random invoices) against the DB CHECK rules.
  The invoice SQL flow (counter, invoice, items, SALE movements, idempotency key) was run on MySQL 8.0.46.
  STILL TO DO for Prompt 10: BillingRepository, BillingService, BillingController (batch 2).

## Billing design (Prompt 10)
- Server decides prices (product.selling_price), tax (stores.tax_rate_percent, added on top of discounted subtotal), totals.
- Bill-level discount is allocated to lines, so SUM(line_total) = subtotal - discount (needed for profit in Prompt 12).
- Duplicate protection: required Idempotency-Key header -> sales_invoices.idempotency_key (unique per store).
  A repeat returns the original invoice (duplicate=true) and deducts nothing. Same key + different body is NOT detected.
- Invoice creation runs in ONE transaction: lock products (ascending id) -> plan batch consumption (earliest expiry first)
  -> take next invoice number from stores.invoice_sequence -> insert invoice + items -> reduce batches -> SALE movements.
- Roles: OWNER, MANAGER, CASHIER may bill; cashiers do not see cost_of_goods_sold.
- Not built: invoice cancellation (SALE_CANCELLATION), per-product tax rates, credit/receivable tracking, price overrides.

## Contracts the unfinished auth module (Prompt 7 batch 4) must provide
- StoreAccessService bean named "storeAccess": hasAnyRole(long storeId, String... roles), currentRole(storeId),
  currentUserId(). Controllers use @PreAuthorize("@storeAccess.hasAnyRole(#storeId, 'OWNER','MANAGER')").
- Planned role rules: products - view: all roles (cashier without purchase price); add/edit/deactivate: OWNER, MANAGER.
  Inventory - view stock: all roles (cashier without cost); stock changes: OWNER only, except damage/expired
  write-offs: OWNER or MANAGER; movement history: OWNER, MANAGER.
- Any code that changes stock must lock the product row first (InventoryRepository.lockProduct) inside its transaction;
  billing (Prompt 10) must follow this and may reuse the same batch order (earliest expiry first, then oldest).

## Prompt 7 plan (authentication module, 4 batches of max 3 files)
- Design: server-side session (HttpOnly, SameSite=Lax cookie) + CSRF cookie/header; BCrypt (cost 12);
  JdbcClient (plain SQL, no JPA); roles per store from store_users; DB checked on every store-scoped request.
- Register = creates user + store + OWNER membership in one transaction. Staff (MANAGER/CASHIER) are created by an OWNER.
- Batch 2: AppUserPrincipal, AuthRepository, SecurityConfig
- Batch 3: AuthDtos, AuthService, AuthController
- Batch 4: StoreAccessService, ApiExceptionHandler, StoreMemberController
- Then: build + run locally and test with curl (not possible in the assistant's sandbox: Maven Central is blocked).

## Not yet done
- Complete the remaining backend authentication, product, inventory, billing,
  supplier, and purchase controller/service work described above.
- Reconcile the frontend API path assumptions with the backend controllers when
  they are implemented.

## Not verified
- Backend (Spring Boot) has NOT been compiled or run. The assistant's sandbox cannot download Maven dependencies
  (repo.maven.apache.org is blocked by the network settings).
  Run `cd backend && mvn spring-boot:run` and check http://localhost:8080/actuator/health.
- The frontend production build and lint have not been run in this environment.

## Schema decisions (Prompt 5)
- Roles (OWNER/MANAGER/CASHIER) live in store_users, per store, not on users.
- Every business table has store_id. products -> category/supplier use COMPOSITE foreign keys
  (id, store_id) so a product cannot reference another store's category or supplier.
- No ON DELETE CASCADE anywhere; rows are deactivated with is_active = 0.
- products.purchase_price / selling_price are CURRENT prices only; historical cost goes in stock_batches (Prompt 6).
- Money DECIMAL(12,2), quantities DECIMAL(14,3), IDs BIGINT UNSIGNED.

## Schema decisions (Prompt 6)
- Current stock = SUM(stock_batches.remaining_quantity); each batch keeps its own unit_cost (profit uses real cost).
- stock_movements is an append-only ledger (triggers block UPDATE/DELETE). One row per batch touched, signed quantity.
- Partial deliveries: purchase_receipts is the delivery header; received goods are stock_batches rows linked to the
  receipt and PO line. Received qty per PO line = SUM(batches.initial_quantity), derived, not stored.
- sales_invoices.idempotency_key (unique per store) is the duplicate-submit guard for Prompt 10.
- sales_invoice_items snapshot name, SKU, price and cost_of_goods_sold.
- NOT enforced by the database (backend must do it, in one transaction): batch.remaining_quantity must be updated
  together with each stock_movements row; invoice header totals must equal the sum of lines; total returned quantity
  must not exceed quantity sold; PO status transitions; cancelled invoices restore stock via SALE_CANCELLATION rows.

## Apply the schema locally
  mysql -u <user> -p < database/001_init_schema.sql
  mysql -u <user> -p < database/002_inventory_transactions.sql

## Environment notes
- Run database/001, 002, 003 in order.
- Required locally: JDK 25, Maven 3.9+, Node 20+, Python 3.11+, MySQL 8.0.16+ (CHECK constraints need it).

## Prompt 11 - supplier and purchase management (batch 1 of 3)
- Done: database/004_suppliers_purchasing.sql, purchasing/PurchasingDtos.java, purchasing/SupplierRepository.java.
  Migration 004 applied after 001-003 on MySQL 8.0.46; supplier-price queries, PO flow, partial receipts
  (received qty derived from stock_batches), idempotency keys and store isolation were tested in SQL. Java NOT compiled.
- 004 adds: stores.purchase_order_sequence / receipt_sequence, idempotency_key on purchase_orders and purchase_receipts,
  and the append-only supplier_prices table (triggers block UPDATE/DELETE; current price = newest row with
  effective_date <= today).
- Batch 2: SupplierService, SupplierController, PurchaseRepository.  Batch 3: PurchaseService, PurchaseController.
- Planned rules: create PO never changes stock; stock increases only in a goods receipt (one new PURCHASE batch +
  PURCHASE_RECEIPT movement per delivered line); over-receipt (more than ordered) is rejected; PO status becomes
  PARTIALLY_RECEIVED or RECEIVED from the received totals; receiving locks the PO row, then product rows in ascending id.
- Planned roles: OWNER manages suppliers/prices/POs; OWNER and MANAGER receive goods and view; CASHIER no access.
- Not planned for this prompt: editing a draft PO (cancel and recreate), receipts without a PO, supplier payments,
  automatic update of products.purchase_price from receipts.
- Run database/004 after 003.

## Prompt 12 - profit and loss (batch 1 of 2)
- Done: database/005_operating_expenses.sql, finance/ProfitCalculator.java (pure Java), finance/FinanceDtos.java.
  005 applied after 001-004 on MySQL 8.0.46. ProfitCalculator compiled with JDK 21 and tested against the
  numbers MySQL returned for a realistic dataset, plus 100,000 random cases for the accounting identities.
  Other Java NOT compiled.
- Batch 2 (still to do): FinanceRepository (the SQL below), FinanceService, FinanceController.
- Definitions: net revenue = sales (after discounts, ex-tax, confirmed invoices, by invoice date) - returns (by return date,
  ex-tax, proportional to the invoice line). COGS = sum of sales_invoice_items.cost_of_goods_sold (cost frozen at sale time)
  minus the cost of returned goods that were restocked. Gross profit = net revenue - COGS.
  Net profit = gross profit - stock write-offs (DAMAGE and EXPIRED movements at their batch cost; stock-count
  ADJUSTMENT_OUT is NOT included) - active operating expenses. Tax collected is a memo item, never revenue.
- Per product: sales and returns and write-offs are merged; result PROFIT/LOSS/BREAK_EVEN is after write-offs.
- Report dates are the shop's local dates: batch 2 must convert [from, to] using stores.timezone to UTC bounds
  (invoice_date >= fromUtc AND < toUtcExclusive); do not use CONVERT_TZ (needs MySQL time zone tables).
- Operating expenses: append-only; void with reason (triggers block edits and deletes). Voided entries are ignored.
- Planned roles: OWNER only for reports and expenses (profit data is sensitive).
- Queries to reuse (tested): sales per product from sales_invoice_items JOIN sales_invoices (status CONFIRMED);
  returns per product from sales_returns JOIN sales_invoice_items (ROUND(line_total*qty_returned/quantity,2); cost reversed
  only when restock=1); write-offs from stock_movements; memo from sales_invoices; expenses grouped by category.
- Not covered: cancelled-invoice handling beyond excluding them, per-product tax, daily/weekly/monthly trend series
  (Prompt 13 dashboard will need today's figures; reuse the same service).
- Run database/005 after 004.

## Prompt 13 - dashboard APIs (batch 1 of 2)
- Done: dashboard/DashboardDtos.java, dashboard/StockAlertClassifier.java (pure Java), dashboard/DashboardRepository.java.
  Snapshot/inventory-value/product-count SQL run on MySQL 8.0.46 with a 9-product dataset (old and cancelled
  invoices and another store's data correctly excluded; inventory value 21,598.00 matched hand calculation).
  Classifier compiled with JDK 21, tested on the real MySQL rows and 100,000 random cases. Spring code NOT compiled.
- Batch 2 (still to do): DashboardService, DashboardController.
- Design: ONE endpoint GET /api/stores/{storeId}/dashboard?days=30&top=5 (days 1-90, top 1-20).
  The service reuses FinanceService (profitLoss for TODAY, productProfit for the window) so dashboard and profit report
  always agree. "Today" = the store's local date (stores.timezone). Service must be @Transactional(readOnly=true)
  so all sections come from one snapshot.
- Sections: totalProducts (active), inventoryValue (batches at cost), todaySales (net revenue ex-tax, invoice count,
  discounts, tax), todayProfit (gross profit and margin), stockAlerts (critical/low), bestSelling (units, window),
  highestProfit (PROFIT products, after write-offs), lossMaking (LOSS products, worst first).
- Alert rules (facts only, no forecasting): out of stock = CRITICAL if it sold in the window or has a minimum;
  CRITICAL if qty < avg daily sales x lead time (product lead time, else supplier's, else 1 day);
  LOW if minimum > 0 and qty <= minimum. Replaced/refined later by the AI priority in Prompt 16.
- Role masking (done in the service via a flag): OWNER everything; MANAGER no inventoryValue/todayProfit/highestProfit/
  lossMaking (null); CASHIER only totalProducts and stockAlerts.
- Controller will use the planned StoreAccessService contract (hasAnyRole, currentRole).

## Repository publication (2026-11-27)
- At initial publication, this repository contained the migrations and partial backend only. Later prompt snapshots,
  the frontend scaffold, and prompt 24 implementation were added afterward.
- The backend remains uncompiled and unverified as a complete Spring application, as noted above.

## Prompt 24 - billing and purchases UI
- Added the React/Vite frontend scaffold and Billing and Purchases pages. The pages support invoice creation,
  purchase-order creation, order history, and partial goods receipts.
- Shared API requests accept extra headers so the invoice and purchase workflows can send `Idempotency-Key`.
- The endpoint paths are assumptions: `BillingController`, `SupplierController`, and `PurchaseController` are not
  implemented yet. See `c24/APPLY.md` and `frontend/README.md` for behavior and contract limitations.
- Frontend build and lint have not been run in this environment because Node.js/npm are unavailable.

## Prompt 25 - dashboard UI
- Added the Dashboard page with a 7/30/90-day selector, key figures, stock alerts, product tables, and charts.
- Dashboard API normalization matches the available `DashboardDtos` and `ProfitCalculator.ProductProfit` records,
  including role-masked sections, alert lists, discounts, currency, and profit after write-offs.
- API requests use the shared frontend client. The endpoint remains unavailable until `DashboardService` and
  `DashboardController` are implemented (see Prompt 13).
- Frontend build and lint have not been run in this environment because Node.js/npm are unavailable.

## Prompt 26 - procurement and forecast UI
- Added a priority-filterable procurement list and product detail view with stockout facts, price trends, explanation,
  and observed/forecast series charts.
- API requests use the shared frontend client and the configured store/currency context. Response normalization
  supports the AI service's snake_case stockout fields as well as the documented UI response aliases.
- The UI's store-scoped recommendations/detail endpoints remain assumptions; the current AI service only exposes
  `POST /v1/procurement/stockout`. A backend integration controller is still needed to supply UI recommendations
  and detail series.
- Frontend build and lint have not been run in this environment because Node.js/npm are unavailable.

## Prompt 27 - regression and integration checks
- Fixed forecasting series conversion to accept the AI schema's `SalesPoint.day` while preserving legacy objects
  that expose `.date`; malformed points now raise a clear `ModelError`.
- Applied the existing configured API-key dependency consistently to the direct sales-history and stockout
  endpoints. Health checks remain public and an empty key retains the documented development-only behavior.
- Added pytest regressions for the date-field contract and both authenticated endpoint behaviors.
- Preserved the original prompt artifacts in `c27/`; see `c27/VALIDATION.md` for current test evidence and limits.
- The Java harness uses in-memory test doubles and does not verify SQL, Spring controllers, persistence, or a full
  HTTP end-to-end deployment.

## Prompt 28 - procurement policy research
- Integrated the simulator, synthetic/CSV dataset loaders, and experiment CLI as `ai-service/app/research/`.
- Synthetic data is explicitly labeled as assumptions; CSV input is marked REAL but retains assumptions for
  operating costs, supplier lead times, and other fields absent from the source.
- Policy C is not implemented in the simulator and is reported as NOT RUN unless the existing CAPI is supplied
  through the documented callable contract.
- Run instructions and output limitations are documented in `ai-service/README.md`; no real sales data is included.

## Prompt 29 - repository documentation generator
- Added `scripts/generate_docs.py` to generate API, environment-variable, SQL ER, architecture, feature inventory,
  test report, and `README.generated.md` from the current project files. Existing `README.md` is never overwritten.
- The scanner prunes ignored build/dependency folders and numbered prompt snapshot folders to prevent historical
  copies from being counted as current application sources.
- Generated docs are under `docs/`. Route/schema extraction and detected code presence are inventories only; they
  are not runtime verification. Run with `python scripts/generate_docs.py --run-tests` to record available test
  command results in `docs/TESTING_REPORT.md`.
