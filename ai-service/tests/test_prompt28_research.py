import numpy as np

from app.research.datasets import load_real_csv, synthetic_scenario
from app.research.run_experiments import run_scenario, write_outputs
from app.research.simulator import SalesRateLeadTime


def test_synthetic_scenarios_are_reproducible_and_marked_assumptions():
    first = synthetic_scenario("stable", n_skus=2, days=60, seed=7)
    second = synthetic_scenario("stable", n_skus=2, days=60, seed=7)

    assert first.provenance == "SYNTHETIC"
    assert first.assumptions["unit_cost"] == "uniform 20-200"
    assert first.demand.keys() == second.demand.keys()
    for sku in first.demand:
        np.testing.assert_array_equal(first.demand[sku], second.demand[sku])


def test_real_csv_aggregation_and_zero_filling(tmp_path):
    csv_path = tmp_path / "sales.csv"
    csv_path.write_text(
        "day,sku,quantity,cost,price\n"
        "2026-01-01,A,2,4,8\n"
        "2026-01-03,A,3,4,8\n",
        encoding="utf-8",
    )

    scenario = load_real_csv(
        str(csv_path),
        "day",
        "sku",
        "quantity",
        cost_col="cost",
        price_col="price",
        min_days=3,
    )

    assert scenario.provenance == "REAL"
    np.testing.assert_array_equal(scenario.demand["A"], [2, 0, 3])
    assert scenario.params["A"].unit_cost == 4
    assert scenario.params["A"].unit_price == 8


def test_policy_experiment_writes_results_and_marks_capi_not_run(tmp_path):
    scenario = synthetic_scenario("stable", n_skus=1, days=60, seed=7)

    rows = run_scenario(scenario, seed=7, capi_fn=None, warmup=14)
    write_outputs(rows, {scenario.name: scenario}, False, tmp_path, seeds=1)

    assert {row["policy"] for row in rows} == {
        "A_fixed_threshold",
        "B_sales_rate_lead_time",
    }
    assert (tmp_path / "results_raw.csv").is_file()
    summary = (tmp_path / "summary.md").read_text(encoding="utf-8")
    assert "Policy C (CAPI) NOT RUN" in summary
    assert "SYNTHETIC" in summary


def test_sales_rate_policy_produces_a_finite_order_quantity():
    scenario = synthetic_scenario("stable", n_skus=1, days=40, seed=2)
    sku = next(iter(scenario.params))
    policy = SalesRateLeadTime()
    demand = scenario.demand[sku]
    policy.reset(demand[:14], scenario.params[sku])

    quantity = policy.decide(
        14,
        demand[:15],
        on_hand=0,
        on_order=0,
        p=scenario.params[sku],
        expiring=0,
    )

    assert np.isfinite(quantity)
    assert quantity >= 0
