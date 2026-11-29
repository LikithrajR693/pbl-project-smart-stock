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

### Prompt 20 batch 2 status
- `POST /api/v1/procurement/recommendations` is wired into the existing AI-service router and covered by API tests.
- Spring Boot must build the ProductContext payload (stock, sales, open POs, supplier price/lead time) from MySQL.
- Spring Boot has not yet been wired to populate forecast_daily_demand (Prompt 15), seasonal_uplift_pct (Prompt 17), or price_change_pct (Prompt 19) from MySQL/AI results. CAPI falls back to recent average sales for demand and records that assumption.
- Default config values are starting points, not calibrated. Calibrate in Prompt 28.

## Prompt 22: layout and navigation - DONE, browser-tested with a stand-in router
Files (copy into the repo under frontend/src/layouts/):
- navigation.tsx  nav sections, role visibility, inline SVG icons (no icon dependency)
- AppLayout.tsx   sidebar, header, profile menu, responsive container, <Outlet />
- layout.css      all classes prefixed ss-; drawer below 1024px; desktop fixed sidebar

AppLayout props: user ({name,email,role} | null), storeName, onSignOut. Nothing is hardcoded.
Role-based menu hiding is a UI convenience only; the backend enforces access.
Needs: react, react-dom, react-router-dom (v6+). No other dependency.

### Prompt 22: layout and navigation (batch 2) - DONE, build-verified
- Added the Vite/React/strict TypeScript scaffold under `frontend/`.
- `src/App.tsx` mounts `AppLayout` as a layout route and defines all 12 requested paths, with placeholder pages and a not-found page.
- `npm run build` passes with the real React Router package.
- Auth user/storeName/onSignOut remain unwired until the auth backend is available; no user or store is hardcoded.
- Alerts bell has no unread count because no data source exists yet.

## Prompt 21: procurement explanations and alerts - DONE, tested
- Added `app/procurement/explanations.py` and `app/procurement/alerts.py` to the AI service.
- Added API routes for `/api/v1/procurement/explanations`, `/api/v1/alerts`, and `/api/v1/alerts/reconcile`.
- The AI service remains stateless; the backend owns notification persistence.
- Added the notification schema as migration 007 because migration 006 is already used by market prices.
- Added insert and update triggers to enforce that a notification's product belongs to the same store.

## Unfinished from earlier prompts (as reported in the chat; not verifiable here)
- Prompt 3 batch 2 (FastAPI skeleton), Prompt 4 (React/Vite)
- Prompt 7: security batches 2-4 (every controller depends on it)
- Prompt 8: ProductController; Prompt 9: InventoryController
- Prompt 10 batch 2 (billing); Prompt 11 batches 2-3; Prompt 12 batch 2 (FinanceController); Prompt 13 batch 2 (DashboardService/Controller)
- Prompt 14 (AI service skeleton) was interrupted; Prompts 15-17 are not integrated in the current AI-service scaffold; Prompt 19 is integrated there.
- Spring/Java code in earlier prompts was never compiled
