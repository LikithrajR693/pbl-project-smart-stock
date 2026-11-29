# Prompt 27 and 28 validation

## Prompt 27

- AI service pytest suite: **13 passed**. This includes the actual `SalesPoint.day` contract, legacy `.date`
  compatibility, and API-key enforcement on both direct business endpoints.
- Original Python logic harness: **28 passed, 0 failed, 0 skipped**, including ARIMA and the 30,000-case
  stockout invariant fuzz test.
- Java shop logic harness: **11 passed, 0 failed**, compiled with `-Xlint:all`.
- Java/Python alert comparison: **20,000 generated cases, 0 disagreements** under the harness's documented
  expected-priority mapping.
- These are unit/logic and in-memory integration checks. They do **not** validate the Spring application,
  database SQL, authentication controllers, or a deployed end-to-end flow.

Run Python checks from `ai-service/`:

```powershell
python -m pytest -q
python ..\c27\test_contract.py
python ..\c27\test_ai_logic.py
```

For the Java and cross-language checks, compile the small Java launcher into a temporary directory, then run it
from the project root:

```powershell
javac -d $env:TEMP\smartstock-c27-launcher c27\Compile.java
java -cp $env:TEMP\smartstock-c27-launcher Compile . $env:TEMP\smartstock-c27-classes $env:TEMP\java_alert_cases.csv
Push-Location ai-service
python ..\c27\test_cross_language.py $env:TEMP\java_alert_cases.csv
Pop-Location
```

The Java launcher compiles only the four pure-Java classes used by the harness. Its database is an in-memory test
double; the generated CSV is temporary test data, not production data.

## Prompt 28

- Research pytest coverage: reproducible synthetic inputs, CSV aggregation/zero-fill, policy outputs, and the
  explicit CAPI-not-run behavior.
- A recorded synthetic run is in `../ai-service/reports/research/prompt28/`: **6 scenarios × 5 seeds × 20 SKUs**,
  365 days, policies A and B only (**60 rows**). All scenarios are labeled SYNTHETIC and list their assumptions.
- Policy C (CAPI) was **not run** because no real CAPI callable was supplied. The simulator contains an adapter,
  not a CAPI implementation. No real sales data was bundled or downloaded.
- Results are deterministic simulator comparisons, not statistical significance tests or business forecasts.

## Not validated here

- Full Spring/DB HTTP end-to-end flows and SQL migrations (no running application/database integration).
- Frontend build or tests (Node.js/npm unavailable).
- Real transaction CSV analysis using user data; the loader is covered only by a small synthetic CSV fixture.
- CAPI policy C.

`REPORT.md` is the original historical report supplied with c27. Its environment-specific claims predate this
run; use this file for current validation evidence.
