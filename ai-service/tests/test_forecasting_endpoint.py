from datetime import date, timedelta

import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings, get_settings
from app.main import app


@pytest.fixture
def client():
    app.dependency_overrides[get_settings] = lambda: Settings(api_key="forecast-test-key")
    try:
        with TestClient(app) as test_client:
            yield test_client
    finally:
        app.dependency_overrides.pop(get_settings, None)


def _payload(days: int):
    start = date(2026, 1, 1)
    return {
        "tenant_id": "store-1",
        "product_id": "product-2",
        "horizon_days": 7,
        "history": [
            {"date": (start + timedelta(days=offset)).isoformat(), "quantity": float(offset % 4)}
            for offset in range(days)
        ],
    }


def test_forecast_endpoint_requires_api_key(client):
    response = client.post("/api/v1/forecasting/predict", json=_payload(10))

    assert response.status_code == 401


def test_forecast_endpoint_uses_rolling_validation_and_returns_daily_forecast(client):
    response = client.post(
        "/api/v1/forecasting/predict",
        json=_payload(10),
        headers={"X-API-Key": "forecast-test-key"},
    )

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "limited"
    assert body["selected_model"] == "moving_average"
    assert body["history_days"] == 10
    assert len(body["daily"]) == 7
    assert body["horizons"][0]["horizon_days"] == 7
    assert body["evaluation"][0]["status"] == "evaluated"
    assert body["evaluation"][0]["folds"] == 1


def test_forecast_endpoint_reports_insufficient_history_without_inventing_a_forecast(client):
    response = client.post(
        "/api/v1/forecasting/predict",
        json=_payload(2),
        headers={"X-API-Key": "forecast-test-key"},
    )

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "insufficient_data"
    assert body["confidence"] == "none"
    assert body["selected_model"] is None
    assert body["daily"] == []
    assert body["horizons"] == []


def test_forecast_endpoint_rejects_duplicate_days(client):
    payload = _payload(3)
    payload["history"][1]["date"] = payload["history"][0]["date"]

    response = client.post(
        "/api/v1/forecasting/predict",
        json=payload,
        headers={"X-API-Key": "forecast-test-key"},
    )

    assert response.status_code == 422
