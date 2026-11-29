# Known limitations

Status checked against the repository on 2026-11-29. The generated inventory under `docs/` is
source-derived, not proof that the application runs end to end.

## Verification status
- **Not deployed.** No deployment has been performed or verified.
- `scripts/generate_docs.py` has been run against the project root. It excludes numbered prompt snapshot
  directories so historical copies do not inflate API, SQL, and test inventories.
- The generated testing report records actual test command results only when invoked with `--run-tests`.
  A passing unit suite is not a full-stack or deployed verification.
- No end-to-end demo run of the website has been verified by the assistant.

## Build and integration status
- The backend, AI service, frontend, and SQL migrations are present in the repository; inventory docs describe
  detected files and routes, not completeness or runtime health.
- Backend controllers/integration remain incomplete; see `docs/FEATURE_STATUS.md` and `HANDOFF.md`.
- The forecasting and stockout logic, authenticated AI endpoints, and c27 integration checks have automated
  coverage. Spring/SQL end-to-end behavior and browser flows have not been verified.
- The c28 research harness and its recorded synthetic output are in
  `ai-service/reports/research/prompt28/`. Policy C is still not run unless a real CAPI callable is supplied.
- Frontend build/lint has not been run in this environment because Node.js/npm are unavailable.

## Research limitations
- Existing synthetic experiment results are recorded in `ai-service/reports/research/prompt28/`. To reproduce them,
  run `python -m app.research.run_experiments --seeds 5 --skus 20 --days 365 --out reports/research/prompt28`
  from `ai-service/`.
- Policies A and B use default parameters, not tuned per scenario; tuning could change the ranking.
- Synthetic demand is Poisson-based and not calibrated to a real shop; all costs and lead times are assumptions.
- Real-data sales are not true demand (stockout censoring); no real dataset is bundled.
- Single simulator, per-SKU decisions, no budget cap, minimum order quantities or supplier price changes.
- Results from synthetic and real data must not be pooled.

## Documentation generator limitations
- API docs list routes only (no request/response schemas); FastAPI `include_router` prefixes are not resolved.
- ER diagram reads SQL files only; tables defined only through JPA entities are missed.
- Architecture links appear only when a matching string is found in source.
- "Present in code" is never "verified working".
