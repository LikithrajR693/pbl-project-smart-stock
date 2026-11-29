from datetime import date, timedelta

from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_price_trend_returns_observed_and_withheld_forecast_for_sparse_data():
    body = {
        "commodity": "Tomato",
        "market": "Central",
        "as_of": "2026-11-28",
        "observations": [
            {
                "commodity": "Tomato",
                "market": "Central",
                "observation_date": (date(2026, 11, 27) - timedelta(days=1)).isoformat(),
                "modal_price": 24.5,
                "unit": "kg",
                "source": "test",
            },
            {
                "commodity": "Tomato",
                "market": "Central",
                "observation_date": "2026-11-27",
                "modal_price": 25.0,
                "unit": "kg",
                "source": "test",
            },
        ],
    }

    response = client.post("/api/v1/pricing/trends", json=body)

    assert response.status_code == 200
    result = response.json()
    assert result["status"] == "OK"
    assert result["latest_observation"]["kind"] == "OBSERVED"
    assert result["latest_observation"]["modal_price"] == 25.0
    assert result["forecast"]["kind"] == "FORECAST"
    assert result["forecast"]["status"] == "WITHHELD"
    assert result["forecast"]["is_confirmed_price"] is False


def test_price_trend_rejects_mixed_markets_when_market_is_omitted():
    body = {
        "commodity": "Tomato",
        "as_of": "2026-11-28",
        "observations": [
            {
                "commodity": "Tomato",
                "market": market,
                "observation_date": "2026-11-27",
                "modal_price": 25.0,
                "unit": "kg",
                "source": "test",
            }
            for market in ("Central", "North")
        ],
    }

    response = client.post("/api/v1/pricing/trends", json=body)

    assert response.status_code == 422
    assert "several markets" in response.json()["detail"]


def test_price_trend_validates_price_ranges():
    body = {
        "commodity": "Tomato",
        "market": "Central",
        "observations": [
            {
                "commodity": "Tomato",
                "market": "Central",
                "observation_date": "2026-11-27",
                "min_price": 30,
                "modal_price": 25,
                "unit": "kg",
                "source": "test",
            }
        ],
    }

    response = client.post("/api/v1/pricing/trends", json=body)

    assert response.status_code == 422
