# SmartStock 2.0 handover

NOTE: This file was created in a workspace that did not contain the earlier project files
(no repo, no HANDOFF.md, no ai-service/). Merge this into your existing HANDOFF.md; do not overwrite it.

## Prompt 20: CAPI procurement engine (batch 1 of 2) - DONE, tested
Files (copy into the repo under ai-service/):
- app/schemas/procurement.py  request, config (RAPS weights), response models
- app/procurement/capi.py     run_capi(request) -> response; pure Python, no I/O
- tests/test_capi.py          28 tests incl. 300 randomized invariant runs (all pass)
- app/__init__.py, app/schemas/__init__.py, app/procurement/__init__.py are empty; skip if Prompt 14 already created them.

Run: cd ai-service && python -m pytest tests -q   (needs pydantic>=2, pytest)

Design: see the module docstring in capi.py (formulas for demand, lead time, coverage, quantity, timing, RAPS, priority).
Priority = coverage rule (Critical/High/Medium/Low); RAPS may escalate to HIGH at most.
Budget is spent in priority order. Output is advisory: requires_owner_approval=True, orders_placed=0.

### Pending for Prompt 20
- Batch 2: app/procurement/router.py (POST /procurement/recommendations) wired into app/main.py. Not written: FastAPI was not installed here, so it could not be tested.
- Spring Boot must build the ProductContext payload (stock, sales, open POs, supplier price/lead time) from MySQL.
- ProductContext fields forecast_daily_demand, price_change_pct, seasonal_uplift_pct come from Prompts 15, 17, 19 (not built yet). Until then CAPI falls back to recent average sales and records an assumption.
- Default config values are starting points, not calibrated. Calibrate in Prompt 28.

## Prompt 22: layout and navigation - DONE, browser-tested with a stand-in router
Files (copy into the repo under frontend/src/layouts/):
- navigation.tsx  nav sections, role visibility, inline SVG icons (no icon dependency)
- AppLayout.tsx   sidebar, header, profile menu, responsive container, <Outlet />
- layout.css      all classes prefixed ss-; drawer below 1024px; desktop fixed sidebar

AppLayout props: user ({name,email,role} | null), storeName, onSignOut. Nothing is hardcoded.
Role-based menu hiding is a UI convenience only; the backend enforces access.
Needs: react, react-dom, react-router-dom (v6+). No other dependency.

### Prompt 22 (batch 2) - Wired and build-verified
- Added the React/Vite scaffold, mounted `AppLayout` as a layout route, and registered all 12 paths.
- Placeholder pages remain for feature areas not yet implemented.
- Auth user/storeName/onSignOut must come from the auth backend (Prompt 7, unfinished).
- Alerts bell has no unread count because no data source exists yet.
- Strict TypeScript and Vite production build pass with the real React Router package.

## Prompt 23: product and inventory pages - UI DONE; backend route contract UNVERIFIED
Files are integrated under `c23/frontend/src/`:
- api/stockApi.ts          ALL backend assumptions live here (endpoints, JSON fields, CSRF, errors, formatting, StoreContext)
- pages/ProductsPage.tsx   list, search (300 ms debounce), category filter, low-stock filter, status badges,
                           add/edit dialog (validation, double-submit guard, focus handling), deactivate with confirm
- pages/pages.css          shared page styles (buttons, inputs, table, badges, dialog, banners)

The app renders both pages inside a `StoreContext.Provider`. A local development store context may be set with `VITE_STORE_ID`, `VITE_STORE_ROLE`, and `VITE_CURRENCY`; authentication wiring is still pending.

### Backend contract status
Inventory DTO/service sources are available, but `ProductController` and `InventoryController` are not. The frontend maps the Java inventory response names (`quantity`, `minStockLevel`, `type`, `quantityChange`) and inventory search uses `q`, `categoryId`, `lowOnly`, `page`, and `size`.
GET/POST/PUT /api/stores/{id}/products[/{pid}] with {name,sku,categoryId,unit,purchasePrice,sellingPrice,minStockLevel,supplierId,leadTimeDays}
POST /api/stores/{id}/products/{pid}/deactivate -> 204
Inventory endpoint paths and product response details remain assumptions centralized in `src/api/stockApi.ts`; reconcile these when controllers exist. Writes echo the `XSRF-TOKEN` cookie through `X-XSRF-TOKEN`; all requests include credentials.

### Known gaps
- Backend ProductController (Prompt 8) and InventoryController (Prompt 9) did not exist when this was written; endpoints may not exist yet.
- No category list/create endpoint is known: category options are collected from products already loaded, so a category with no products cannot be chosen and categories cannot be created here.
- No supplier endpoint exists (Prompt 11 unfinished): the form does not edit the supplier. Edits send the loaded supplierId back unchanged so it is not cleared.
- Cashier/manager permission for add/edit/deactivate is a guess (hidden only for CASHIER); backend rules may differ.
- Tested in a browser against a MOCK of the contract written by me, which proves the screen logic, not the real API.

### Prompt 23 (batch 2) - UI implemented; backend controller contract pending
- Added current stock, opening stock, increase/decrease, damaged/expired write-off, physical-count adjustment, and paginated movement history with product/type/date filters.
- Product rows link to that product's movement history.
- Mounted `/products` and `/inventory` in the React layout, with a StoreContext development bridge sourced from Vite environment variables.
- Inventory DTO/service field names are aligned to the Java sources. Endpoint paths remain assumptions until `ProductController` and `InventoryController` are available.

## Unfinished from earlier prompts (as reported in the chat; not verifiable here)
- Prompt 3 batch 2 (FastAPI skeleton), Prompt 4 (React/Vite)
- Prompt 7: security batches 2-4 (every controller depends on it)
- Prompt 8: ProductController; Prompt 9: InventoryController
- Prompt 10 batch 2 (billing); Prompt 11 batches 2-3; Prompt 12 batch 2 (FinanceController); Prompt 13 batch 2 (DashboardService/Controller)
- Prompt 14 (AI service skeleton) was interrupted; Prompts 15-19 not done
- Spring/Java code in earlier prompts was never compiled
