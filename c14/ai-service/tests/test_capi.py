"""Tests for the CAPI engine. Run from ai-service/:  python -m pytest tests -q"""
import random
from datetime import date

import pytest
from pydantic import ValidationError

from app.procurement.capi import run_capi
from app.schemas.procurement import Action, CAPIConfig, CAPIRequest, Priority, ProductContext

TODAY = date(2026, 11, 28)


def prod(**kw):
    base = dict(product_id=1, name="Oil", unit="L", current_stock=30, avg_daily_sales=10,
                history_days=60, lead_time_days=4, unit_cost=110, supplier_reliability=1.0)
    base.update(kw)
    return ProductContext(**base)


def run(products, **kw):
    if not isinstance(products, list):
        products = [products]
    return run_capi(CAPIRequest(as_of_date=TODAY, products=products, **kw))


def one(p, **kw):
    return run(p, **kw).items[0]


def test_hand_calculated_quantity():
    # reliability 1 -> lead 4; target = 10*(4+14) + 0.25*10*4 = 190; need = 160
    r = one(prod())
    assert r.breakdown.target_stock_level == 190
    assert r.recommended_quantity == 160
    assert r.estimated_cost == 160 * 110
    assert r.priority == Priority.CRITICAL      # 3 days cover < 4 days lead time
    assert r.action == Action.ORDER_NOW
    assert r.expected_stockout_date == date(2026, 12, 1)


def test_well_stocked_product_needs_nothing():
    r = one(prod(current_stock=500))
    assert r.recommended_quantity == 0
    assert r.action == Action.NO_ACTION
    assert r.priority == Priority.LOW
    assert r.order_by_date is None


def test_order_deadline_and_date():
    # cover 10 days, lead 4 -> order within 6 days; need > 0 because target is 190
    r = one(prod(current_stock=100))
    assert r.days_until_order_deadline == 6
    assert r.order_by_date == date(2026, 12, 4)
    assert r.action == Action.PLAN_ORDER


def test_lower_reliability_lengthens_lead_time_and_raises_quantity():
    good = one(prod(supplier_reliability=1.0))
    bad = one(prod(supplier_reliability=0.4))
    assert bad.breakdown.effective_lead_time_days > good.breakdown.effective_lead_time_days
    assert bad.recommended_quantity > good.recommended_quantity
    assert bad.components.supplier_risk > good.components.supplier_risk


def test_incoming_order_reduces_need():
    without = one(prod(current_stock=60))
    with_po = one(prod(current_stock=60, incoming_quantity=100, incoming_eta_days=2))
    assert with_po.recommended_quantity == without.recommended_quantity - 100


def test_incoming_order_arriving_after_stockout_is_flagged():
    r = one(prod(current_stock=20, incoming_quantity=500, incoming_eta_days=6))
    assert r.breakdown.days_until_stockout == 2
    assert any("after the projected stockout" in s for s in r.reasons)
    assert r.priority == Priority.CRITICAL


def test_expedite_when_order_exists_but_is_late():
    r = one(prod(current_stock=20, incoming_quantity=1000, incoming_eta_days=6))
    assert r.recommended_quantity == 0
    assert r.action == Action.EXPEDITE_INCOMING


def test_rising_price_buys_ahead():
    flat = one(prod(current_stock=100))
    up = one(prod(current_stock=100, price_change_pct=15, price_trend_source="Agmarknet (test)"))
    assert up.breakdown.cover_days_used > flat.breakdown.cover_days_used
    assert up.recommended_quantity > flat.recommended_quantity
    assert up.action == Action.ORDER_NOW
    assert up.components.price_risk > 0
    assert any("observed" in s and "Agmarknet" in s for s in up.reasons)


def test_forecast_price_is_labelled_and_less_trusted():
    obs = one(prod(current_stock=100, price_change_pct=15))
    fc = one(prod(current_stock=100, price_change_pct=15, price_trend_is_forecast=True))
    assert fc.recommended_quantity < obs.recommended_quantity
    assert any("forecast" in s for s in fc.reasons)
    assert any("not a confirmed market price" in s for s in fc.uncertainty)


def test_falling_price_defers_a_non_urgent_order():
    r = one(prod(current_stock=150, price_change_pct=-12))
    assert r.action == Action.DEFER
    assert r.order_by_date is not None and r.order_by_date > TODAY


