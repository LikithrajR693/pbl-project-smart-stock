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
