# Environment variables (extracted from source)

Names come from `.env*` files, `${...}` placeholders in Spring config, `os.getenv`, `import.meta.env`/`process.env` and `System.getenv`. Defaults are shown only when visible in code/example files and the name is not secret-like. Real values are never printed.

| Variable | Default (if visible) | Found in |
|---|---|---|
| `AI_SERVICE_API_KEY` | - | backend/src/main/resources/application.properties |
| `AI_SERVICE_URL` | - | backend/src/main/resources/application.properties |
| `API_KEY` | - | ai-service/.env.example |
| `APP_ENV` | `development` | ai-service/.env.example |
| `APP_NAME` | `ai-service` | ai-service/.env.example |
| `APP_VERSION` | `0.1.0` | ai-service/.env.example |
| `DB_PASSWORD` | - | backend/src/main/resources/application.properties |
| `DB_URL` | `jdbc:mysql://localhost:3306/smartstock?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true` | backend/src/main/resources/application.properties |
| `DB_USERNAME` | - | backend/src/main/resources/application.properties |
| `LOG_LEVEL` | `INFO` | ai-service/.env.example |
| `SERVER_PORT` | `8080` | backend/src/main/resources/application.properties |
| `SESSION_COOKIE_SECURE` | `false` | backend/src/main/resources/application.properties |
| `VITE_API_BASE_URL` | - | frontend/.env.example |
| `VITE_CURRENCY` | `INR` | frontend/.env.example |
| `VITE_STORE_ID` | - | frontend/.env.example |
| `VITE_STORE_ROLE` | `OWNER` | frontend/.env.example |
