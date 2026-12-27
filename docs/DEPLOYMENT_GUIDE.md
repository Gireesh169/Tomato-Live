# Tomato Live — Deployment Guide

Reproducible deployment instructions for **Local Development**, **Testing**, **Staging**, and **Production**.

> [!IMPORTANT]
> **Payment safety rule:** Do **not** enable real customer charging until a live payment gateway adapter is implemented and verified. Ordinary production and staging keep payment simulation disabled. For a separate no-charge demo deployment only, set `APP_DEMO_MODE=true`, `PAYMENT_PROVIDER_NAME=demo`, and `PAYMENT_DEV_SIMULATION_ENABLED=true` together. Keep this demo deployment isolated from real customers and use separate demo data/secrets. The demo adapter creates only pending references; the signed simulator is authenticated and only acts on the caller's own order. Never use `PAYMENT_PROVIDER_NAME=mock` in staging/production.

---

## 1. Environment Separation Matrix

| Environment | Spring Profiles | Flyway | Swagger `/docs` | `EVAL_ACTORS_ENABLED` | Logging |
| --- | --- | --- | --- | --- | --- |
| **Local Dev** | `api` / `worker` | `true` on API, `false` on worker | Enabled | `false` (toggle only for local eval) | Plaintext |
| **Testing** | `test` | `true` (real PG / Testcontainers) | N/A | `false` | `WARN` root / `INFO` app |
| **Staging** | `staging,api` / `staging,worker` | `true` on migration/API, `false` on worker | Enabled (toggleable) | `false` (allowed if explicitly set for QA) | Logstash JSON |
| **Production** | `prod,api` / `prod,worker` | `true` on migration/API, `false` on worker | **Disabled** | **Blocked (`false`)** by config + `ProductionConfigValidator` | Logstash JSON |

`ProductionConfigValidator` fails startup in `staging` and `prod` if `JWT_SECRET` (<32 chars or placeholder), `PAYMENT_WEBHOOK_SECRET` (<16 chars or placeholder), `DB_PASSWORD`, or `CORS_ALLOWED_ORIGINS` (blank or `*`) are invalid, or if `EVAL_ACTORS_ENABLED=true` in `prod`.

---

## 2. Required Environment Variables

