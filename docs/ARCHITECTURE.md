# Architecture (components and links DETECTED in the repo)

A link is drawn only when a matching string was found in source; the evidence is listed below. A missing link means 'not detected', not 'does not exist'.

```mermaid
flowchart LR
  Frontend["Frontend<br/>frontend"]
  Backend["Backend<br/>backend"]
  AIService["AIService<br/>ai-service"]
  MySQL[("MySQL<br/>7 SQL file(s)")]
  Frontend --> Backend
  Backend --> MySQL
```

## Evidence

- Frontend -> Backend: frontend/.env.example: VITE_API_BASE_URL
- Backend -> AIService: not detected
- Backend -> MySQL: backend/src/main/resources/application.properties: jdbc:mysql://localhost:3306/smartstock?connectionTimeZone=UT
- AIService -> MySQL: not detected
