"""Tests for the modules merged from the prompt 17, 19 and 21 snapshots.

These exercise the pure Python logic and the schema mapping; they do not need FastAPI.
Fixtures are synthetic and labelled as such: no real shop data is used.
"""
from datetime import date, timedelta

import pytest
from pydantic import ValidationError

from app.analytics.service import run_seasonality
from app.pricing.trend_analysis import PriceObservation, analyze_price_trend
from app.procurement.alerts import generate_alerts, make_key, reconcile
from app.procurement.explanations import build_explanation, build_explanations
from app.schemas.seasonal import SeasonalRequest

AS_OF = date(2026, 11, 29)


# ------------------------------------------------------------------ seasonality
def _festival_history(multiplier: float):
    """Daily sales of 10, multiplied inside two past festival windows (incl. 7 lead-in days)."""
    windows = [(date(2024, 10, 28), date(2024, 11, 1)), (date(2025, 10, 18), date(2025, 10, 22))]
    day, points = date(2024, 1, 1), []
    while day < date(2026, 10, 1):
        in_window = any(a - timedelta(days=7) <= day <= b for a, b in windows)
        points.append({"day": day, "quantity": 10.0 * (multiplier if in_window else 1.0)})
        day += timedelta(days=1)
    return windows, points


def _seasonal_request(multiplier=2.0, extra_products=()):
    windows, points = _festival_history(multiplier)
    occurrences = [{"start": a, "end": b} for a, b in windows]
    occurrences.append({"start": date(2026, 11, 8), "end": date(2026, 11, 12)})
    return SeasonalRequest(
        store_id=1,
        as_of=date(2026, 10, 1),
        events=[{"name": "Test festival", "kind": "festival", "occurrences": occurrences}],
        products=[{"product_id": 1, "name": "Oil", "unit": "L", "points": points}, *extra_products],
    )


def test_seasonality_detects_planted_uplift():
    event = run_seasonality(_seasonal_request(2.0)).events[0]
    product = event.products[0]
    assert event.phase == "upcoming"
    assert event.days_until_start == (date(2026, 11, 8) - date(2026, 10, 1)).days
    assert event.lead_in_start == date(2026, 11, 1)  # 7 default lead-in days before the event
    assert product.status == "INCREASING"
    assert product.estimated_demand_change_pct == pytest.approx(100.0, abs=1.0)
    assert product.occurrences_used == 2
    assert product.evidence_level != "moderate"  # two occurrences must never read as strong evidence
    assert event.increasing_products == 1


def test_seasonality_flat_history_is_not_called_increasing():
    product = run_seasonality(_seasonal_request(1.0)).events[0].products[0]
    assert product.status == "NO_CLEAR_CHANGE"


def test_seasonality_new_product_is_insufficient_not_guessed():
    extra = {"product_id": 2, "name": "New item", "unit": "kg",
             "points": [{"day": date(2026, 9, 20), "quantity": 3}]}
    event = run_seasonality(_seasonal_request(2.0, [extra])).events[0]
    new_item = next(p for p in event.products if p.product_id == 2)
    assert new_item.status == "INSUFFICIENT_DATA"
    assert new_item.estimated_demand_change_pct is None
    assert event.insufficient_data_products == 1


def test_seasonality_request_validation():
    base = _seasonal_request().model_dump()
    with pytest.raises(ValidationError):  # duplicate event names
        SeasonalRequest(**{**base, "events": base["events"] * 2})
    with pytest.raises(ValidationError):  # event needs occurrences or a recurring rule, not neither
        SeasonalRequest(**{**base, "events": [{"name": "Empty", "kind": "festival"}]})


# ------------------------------------------------------------------ price trends
def _obs(offset, price, commodity="Onion"):
    return PriceObservation(
        commodity=commodity, market="Test Mandi", location=None,
        observation_date=date(2026, 9, 1) + timedelta(days=offset),
        min_price=None, max_price=None, modal_price=price, unit="QUINTAL", source="fixture",
    )


def _trend(observations, as_of=date(2026, 10, 30)):
    return analyze_price_trend(
        observations, commodity="Onion", market=None, unit=None, as_of=as_of, horizon_days=7
    )


