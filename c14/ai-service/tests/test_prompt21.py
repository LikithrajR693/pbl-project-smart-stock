from datetime import date

from fastapi.testclient import TestClient

from app.main import app
from app.procurement.alerts import generate_alerts, reconcile
from app.procurement.explanations import build_explanation, price_evaluable

client = TestClient(app)
AS_OF = date(2026, 11, 28)


def item(**overrides):
    value = {
        "store_id": 1,
        "product_id": 2,
        "product_name": "Rice",
        "unit": "kg",
        "priority": "CRITICAL",
        "raps_score": 82,
        "current_stock": 2,
        "minimum_stock_level": 5,
        "avg_daily_sales": 1,
        "days_until_stockout": 2,
        "lead_time_days": 4,
        "incoming_quantity": 3,
        "recommended_quantity": 20,
        "order_by_date": "2026-11-28",
        "quantity": {
            "demand_basis": "recent average",
            "cover_days": 20,
            "demand_per_day_used": 1,
            "demand_over_cover": 20,
            "safety_stock": 5,
            "seasonal_uplift": 0,
            "target_stock": 25,
            "cap_applied": None,
            "cap_quantity": None,
            "rounding_unit": 1,
        },
        "data_quality": {"sales_days_available": 45},
        "raps_factors": [{"name": "stockout", "contribution": 0.8}],
        "seasonal_events": [],
    }
    value.update(overrides)
    return value


def test_explanation_uses_input_values_and_reports_inconsistent_quantity():
    result = build_explanation(item(), as_of=AS_OF)

    assert result["headline"] == "Order about 20 kg of Rice by 2026-11-28."
    assert result["quantity"]["steps"][-1]["value"] == 20
    assert result["why_priority"]["top_score_factors"] == ["stockout: 0.8"]
    assert result["uncertainty"]["level"] == "MEDIUM"


def test_alert_generation_prioritizes_stockout_and_deduplicates():
    alerts = generate_alerts([item(), item()], as_of=AS_OF)

    assert len(alerts) == 1
    assert alerts[0]["alert_type"] == "CRITICAL_STOCK"
    assert alerts[0]["severity"] == "CRITICAL"
    assert alerts[0]["dedupe_key"] == "1:2:CRITICAL_STOCK"


def test_reconcile_creates_unchanged_and_resolves_evaluated_alerts():
    alerts = generate_alerts([item()], as_of=AS_OF)
    result = reconcile(
        ["1:2:CRITICAL_STOCK", "1:2:LOW_STOCK", "1:2:PRICE_TREND:increasing"],
        alerts,
        [item()],
    )

    assert result["to_create"] == []
    assert result["unchanged"] == ["1:2:CRITICAL_STOCK"]
    assert result["to_resolve"] == ["1:2:LOW_STOCK"]
    assert "1:2:PRICE_TREND:increasing" not in result["to_resolve"]


def test_price_trend_is_not_evaluable_without_a_real_latest_observation():
    trend = {
        "status": "OK",
        "trend": {
            "status": "OK",
            "direction": "INCREASING",
            "percent_change_over_window": 5,
            "window_days": 30,
        },
    }

    assert price_evaluable(trend) is False


def test_explanations_endpoint_converts_nested_event_dates():
    body = {
        "as_of": "2026-11-28",
        "items": [
            item(
                seasonal_events=[
                    {
                        "event_name": "Festival",
                        "event_date": "2026-12-10",
                        "expected_change_pct": 20,
                        "basis_years": 2,
                    }
                ]
            )
        ],
    }

    response = client.post("/api/v1/procurement/explanations", json=body)

    assert response.status_code == 200
    result = response.json()[0]
    assert "Festival is on 2026-12-10" in " ".join(result["why_selected"])


def test_alert_reconciliation_endpoint_returns_state_changes():
    response = client.post(
        "/api/v1/alerts/reconcile",
        json={
            "as_of": "2026-11-28",
            "active_keys": ["1:2:LOW_STOCK"],
            "items": [item()],
        },
    )

    assert response.status_code == 200
    result = response.json()
    assert result["alerts"][0]["alert_type"] == "CRITICAL_STOCK"
    assert result["to_create"][0]["alert_type"] == "CRITICAL_STOCK"
    assert result["to_resolve"] == ["1:2:LOW_STOCK"]


def test_prompt21_endpoints_require_configured_api_key(monkeypatch):
    from app.core.config import Settings, get_settings

    monkeypatch.setitem(
        app.dependency_overrides,
        get_settings,
        lambda: Settings(api_key="test-secret"),
    )
    body = {"items": [item()], "as_of": "2026-11-28"}

    assert client.post("/api/v1/procurement/explanations", json=body).status_code == 401
    assert client.post("/api/v1/alerts", json=body).status_code == 401
    headers = {"X-API-Key": "test-secret"}
    assert client.post("/api/v1/procurement/explanations", json=body, headers=headers).status_code == 200
    assert client.post("/api/v1/alerts", json=body, headers=headers).status_code == 200
