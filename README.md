# SmartStock 2.0

AI-powered inventory and procurement decision support for small grocery and retail shops.

## Structure

| Folder | Purpose | Technology |
|---|---|---|
| `frontend/` | Web UI | React + TypeScript + Vite |
| `backend/` | REST API, business logic, MySQL access | Java 21 + Spring Boot |
| `ai-service/` | Forecasting and procurement intelligence | Python + FastAPI |
| `database/` | SQL schema and migration scripts | MySQL 8 |
| `documentation/` | Architecture, API docs, research notes | Markdown |

## Status

The current baseline includes MySQL migrations `001`–`005` and partial Spring
backend implementations for products, inventory, billing calculations,
purchasing, finance, and dashboard data. See `HANDOFF.md` for implementation
details and known gaps.

This is not yet a complete runnable application:

- The Spring Boot backend has not been compiled or run as an integrated app.
- Several authentication, service, and controller layers remain unfinished.
- The frontend and AI-service folders are placeholders in this snapshot.
- End-to-end behavior has not been verified.

Do not treat the presence of a module's DTOs or repository as evidence that its
API is complete. Configuration must be supplied through environment variables;
do not commit local secrets.