Copy templates and populate secrets via your secrets manager (never commit `.env`):
- Backend: [.env.example](file:///Users/apple/Documents/3@year/projects/Tomato_project/.env.example)
- AI Service: [ai-support-service/.env.example](file:///Users/apple/Documents/3@year/projects/Tomato_project/ai-support-service/.env.example)
- Frontend: [frontend/.env.example](file:///Users/apple/Documents/3@year/projects/Tomato_project/frontend/.env.example)

Generate strong secrets:
```bash
openssl rand -base64 48   # JWT_SECRET
openssl rand -hex 32      # PAYMENT_WEBHOOK_SECRET & AI_SUPPORT_INTERNAL_TOKEN
```

Critical production variables:
- `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`
- `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`
- `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, `RABBITMQ_VHOST`
- `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, `CORS_ALLOWED_ORIGINS`
- `AI_SUPPORT_SERVICE_URL`, `AI_SUPPORT_INTERNAL_TOKEN`
- `OPENAI_API_KEY`, `LLM_PROVIDER=openai`, `OPENAI_MODEL=gpt-4.1-mini` *(only in AI service)*
- `ROUTING_PROVIDER_BASE_URL` *(optional; leave blank for explicit `UNAVAILABLE` ETA)*
- `VITE_API_BASE_URL` *(build-time frontend variable — **never** put secrets in `VITE_*`)*

---

## 3. Startup Order (Staging & Production)

1. **Provision & verify stateful services:** PostgreSQL 17, Redis 7 (password + AOF), RabbitMQ 4 (durable vhost + non-guest credentials).
2. **Pre-deployment DB backup:** Take a snapshot / `pg_dump -Fc` (see [BACKUP_AND_RECOVERY.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/BACKUP_AND_RECOVERY.md)).
3. **Start API & apply Flyway migrations once:**
   - Launch `api` replica (`SPRING_PROFILES_ACTIVE=prod,api`, `FLYWAY_ENABLED=true`).
   - Wait until `GET http://<internal>:9090/actuator/health/readiness` returns `200 {"status":"UP"}`.
   - Flyway applies `V2`–`V11` with `validate-on-migrate=true` and `baseline-on-migrate=false`; Hibernate validates schema (`ddl-auto=validate`).
4. **Start AI Support Service:**
   - Launch `ai-support-service` container on port `8001` (internal network only).
   - Verify `GET http://<internal>:8001/health` returns `{"status":"ok",...}`.
5. **Start Dispatch Worker(s):**
   - Launch `worker` replicas (`SPRING_PROFILES_ACTIVE=prod,worker`, `WORKER_FLYWAY_ENABLED=false`).
   - Verify `GET http://<internal>:9090/actuator/health/readiness` returns `200 {"status":"UP"}`.
6. **Deploy Frontend & HTTPS Ingress:**
   - Build React SPA with `VITE_API_BASE_URL=https://api.<your-domain>` and serve via `frontend/Dockerfile` (or static CDN).
   - Terminate TLS 1.2/1.3 at the reverse proxy/load balancer; route `/api/**` to API `:8080`, all other routes to frontend.
   - Do **not** expose `:5432`, `:6379`, `:5672`, `:9090`, or `:8001` publicly.
7. **Post-deploy smoke check:** Verify HTTPS API `/actuator/health`, unauthenticated `401` on `/api/orders/...`, login/JWT flow, CORS headers from the frontend origin, and Prometheus scraping.

---

## 4. Docker Build Commands (Requires Docker Host)

```bash
# Backend (single image used for both prod,api and prod,worker)
docker build -t tomato-live-backend:latest .

# Python AI Support Service
docker build -t tomato-live-ai:latest ai-support-service

# React Frontend (unprivileged nginx)
docker build --build-arg VITE_API_BASE_URL=https://api.example.com -t tomato-live-frontend:latest frontend
```

Optional monitoring overlay (local/dev compose host):
```bash
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d
```

---

## 5. Graceful Shutdown

- Spring Boot sets `server.shutdown: graceful` with `spring.lifecycle.timeout-per-shutdown-phase: 30s`.
- Stop workers/API with `SIGTERM` (never `SIGKILL` during normal rollouts) so in-flight HTTP requests complete, RabbitMQ consumers cancel cleanly, and `RiderLocationHistoryWriter` flushes buffered GPS pings to PostgreSQL in `@PreDestroy`.

---

## 6. Local Development Without Docker

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home

# Terminal 1 — API (port 8080)
mvn spring-boot:run -Dspring-boot.run.profiles=api

# Terminal 2 — Dispatch Worker (port 8081)
mvn spring-boot:run -Dspring-boot.run.profiles=worker

# Terminal 3 — AI Support Service (port 8000 or 8001)
ai-support-service/venv/bin/uvicorn app.main:app --app-dir ai-support-service --port 8000

# Terminal 4 — React Frontend (port 5173)
npm --prefix frontend run dev
```

---

## 7. CI/CD Pipeline

[.github/workflows/ci-cd.yml](file:///Users/apple/Documents/3@year/projects/Tomato_project/.github/workflows/ci-cd.yml) runs on PRs and pushes to `main`:
- **Least-privilege permissions:** `contents: read` by default; `security-events: write` only on `security-scan`; `packages: write` only on `docker-build`.
- **Jobs:** `backend-test` (unit/MockMvc/concurrency + JAR artifact), `frontend-test` (Vitest + Vite build + dist artifact), `python-ai-test` (deps + `py_compile` + `pytest`), `testcontainers-it` (real PG/Redis/RabbitMQ in Docker), `security-scan` (Gitleaks + Trivy FS), `docker-build` (builds all 3 images + Trivy image scan; GHCR push gated behind `vars.PUBLISH_IMAGES == 'true'` on `main`).
