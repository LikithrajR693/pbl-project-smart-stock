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

## Unfinished from earlier prompts (as reported in the chat; not verifiable here)
- Prompt 3 batch 2 (FastAPI skeleton), Prompt 4 (React/Vite)
- Prompt 7: security batches 2-4 (every controller depends on it)
- Prompt 8: ProductController; Prompt 9: InventoryController
- Prompt 10 batch 2 (billing); Prompt 11 batches 2-3; Prompt 12 batch 2 (FinanceController); Prompt 13 batch 2 (DashboardService/Controller)
- Prompt 14 (AI service skeleton) was interrupted; Prompts 15-19 not done
- Spring/Java code in earlier prompts was never compiled
