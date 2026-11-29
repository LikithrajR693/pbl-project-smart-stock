# Feature status (inventory from code; NOT a verification)

'Present in code' means the file/route/table exists. It does **not** mean it works. Fill the 'Verified by you' column after running each check.

| Area | Present in code | Verified by you |
|---|---|---|
| Frontend (React) | yes: frontend | |
| Spring Boot backend | yes: backend (0 endpoints) | |
| FastAPI AI service | yes: ai-service (4 endpoints) | |
| MySQL schema | 19 tables in 7 SQL file(s) | |
| Automated tests | 4 test file(s) | |
| Research harness (Prompt 28) | yes: ai-service/app/research | |

## Deployment

**Not deployed.** This script does not deploy anything; no deployment has been verified.

## Unfinished-work markers (TODO / FIXME / NotImplemented / 'not implemented')

- 1 x frontend/src/pages/procurement/aiApi.ts
- 1 x ai-service/app/forecasting/router.py

## Manual verification checklist

- [ ] MySQL: apply SQL files in order, confirm tables exist
- [ ] Backend starts and connects to MySQL
- [ ] AI service starts; `/docs` loads; one forecast/price/CAPI call returns data
- [ ] Frontend starts and each page loads data from the backend
- [ ] One end-to-end flow: add product -> record sale -> see alert/recommendation
