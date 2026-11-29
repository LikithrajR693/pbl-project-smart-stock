# Prompt 28 - procurement policy comparison

Seeds per scenario: 5. Cells are mean ± sd over seeds. Lower is better except inventory_turnover (higher = capital works harder).

> **Policy C (CAPI) NOT RUN** - no CAPI engine was supplied via `--capi`. Only A and B are shown.

## synthetic_stable  [SYNTHETIC]
Source: generated, seeds 0..4 (regenerated per seed)  |  SKUs: 20

Assumptions: demand_model=Poisson around a per-SKU mean (see kind); base_level=lognormal, median 12 units/day (4 for perishable); unit_cost=uniform 20-200; markup=uniform 1.10-1.35; planned_lead_time_days=3.0 +/- 0.5; actual_lead_time_days=same as planned; shelf_life_days=none; holding_rate_annual=0.2; order_fixed_cost=5.0

| policy | wape | bias | lost_sales_rate | stockout_day_rate | procurement_cost | orders | holding_cost | wastage_rate | wastage_cost | avg_inventory_value | inventory_turnover | lost_margin |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A_fixed_threshold | n/a | n/a | 0.000 ± 0.000 | 0.000 ± 0.000 | 11,538,564.860 ± 1,387,244.071 | 486.800 ± 3.114 | 68,770.138 ± 7,852.440 | 0.000 ± 0.000 | 0.000 ± 0.000 | 372,419.887 ± 42,524.340 | 33.114 ± 0.518 | 11.876 ± 26.555 |
| B_sales_rate_lead_time | 0.212 ± 0.019 | 0.000 ± 0.001 | 0.006 ± 0.001 | 0.018 ± 0.002 | 11,157,625.329 ± 1,306,778.209 | 4,139.200 ± 43.654 | 12,248.747 ± 1,357.235 | 0.000 ± 0.000 | 0.000 ± 0.000 | 66,332.233 ± 7,350.011 | 184.621 ± 3.443 | 16,808.846 ± 3,304.236 |

## synthetic_seasonal_trend  [SYNTHETIC]
Source: generated, seeds 0..4 (regenerated per seed)  |  SKUs: 20

Assumptions: demand_model=Poisson around a per-SKU mean (see kind); base_level=lognormal, median 12 units/day (4 for perishable); unit_cost=uniform 20-200; markup=uniform 1.10-1.35; planned_lead_time_days=3.0 +/- 0.5; actual_lead_time_days=same as planned; shelf_life_days=none; holding_rate_annual=0.2; order_fixed_cost=5.0

| policy | wape | bias | lost_sales_rate | stockout_day_rate | procurement_cost | orders | holding_cost | wastage_rate | wastage_cost | avg_inventory_value | inventory_turnover | lost_margin |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A_fixed_threshold | n/a | n/a | 0.003 ± 0.002 | 0.005 ± 0.003 | 14,697,102.098 ± 1,612,029.361 | 553.200 ± 45.296 | 80,610.914 ± 7,440.726 | 0.000 ± 0.000 | 0.000 ± 0.000 | 436,542.783 ± 40,294.733 | 36.056 ± 2.591 | 12,647.297 ± 7,427.216 |
| B_sales_rate_lead_time | 0.211 ± 0.008 | -0.005 ± 0.003 | 0.008 ± 0.001 | 0.020 ± 0.002 | 14,299,340.495 ± 1,616,588.714 | 4,181.000 ± 57.337 | 15,360.368 ± 1,656.502 | 0.000 ± 0.000 | 0.000 ± 0.000 | 83,183.001 ± 8,970.669 | 188.225 ± 1.495 | 26,004.505 ± 3,191.895 |

## synthetic_promo_spikes  [SYNTHETIC]
Source: generated, seeds 0..4 (regenerated per seed)  |  SKUs: 20

Assumptions: demand_model=Poisson around a per-SKU mean (see kind); base_level=lognormal, median 12 units/day (4 for perishable); unit_cost=uniform 20-200; markup=uniform 1.10-1.35; planned_lead_time_days=3.0 +/- 0.5; actual_lead_time_days=same as planned; shelf_life_days=none; holding_rate_annual=0.2; order_fixed_cost=5.0

| policy | wape | bias | lost_sales_rate | stockout_day_rate | procurement_cost | orders | holding_cost | wastage_rate | wastage_cost | avg_inventory_value | inventory_turnover | lost_margin |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A_fixed_threshold | n/a | n/a | 0.015 ± 0.006 | 0.007 ± 0.001 | 13,452,747.442 ± 917,277.763 | 493.600 ± 22.468 | 82,634.257 ± 7,612.397 | 0.000 ± 0.000 | 0.000 ± 0.000 | 447,500.059 ± 41,224.406 | 32.247 ± 2.638 | 43,271.902 ± 18,832.860 |
| B_sales_rate_lead_time | 0.382 ± 0.010 | -0.002 ± 0.003 | 0.086 ± 0.006 | 0.056 ± 0.003 | 12,165,432.902 ± 842,794.792 | 3,708.600 ± 28.824 | 20,606.653 ± 1,562.356 | 0.000 ± 0.000 | 0.000 ± 0.000 | 111,593.890 ± 8,460.829 | 119.814 ± 5.649 | 247,095.131 ± 24,952.439 |

