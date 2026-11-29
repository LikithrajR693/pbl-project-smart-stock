import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings, get_settings
from app.main import app


@pytest.fixture
def keyed_client():
    app.dependency_overrides[get_settings] = lambda: Settings(api_key="test-key")
    try:
        with TestClient(app) as client:
            yield client
    finally:
        app.dependency_overrides.pop(get_settings, None)


def test_sales_history_probe_requires_configured_api_key(keyed_client):
    payload = {
        "store_id": 1,
        "product_id": 2,
        "points": [{"day": "2026-06-01", "quantity": 3}],
    }

    assert keyed_client.post("/v1/validate/sales-history", json=payload).status_code == 401
    assert keyed_client.post(
        "/v1/validate/sales-history",
        json=payload,
        headers={"X-API-Key": "wrong"},
    ).status_code == 401
    response = keyed_client.post(
        "/v1/validate/sales-history",
        json=payload,
        headers={"X-API-Key": "test-key"},
    )
    assert response.status_code == 200
    assert response.json()["total_quantity"] == 3


def test_stockout_endpoint_requires_configured_api_key(keyed_client):
    payload = {
        "store_id": 1,
        "products": [
            {
                "product_id": 1,
                "name": "Rice",
                "current_stock": 0,
                "avg_daily_sales": 5,
                "lead_time_days": 2,
            }
        ],
    }

    assert keyed_client.post("/v1/procurement/stockout", json=payload).status_code == 401
    response = keyed_client.post(
        "/v1/procurement/stockout",
        json=payload,
        headers={"X-API-Key": "test-key"},
    )
    assert response.status_code == 200
    assert response.json()["summary"]["critical"] == 1
    assert response.json()["items"][0]["product_id"] == 1
