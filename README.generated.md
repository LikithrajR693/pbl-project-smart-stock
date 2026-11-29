# SmartStock 2.0

AI-assisted inventory and procurement decision support for small grocery/retail shops (college PBL project). This README was generated from the repo contents; it lists only what was detected.

**Deployment status:** not deployed. Local demo only, and only after you verify the steps below.

## Components detected

- Frontend: `frontend`
- Backend: `backend`
- AI service: `ai-service`
- Database scripts: 7 SQL file(s)

## Local setup

### 1. Database (MySQL 8)
```bash
mysql -u <user> -p -e "CREATE DATABASE IF NOT EXISTS <db_name>;"
mysql -u <user> -p <db_name> < database/001_init_schema.sql
mysql -u <user> -p <db_name> < database/002_inventory_transactions.sql
mysql -u <user> -p <db_name> < database/003_billing_config.sql
mysql -u <user> -p <db_name> < database/004_suppliers_purchasing.sql
mysql -u <user> -p <db_name> < database/005_operating_expenses.sql
mysql -u <user> -p <db_name> < database/006_market_prices.sql
mysql -u <user> -p <db_name> < database/007_notifications.sql
```
Apply in the migration-number order shown; review schema dependencies before running against an existing database.

### 2. AI service
```bash
cd ai-service
python -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
```

### 3. Backend
```bash
cd backend
./mvnw spring-boot:run
```

### 4. Frontend
```bash
cd frontend
npm install
npm run dev
```
Available npm scripts: `dev`, `build`, `lint`, `preview`

## Documentation

- [API](docs/API.md)
- [Environment variables](docs/ENVIRONMENT.md)
- [ER diagram](docs/ER_DIAGRAM.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Feature status](docs/FEATURE_STATUS.md)
- [Testing report](docs/TESTING_REPORT.md)
- [Research methodology](docs/RESEARCH_METHODOLOGY.md)
- [Known limitations](docs/KNOWN_LIMITATIONS.md)

Regenerate repository docs with `python scripts/generate_docs.py`; use `--run-tests` to record available test command results.
