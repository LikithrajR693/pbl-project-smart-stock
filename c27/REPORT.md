# Prompt 27 — Integration test report (SmartStock, branch `main`)

> Historical snapshot from the original c27 artifact. Its environment and test statements have been superseded by
> [`VALIDATION.md`](./VALIDATION.md); refer there for results rerun against the integrated repository.

## Bottom line
**The full flow Registration → … → Procurement could NOT be run, and I did not simulate a pass.**
Two independent reasons:

1. **The application does not exist end to end yet.** On `main` there is no registration/login (`backend/.../auth/` holds only `StoreRole.java`), and no controller for products, inventory, billing, suppliers, purchases, finance or dashboard. `HANDOFF.md` lists these as "still to do". There is nothing to send an HTTP request to.
2. **My sandbox in this chat has no network** (no Maven, MySQL, npm or pip), and no `javac`. The Spring backend, MySQL and the React build could not be started here.

What I did instead: ran the **real pure-logic code from `main`** that I *could* execute (Java calculators via the JDK compiler API, Python forecasting/stock-out modules), chained them over a simulated shop, and reviewed the SQL and AI-service wiring statically. Source files were copied from `main` by hand; every copy matches the repo's byte count exactly (InvoiceCalculator 6,635 · StockAlertClassifier 5,906 · DashboardDtos 3,811 · ProfitCalculator 8,766 · methods.py 5,153 · evaluation.py 2,446 · stockout.py 9,464).

## Status of each step you listed
| Step | In repo? | What was actually executed |
|---|---|---|
| Registration | **Not implemented** | Nothing |
| Product creation | DTO/repo/service only, **no controller** | Nothing (SQL schema read) |
| Opening stock | Inventory service/repo only, **no controller** | Simulated opening batches only |
| Customer billing | `InvoiceCalculator` only; **no service/controller** | Real calculator: 5 invoices + 3 rejections (J1, J5) |
| Automatic stock deduction | SQL in service, **never run** | **Test double** of the HANDOFF rules (J2–J4). Does not test the real SQL |
| Sales analytics | Dashboard DTOs/SQL only; **no service/controller** | Calculator outputs only |
| Profit calculations | `ProfitCalculator` | Real code: J6–J10, identities hold |
| Stock alerts | `StockAlertClassifier` | Real code: J11, plus 20,000-case cross-check with the Python service |
| Demand prediction | Methods exist; **HTTP endpoint returns 501** | Real code: F1–F12 (ARIMA skipped: `statsmodels` not installed) |
| Procurement recommendation | Logic + `POST /v1/procurement/stockout` | Real logic: S1–S14, C1. HTTP endpoint **not run** (FastAPI not installed) |
| DB consistency | Migrations 001–005 | **Not run** (no MySQL). Static review only |
| Store-level access control | Not implemented (no auth, no `StoreAccessService`) | **Not testable.** DB-level isolation reviewed statically |

## Executed results (final run)
- **Java** `ShopIntegrationTest`: **11 passed, 0 failed.** Compiled clean with `-Xlint:all`.
- **Python** `test_ai_logic.py`: **28 tests: 27 passed, 0 failed, 1 skipped** (F13 ARIMA). Includes a 30,000-product fuzz of 5 invariants.
- **Python** `test_contract.py`: **FAILED on the code as it is on `main`, passes with the patch** (finding 2).
- **Cross-language** (Java alerts vs Python priority, 20,000 random products): CRITICAL agrees in all 10,781 cases; **0 disagreements**.
  Not run: frontend build/lint/tests, ARIMA, the FastAPI app, MySQL, any HTTP call.

Numbers seen in the shop simulation (for reference): net revenue 12,037.66 (tax 601.88 excluded); COGS 9,347.50; gross profit 2,690.16 (22.35%); inventory 13,280.00 → 3,932.50 = opening − COGS to the cent; Soap (priced below cost) −207.28 (−20.27%); backtest WAPE on a weekly synthetic series: moving avg 38.3%, seasonal naive 12.4%, random forest 8.3%.

## Integration problems found
1. **Blocking — backend incomplete.** No auth and no controllers for the main modules, so the flow can't run. The frontend paths in Prompts 24–26 are assumptions until controllers exist. *Fix: build auth (Prompt 7 b2–4), then Product/Inventory/Billing/Supplier/Purchase/Finance/Dashboard controllers.*
2. **Bug, confirmed by execution — `day` vs `date`.** The AI service's `SalesPoint` field is `day`, but `to_daily_series` reads `p.date`. Feeding schema objects to forecasting raises `AttributeError: 'SalesPoint' object has no attribute 'date'`. *Fixed:* `patches/fix_forecasting_day_field.patch` (accepts both); existing suite still 27/27.
3. **Security gap, from reading `ai-service/app/main.py` (not run).** `/v1/procurement/stockout` and `/v1/validate/sales-history` are registered on `app` without `require_api_key`; only the forecasting router has it. They are unauthenticated while the forecast route is protected. Prefixes also differ (`/v1` vs `/api/v1`). *Proposed fix (unverified):* add `dependencies=[Depends(require_api_key)]` to both decorators (import `Depends` and `require_api_key`), or move them into `api_router`.
4. **Gap — demand prediction never reaches procurement.** `POST /api/v1/forecasting/predict` returns 501, and the stock-out endpoint expects the caller to supply `forecast_daily_demand`. Nothing computes it yet.
5. **Repo layout.** `006_market_prices.sql`, `007_notifications.sql`, `CsvPriceParser.java` and `MarketPriceRecord.java` sit in the repo root, outside `database/` and `backend/src`; docs say to run migrations only up to 005. *Suggested:* `git mv 006_*.sql 007_*.sql database/` and move the two Java files into the right package.
6. **Hardening (DB, static):** `stock_movements.sales_invoice_item_id` is tied to the store but not to the product, so a SALE movement could point at another product's line; batch-vs-ledger and `SUM(lines) = subtotal − discount` are application-enforced, not DB-enforced. Cross-store references otherwise look well protected by composite foreign keys in 001/002.
7. **Minor:** stock-out `as_of` defaults to the AI server's `date.today()`, not the store's time zone.
8. **Behaviour note, not a bug:** the dashboard (Java) and procurement (Python) agree on CRITICAL, but Python also raises HIGH/MEDIUM on ~2,850 of 20,000 products that the dashboard does not list. Expect the procurement list to be longer than the dashboard alert count.

## Reproduce
- Python (from `ai-service/`, after applying the patch): `python test_ai_logic.py; python test_contract.py; python test_cross_language.py java_alert_cases.csv`
- Java (from `backend/`): compile `src/main/java/com/smartstock/{billing/InvoiceCalculator,dashboard/*,finance/ProfitCalculator}.java` plus `ShopIntegrationTest.java`, run it with an output CSV path argument. `Compile.java` does this on any JDK 21+ without `javac` on the path.

## To get a real end-to-end result
Once the controllers exist, run on a machine with MySQL 8, JDK and Node: apply migrations 001–007, start the backend, then drive the 10 steps over HTTP with two stores and three roles (cross-store reads and writes must return 403/404; a cashier must never see cost fields). I can write that HTTP test script next, or the missing controllers first.
