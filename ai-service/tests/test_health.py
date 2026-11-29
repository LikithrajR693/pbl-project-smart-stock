from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def _history(n=14):
    return [{"date": f"2025-01-{i:02d}", "quantity": 5} for i in range(1, n + 1)]


def test_health():
    r = client.get("/health")
    assert r.status_code == 200
    assert r.json()["status"] == "ok"


def test_forecast_rejects_bad_payload():
    r = client.post("/api/v1/forecasting/predict", json={"tenant_id": "t1", "horizon_days": 0})
    assert r.status_code == 422
    assert r.json()["error"] == "validation_error"


def test_forecast_rejects_unknown_fields():
    body = {"tenant_id": "t1", "product_id": "p1", "horizon_days": 7, "history": _history(), "x": 1}
    assert client.post("/api/v1/forecasting/predict", json=body).status_code == 422


def test_forecast_valid_payload_returns_limited_estimate():
    body = {"tenant_id": "t1", "product_id": "p1", "horizon_days": 7, "history": _history()}
    response = client.post("/api/v1/forecasting/predict", json=body)

    assert response.status_code == 200
    assert response.json()["status"] == "limited"
    assert response.json()["selected_model"] == "moving_average"
    assert response.json()["horizons"][0]["expected_total"] == 35.0
