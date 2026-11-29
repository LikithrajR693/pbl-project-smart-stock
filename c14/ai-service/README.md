# AI Service (FastAPI)

## Run
    python -m venv .venv && source .venv/bin/activate
    pip install -r requirements.txt
    cp .env.example .env
    uvicorn app.main:app --reload

- Health: GET /health
- Docs: /docs
- Test: pytest
- Price trends: POST /api/v1/pricing/trends
- Procurement recommendations: POST /api/v1/procurement/recommendations
- Procurement explanations: POST /api/v1/procurement/explanations
- Current procurement alerts: POST /api/v1/alerts
- Alert state reconciliation: POST /api/v1/alerts/reconcile

Pricing and procurement endpoints require the `X-API-Key` header when `API_KEY`
is configured. These endpoints are stateless: pricing analyzes observations
sent in the request; procurement returns recommendations and explanations; and
alerts returns current conditions and reconciliation changes for the backend
to persist. The AI service never places orders or stores notifications.

## Layout
    app/
      main.py          app factory
      core/            config, security (X-API-Key), error handling
      api/             health + versioned router (/api/v1)
      forecasting/     router (stub; logic comes in the next prompt)
      pricing/         observed price trend analysis and forecasting
      procurement/     CAPI-RAPS procurement recommendation engine
      analytics/       placeholder
      models/          ML model wrappers / registry (placeholder)
      schemas/         Pydantic request/response contracts
    tests/
