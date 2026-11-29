# AI Service (FastAPI)

## Run
    python -m venv .venv && source .venv/bin/activate
    pip install -r requirements.txt
    cp .env.example .env
    uvicorn app.main:app --reload

- Health: GET /health
- Docs: /docs
- Test: pytest

## Layout
    app/
      main.py          app factory
      core/            config, security (X-API-Key), error handling
      api/             health + versioned router (/api/v1)
      forecasting/     router (stub; logic comes in the next prompt)
      pricing/         placeholder
      procurement/     placeholder
      analytics/       placeholder
      models/          ML model wrappers / registry (placeholder)
      schemas/         Pydantic request/response contracts
    tests/

## Prompt 27 and 28 validation

- Prompt 27 fixes the `SalesPoint.day`/legacy `.date` forecasting adapter and applies the configured API key
  to the two direct business endpoints. Run the tests with `python -m pytest -q` from `ai-service/`.
- The original c27 standalone tests are preserved in [`../c27/`](../c27/). Run them from `ai-service/` with
  `python ..\c27\test_contract.py` and `python ..\c27\test_ai_logic.py`. Current evidence and limitations are in
  [`../c27/VALIDATION.md`](../c27/VALIDATION.md).
- Prompt 28's research package is under `app/research/`. Run a reproducible synthetic comparison with:
  `python -m app.research.run_experiments --seeds 5 --skus 20 --days 365 --out reports/research/prompt28`.
- For user-supplied transaction CSVs, use `--real-csv`, `--date-col`, `--sku-col`, and `--qty-col`.
  CSV sales are not uncensored demand; assumed costs/lead times and zero-filled gaps are listed in the report.
  Policy C is explicitly omitted unless a real CAPI callable is supplied using `--capi module:function`.
- pandas is required for the optional CSV loader. No dataset is downloaded or bundled.