def test_price_trend_rising_series():
    result = _trend([_obs(i, 2000 + 10.0 * i) for i in range(60)])
    assert result["trend"]["direction"] == "INCREASING"
    assert result["trend"]["slope_per_day"] == pytest.approx(10.0)
    assert result["trend"]["kind"] == "CALCULATED"


def test_price_trend_flat_series_is_not_a_trend():
    result = _trend([_obs(i, 2000.0) for i in range(60)])
    assert result["trend"]["direction"] != "INCREASING"
    assert result["trend"]["direction"] != "DECREASING"


def test_price_trend_two_points_withholds_trend_and_forecast():
    result = _trend([_obs(0, 2000), _obs(1, 2010)])
    assert result["trend"]["status"] == "INSUFFICIENT_DATA"
    assert result["forecast"]["status"] == "WITHHELD"


def test_price_trend_warns_when_data_is_stale():
    result = _trend([_obs(0, 2000), _obs(1, 2010)])
    assert any("old" in w for w in result["warnings"])


# ------------------------------------------------------------------ alerts
def _item(**overrides):
    item = {"store_id": 1, "product_id": 5, "product_name": "Rice", "unit": "kg",
            "current_stock": 0, "minimum_stock_level": 10, "avg_daily_sales": 4,
            "lead_time_days": 3, "recommended_quantity": 80}
    item.update(overrides)
    return item


def test_out_of_stock_item_gets_one_critical_alert():
    alerts = generate_alerts([_item()], AS_OF)
    assert [a["alert_type"] for a in alerts] == ["CRITICAL_STOCK"]
    assert alerts[0]["severity"] == "CRITICAL"
    assert alerts[0]["dedupe_key"] == make_key(1, 5, "CRITICAL_STOCK")


def test_healthy_item_gets_no_stock_alert():
    healthy = _item(current_stock=500, avg_daily_sales=2, recommended_quantity=0)
    assert generate_alerts([healthy], AS_OF) == []


def test_duplicate_items_in_one_request_produce_one_alert():
    assert len(generate_alerts([_item(), _item()], AS_OF)) == 1


def test_alert_requires_identifying_fields():
    bad = _item()
    del bad["product_name"]
    with pytest.raises(ValueError, match="product_name"):
        generate_alerts([bad], AS_OF)


def test_reconcile_creates_new_resolves_cleared_and_keeps_unrelated():
    item = _item()
    alerts = generate_alerts([item], AS_OF)
    result = reconcile(["1:5:LOW_STOCK", "1:5:PRICE_TREND", "1:9:LOW_STOCK"], alerts, [item])
    assert [a["dedupe_key"] for a in result["to_create"]] == ["1:5:CRITICAL_STOCK"]
    # LOW_STOCK was evaluated for product 5 and is gone -> resolve.
    assert "1:5:LOW_STOCK" in result["to_resolve"]
    # No price data was supplied, so the price alert is NOT resolved; product 9 was not evaluated.
    assert "1:5:PRICE_TREND" not in result["to_resolve"]
    assert "1:9:LOW_STOCK" not in result["to_resolve"]


def test_reconcile_does_not_repeat_an_active_alert():
    item = _item()
    alerts = generate_alerts([item], AS_OF)
    result = reconcile(["1:5:CRITICAL_STOCK"], alerts, [item])
    assert result["to_create"] == []
    assert result["unchanged"] == ["1:5:CRITICAL_STOCK"]


# ------------------------------------------------------------------ explanations
def test_explanation_headline_and_missing_data_not_invented():
    explanation = build_explanation(_item(), AS_OF)
    assert explanation["headline"] == "Order about 80 kg of Rice."
    assert "The product is out of stock." in explanation["why_selected"]
    assert explanation["product_id"] == 5


def test_explanation_without_recommendation_says_so():
    item = _item()
    del item["recommended_quantity"]
    assert "No quantity recommendation" in build_explanation(item, AS_OF)["headline"]


def test_explanation_zero_quantity_means_no_purchase():
    assert "No purchase needed" in build_explanation(_item(recommended_quantity=0), AS_OF)["headline"]


def test_explanations_batch_and_validation():
    assert len(build_explanations([_item(), _item(product_id=6)], AS_OF)) == 2
    with pytest.raises(ValueError, match="store_id"):
        build_explanations([{"product_id": 1, "product_name": "x"}], AS_OF)