def test_seasonal_uplift_raises_demand_scaled_by_confidence():
    base = one(prod(current_stock=100))
    full = one(prod(current_stock=100, seasonal_uplift_pct=30, seasonal_confidence=1.0, seasonal_event="Diwali"))
    half = one(prod(current_stock=100, seasonal_uplift_pct=30, seasonal_confidence=0.5))
    assert full.breakdown.demand_per_day == pytest.approx(13.0)
    assert half.breakdown.demand_per_day == pytest.approx(11.5)
    assert full.recommended_quantity > half.recommended_quantity > base.recommended_quantity
    assert any("Diwali" in s for s in full.reasons)


def test_seasonality_not_double_counted():
    r = one(prod(forecast_daily_demand=12, forecast_includes_seasonality=True,
                 seasonal_uplift_pct=30, seasonal_confidence=1.0))
    assert r.breakdown.demand_per_day == pytest.approx(12.0)
    assert any("not applied again" in s for s in r.assumptions)


def test_storage_cap():
    r = one(prod(max_storage_quantity=100))
    assert r.recommended_quantity == 70      # room = 100 - 30
    assert any("Storage" in s for s in r.constraints_applied)
    assert r.components.storage_pressure > 0


def test_shelf_life_cap():
    # sellable = 10 * 5 days * 0.7 = 35 -> room 5
    r = one(prod(shelf_life_days=5))
    assert r.recommended_quantity == 5
    assert any("Shelf life" in s for s in r.constraints_applied)


def test_existing_stock_expiry_risk_is_reported():
    r = one(prod(current_stock=100, nearest_expiry_days=3, expiring_quantity=80))
    assert r.components.expiry_risk == pytest.approx(0.625)   # (80 - 30) / 80
    assert any("may expire" in s for s in r.reasons)


def test_order_multiple_and_moq():
    r = one(prod(order_multiple=25, min_order_quantity=50))
    assert r.recommended_quantity % 25 == 0
    assert r.recommended_quantity >= 160


def test_budget_goes_to_higher_priority_first():
    crit = prod(product_id=1, name="Oil", current_stock=10, unit_cost=100)           # critical
    low = prod(product_id=2, name="Biscuit", current_stock=125, unit_cost=100)       # low/medium
    res = run([crit, low], available_budget=15000)
    by = {i.name: i for i in res.items}
    # Oil needs 180 (cost 18,000) but only 15,000 is available -> 150 units; nothing is left for Biscuit.
    assert by["Oil"].recommended_quantity == 150
    assert by["Biscuit"].recommended_quantity == 0
    assert by["Biscuit"].action == Action.CONSTRAINED
    assert res.summary.budget_remaining == pytest.approx(0)


def test_zero_budget_blocks_everything_and_says_so():
    r = one(prod(), available_budget=0)
    assert r.recommended_quantity == 0
    assert r.action == Action.CONSTRAINED
    assert any("Budget" in s for s in r.constraints_applied)
    assert r.priority == Priority.CRITICAL      # priority is not hidden by the budget


def test_raps_can_escalate_to_high_but_never_critical():
    cfg = CAPIConfig(raps_high_threshold=30, raps_medium_threshold=10)
    r = one(prod(current_stock=200, price_change_pct=20, supplier_reliability=0.2,
                 seasonal_uplift_pct=80, seasonal_confidence=1.0), config=cfg)
    assert r.priority in (Priority.HIGH, Priority.MEDIUM)
    assert r.priority != Priority.CRITICAL


def test_missing_inputs_are_recorded_as_assumptions_not_hidden():
    p = ProductContext(product_id=9, name="Salt", current_stock=5, avg_daily_sales=2,
                       lead_time_days=2, unit_cost=20)
    r = one(p)
    text = " ".join(r.assumptions)
    assert "No forecast" in text and "reliability" in text
    assert r.confidence_label == "LOW"


def test_confidence_rises_with_forecast_history_and_known_reliability():
    weak = one(ProductContext(product_id=1, name="A", current_stock=5, avg_daily_sales=2,
                              lead_time_days=2, unit_cost=20))
    strong = one(prod(forecast_daily_demand=10))
    assert strong.confidence > weak.confidence


def test_advisory_only():
    res = run(prod())
    assert res.requires_owner_approval is True
    assert res.orders_placed == 0
    assert res.methodology_version == "CAPI-RAPS-1.0"


def test_every_item_has_reasons_and_uncertainty():
    for it in run(prod()).items:
        assert it.reasons and it.uncertainty


def test_items_sorted_by_priority_then_raps():
    res = run([prod(product_id=1, name="Rice", current_stock=500),
               prod(product_id=2, name="Oil", current_stock=5)])
    assert res.items[0].name == "Oil"


