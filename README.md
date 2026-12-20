# CineGraph

LSMSD project (University of Pisa): Spring Boot backend, React frontend, MongoDB replica set and Neo4j.
Project rules and structure: see [AGENTS.md](AGENTS.md).

## Quick start (dev)

One-time: add `127.0.0.1 mongo1 mongo2 mongo3` to your hosts file (see `deploy/local/README.md`).

```bash
# 1. Databases
cd deploy/local && docker compose up -d

# 2. Backend (http://localhost:8080, Swagger: /swagger-ui.html)
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# 3. Frontend (http://localhost:5173)
cd frontend && npm install && npm run dev
```
