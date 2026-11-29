# Research Methodology - Procurement Policy Comparison

This document describes only what the code in `ai-service/app/research/` actually does.
The recorded synthetic experiment output is in `ai-service/reports/research/prompt28/summary.md`
and `results_raw.csv`. Re-run `python -m app.research.run_experiments` from `ai-service/` to regenerate
results with the desired parameters.

## 1. Question
Does the proposed CAPI procurement framework (policy C) improve on two baselines on
forecasting error, stockout rate, procurement cost, holding cost, wastage and
working-capital utilization?

## 2. Policies compared
| ID | Policy | Implementation |
|----|--------|----------------|
| A | Fixed minimum-stock threshold | `FixedThreshold`: order a fixed quantity when (on-hand + on-order) <= a minimum. Minimum = 7 days and quantity = 14 days of the warm-up average demand, set once and never updated. No forecaster. |
| B | Sales-rate + supplier-lead-time | `SalesRateLeadTime`: 28-day trailing mean/sd of sales; reorder point = rate x L + z x sigma_L (z = 1.65); order up to rate x (L + 1) + z x sigma_L. L and its sd are the planner's estimates. |
| C | CAPI framework | `CapiAdapter` only calls the project's real CAPI engine through a callable. The harness contains no CAPI logic. **If no engine is supplied, C is reported "NOT RUN".** |

## 3. Simulation model
- Daily steps per SKU. Order of events: arrivals, expiry, sales (FIFO), holding cost, policy decision, order placement.
- An order placed on day t arrives at the start of day t + realised lead time (minimum 1 day).
- Unmet demand is lost (no backorders).
- The first 28 days are warm-up (policies see them, they are not scored). Initial stock = (planned lead time + 7) days of warm-up demand.
- Perishables: each received batch expires `shelf_life_days` after arrival; expired units count as wastage.
- **Common random numbers:** realised lead times are pre-drawn per SKU and seed, so every policy faces identical demand and identical lead-time draws.

## 4. Metrics (all computed after warm-up)
| Criterion | Definition |
|-----------|------------|
| Forecasting error | WAPE = sum abs(forecast - actual) / sum actual, one-step-ahead daily; bias = sum (forecast - actual) / sum actual. Not applicable to A. |
| Stockout rate | lost-sales rate = unmet units / demand units; stockout-day rate = SKU-days with unmet demand / SKU-days. |
| Procurement cost | purchase spend + fixed cost per order (also reports order count). |
| Holding cost | on-hand units x unit cost x annual holding rate / 365, summed over days. |
| Wastage | expired units / received units, and expired units x unit cost. |
| Working capital | average inventory value (at cost) and annualised inventory turnover = COGS / average inventory value, scaled to a year. |

Also reported for context: lost margin = unmet units x (price - cost).
Ratios are computed from sums across SKUs, so they are volume-weighted.

## 5. Datasets and labelling
- **SYNTHETIC** scenarios (stable, seasonal_trend, promo_spikes, intermittent, supplier_delay, perishable) are generated with a fixed seed. Every parameter is an assumption and is printed in `summary.md`. Demand is Poisson around a per-SKU mean; the generator was not calibrated to any real shop.
- **REAL** data: loaded only from a CSV the user supplies (`--real-csv`). No dataset is bundled or downloaded. Quantities in the CSV become daily demand. Unit cost, price, lead time, shelf life, holding rate and order cost are **assumed** unless the CSV provides cost/price, and each assumed field is listed in the output.
- Synthetic and real results must never be pooled or presented as the same kind of evidence.

## 6. Replication
Synthetic scenarios are regenerated per seed (seeds 0..N-1), and results are reported as mean +/- sample sd over seeds. For real data the demand is fixed and only lead-time draws vary by seed.

## 7. Limitations of this design
- Single simulator; differences are descriptive, no significance tests or confidence intervals beyond the sd across seeds.
- Policy parameters for A and B (7/14 days, 28-day window, z = 1.65) are defaults, not tuned per scenario. A different tuning could change the ranking.
- Recorded sales are not true demand (stockout censoring); zero-filled gaps assume the item was available.
- Single-echelon, per-SKU independent decisions: no budget cap, supplier price changes, minimum order quantities, or substitution.
- Synthetic demand has no cross-SKU correlation, price effects or real promotion calendar.
- Cost, lead-time and holding-rate values are assumptions, so absolute cost figures are not forecasts of real shop savings.
- Policy C can only be evaluated once the CAPI engine (Prompt 20) exists and is passed in via `--capi`.