def test_validation_rejects_bad_input():
    with pytest.raises(ValidationError):
        prod(current_stock=-1)
    with pytest.raises(ValidationError):
        prod(unit_cost=0)
    with pytest.raises(ValidationError):
        prod(supplier_reliability=1.5)
    with pytest.raises(ValidationError):
        CAPIRequest(products=[])
    with pytest.raises(ValidationError):
        CAPIRequest(products=[prod(), prod()])           # duplicate product_id
    with pytest.raises(ValidationError):
        CAPIConfig(penalty_expiry=0.6, penalty_budget=0.3, penalty_storage=0.3)
    with pytest.raises(ValidationError):
        CAPIConfig(weight_demand=0, weight_price=0, weight_supplier=0)
    with pytest.raises(ValidationError):
        CAPIConfig(raps_medium_threshold=80, raps_high_threshold=70)
    with pytest.raises(ValidationError):
        prod(unknown_field=1)


def test_config_weights_change_the_score():
    p = prod(current_stock=200, price_change_pct=20, supplier_reliability=0.9)
    price_heavy = one(p, config=CAPIConfig(weight_demand=0, weight_price=1, weight_supplier=0))
    supplier_heavy = one(p, config=CAPIConfig(weight_demand=0, weight_price=0, weight_supplier=1))
    assert price_heavy.raps > supplier_heavy.raps


def test_zero_demand_product_below_minimum_is_topped_up():
    r = one(prod(current_stock=2, avg_daily_sales=0, min_stock_level=10))
    assert r.recommended_quantity == 8
    assert r.priority in (Priority.MEDIUM, Priority.HIGH)
    assert r.breakdown.days_until_stockout is None


def test_randomized_invariants():
    rnd = random.Random(20260628)
    for _ in range(300):
        prods = []
        for k in range(rnd.randint(1, 12)):
            mult = rnd.choice([1, 1, 5, 12])
            prods.append(ProductContext(
                product_id=k, name=f"P{k}", unit="u",
                current_stock=rnd.choice([0, rnd.uniform(0, 500)]),
                min_stock_level=rnd.choice([0, rnd.uniform(0, 50)]),
                avg_daily_sales=rnd.choice([0, rnd.uniform(0, 40)]),
                history_days=rnd.randint(0, 120),
                forecast_daily_demand=rnd.choice([None, rnd.uniform(0, 60)]),
                incoming_quantity=rnd.choice([0, rnd.uniform(0, 300)]),
                incoming_eta_days=rnd.choice([None, rnd.uniform(0, 15)]),
                lead_time_days=rnd.uniform(0, 14),
                supplier_reliability=rnd.choice([None, rnd.random()]),
                unit_cost=rnd.uniform(1, 500),
                order_multiple=mult,
                min_order_quantity=rnd.choice([0, mult * rnd.randint(1, 5)]),
                price_change_pct=rnd.choice([None, rnd.uniform(-50, 80)]),
                price_trend_is_forecast=rnd.random() < 0.5,
                seasonal_uplift_pct=rnd.choice([None, rnd.uniform(-50, 150)]),
                shelf_life_days=rnd.choice([None, rnd.uniform(1, 90)]),
                nearest_expiry_days=rnd.choice([None, rnd.uniform(0, 30)]),
                max_storage_quantity=rnd.choice([None, rnd.uniform(10, 800)]),
            ))
        budget = rnd.choice([None, 0.0, rnd.uniform(100, 80000)])
        res = run(prods, available_budget=budget)
        spent = 0.0
        for it, in [(i,) for i in res.items]:
            p = next(x for x in prods if x.product_id == it.product_id)
            c = it.components
            for v in (c.stockout_risk, c.demand_risk, c.price_risk, c.supplier_risk,
                      c.expiry_risk, c.budget_pressure, c.storage_pressure):
                assert 0.0 <= v <= 1.0
            assert 0.0 <= it.raps <= 100.0
            assert it.recommended_quantity >= 0
            q = it.recommended_quantity
            assert abs(q / p.order_multiple - round(q / p.order_multiple)) < 1e-6
            if q > 0:
                assert q >= p.min_order_quantity - 1e-9
            if p.max_storage_quantity is not None and q > 0:
                assert p.current_stock + p.incoming_quantity + q <= p.max_storage_quantity + 1e-6
            assert it.estimated_cost == pytest.approx(q * p.unit_cost, abs=0.01)
            assert it.reasons and it.uncertainty
            spent += it.estimated_cost
        if budget is not None:
            assert spent <= budget + 0.05
        assert res.orders_placed == 0
