import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings, get_settings
from app.main import app

client = TestClient(app)


def test_procurement_endpoint_returns_advisory_recommendations():
    response = client.post(
        "/api/v1/procurement/recommendations",
        json={
            "store_id": 7,
            "as_of_date": "2026-11-28",
            "products": [
                {
                    "product_id": "oil-1",
                    "name": "Cooking oil",
                    "unit": "L",
                    "current_stock": 30,
                    "avg_daily_sales": 10,
                    "history_days": 60,
                    "lead_time_days": 4,
                    "supplier_reliability": 1.0,
                    "unit_cost": 110,
                }
            ],
        },
    )

    assert response.status_code == 200
    result = response.json()
    assert result["store_id"] == 7
    assert result["requires_owner_approval"] is True
    assert result["orders_placed"] == 0
    assert result["items"][0]["recommended_quantity"] == 160
    assert result["items"][0]["action"] == "ORDER_NOW"


def test_procurement_endpoint_validates_bad_requests():
    response = client.post(
        "/api/v1/procurement/recommendations",
        json={"products": []},
    )

    assert response.status_code == 422


@pytest.mark.parametrize(
    ("path", "payload"),
    [
        ("/api/v1/pricing/trends", {"commodity": "Tomato", "observations": []}),
        (
            "/api/v1/procurement/recommendations",
            {
                "products": [
                    {
                        "product_id": 1,
                        "name": "Oil",
                        "current_stock": 1,
                        "lead_time_days": 2,
                        "unit_cost": 10,
                    }
                ]
            },
        ),
    ],
)
def test_new_endpoints_require_configured_api_key(monkeypatch, path, payload):
    monkeypatch.setitem(
        app.dependency_overrides,
        get_settings,
        lambda: Settings(api_key="test-secret"),
    )

    assert client.post(path, json=payload).status_code == 401
    response = client.post(path, json=payload, headers={"X-API-Key": "test-secret"})

    assert response.status_code == 200