## synthetic_intermittent  [SYNTHETIC]
Source: generated, seeds 0..4 (regenerated per seed)  |  SKUs: 20

Assumptions: demand_model=Poisson around a per-SKU mean (see kind); base_level=lognormal, median 12 units/day (4 for perishable); unit_cost=uniform 20-200; markup=uniform 1.10-1.35; planned_lead_time_days=3.0 +/- 0.5; actual_lead_time_days=same as planned; shelf_life_days=none; holding_rate_annual=0.2; order_fixed_cost=5.0

| policy | wape | bias | lost_sales_rate | stockout_day_rate | procurement_cost | orders | holding_cost | wastage_rate | wastage_cost | avg_inventory_value | inventory_turnover | lost_margin |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A_fixed_threshold | n/a | n/a | 0.052 ± 0.011 | 0.021 ± 0.003 | 1,132,681.480 ± 162,980.476 | 509.000 ± 36.932 | 7,359.536 ± 1,311.507 | 0.000 ± 0.000 | 0.000 ± 0.000 | 39,855.057 ± 7,102.376 | 30.462 ± 2.764 | 13,264.063 ± 4,868.088 |
| B_sales_rate_lead_time | 1.517 ± 0.013 | 0.000 ± 0.005 | 0.071 ± 0.004 | 0.029 ± 0.002 | 1,098,136.255 ± 155,264.170 | 1,385.400 ± 14.926 | 4,840.916 ± 731.305 | 0.000 ± 0.000 | 0.000 ± 0.000 | 26,215.645 ± 3,960.333 | 45.084 ± 0.787 | 19,328.064 ± 4,453.958 |

## synthetic_supplier_delay  [SYNTHETIC]
Source: generated, seeds 0..4 (regenerated per seed)  |  SKUs: 20

Assumptions: demand_model=Poisson around a per-SKU mean (see kind); base_level=lognormal, median 12 units/day (4 for perishable); unit_cost=uniform 20-200; markup=uniform 1.10-1.35; planned_lead_time_days=3.0 +/- 0.5; actual_lead_time_days=5.0 +/- 2.0; shelf_life_days=none; holding_rate_annual=0.2; order_fixed_cost=5.0

| policy | wape | bias | lost_sales_rate | stockout_day_rate | procurement_cost | orders | holding_cost | wastage_rate | wastage_cost | avg_inventory_value | inventory_turnover | lost_margin |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A_fixed_threshold | n/a | n/a | 0.010 ± 0.003 | 0.014 ± 0.003 | 11,439,453.908 ± 1,339,049.591 | 482.000 ± 2.000 | 56,586.072 ± 6,486.107 | 0.000 ± 0.000 | 0.000 ± 0.000 | 306,437.926 ± 35,125.058 | 39.852 ± 0.418 | 23,600.182 ± 11,382.866 |
| B_sales_rate_lead_time | 0.212 ± 0.019 | 0.000 ± 0.001 | 0.204 ± 0.008 | 0.276 ± 0.010 | 8,896,502.948 ± 1,016,746.457 | 3,400.000 ± 27.395 | 6,244.762 ± 678.606 | 0.000 ± 0.000 | 0.000 ± 0.000 | 33,818.072 ± 3,674.946 | 289.891 ± 5.673 | 516,920.276 ± 71,137.138 |

## synthetic_perishable  [SYNTHETIC]
Source: generated, seeds 0..4 (regenerated per seed)  |  SKUs: 20

Assumptions: demand_model=Poisson around a per-SKU mean (see kind); base_level=lognormal, median 12 units/day (4 for perishable); unit_cost=uniform 20-200; markup=uniform 1.10-1.35; planned_lead_time_days=2.0 +/- 0.5; actual_lead_time_days=same as planned; shelf_life_days=5; holding_rate_annual=0.2; order_fixed_cost=5.0

| policy | wape | bias | lost_sales_rate | stockout_day_rate | procurement_cost | orders | holding_cost | wastage_rate | wastage_cost | avg_inventory_value | inventory_turnover | lost_margin |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A_fixed_threshold | n/a | n/a | 0.277 ± 0.004 | 0.259 ± 0.004 | 6,224,871.149 ± 1,174,140.393 | 982.400 ± 3.782 | 13,486.043 ± 2,568.625 | 0.645 ± 0.011 | 3,989,555.778 ± 758,518.785 | 73,032.724 ± 13,910.211 | 32.698 ± 1.269 | 190,712.084 ± 44,830.974 |
| B_sales_rate_lead_time | 0.365 ± 0.024 | 0.000 ± 0.001 | 0.018 ± 0.002 | 0.029 ± 0.002 | 3,110,256.477 ± 574,432.587 | 3,770.400 ± 42.916 | 3,629.400 ± 625.784 | 0.042 ± 0.006 | 137,148.583 ± 19,022.022 | 19,654.762 ± 3,388.891 | 164.889 ± 4.054 | 12,478.428 ± 2,379.755 |

Notes: wape/bias are n/a for A (no forecaster). Procurement cost = purchase spend + fixed order cost. Holding cost = on-hand x unit cost x annual rate / 365. Differences are single-simulator results, not significance tests.
