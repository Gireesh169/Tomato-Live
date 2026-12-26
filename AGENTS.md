# AGENTS.md — Tomato Live Engineering Guide

Guidance for coding agents and engineers working in the **Tomato Live** repository.

## Project Overview

- **Stack:** Java 21, Spring Boot 3.5.16, Maven, PostgreSQL 17 + PostGIS 3.5, Flyway (`V1`–`V8`), Redis 7, RabbitMQ 4, Spring Security + JWT (JJWT `0.13.0`), Springdoc OpenAPI (`/docs`), Micrometer + Prometheus + OpenTelemetry, Python FastAPI AI support service (`ai-support-service/`).
- **Architecture:** Modular monolith with separate `api` (`SPRING_PROFILES_ACTIVE=prod,api`) and `worker` (`SPRING_PROFILES_ACTIVE=prod,worker`) execution profiles.

## Non-Negotiable Rules

1. **No H2 or in-memory production databases.** Real PostgreSQL 17 + PostGIS, Redis 7, and RabbitMQ 4 only.
2. **Hibernate `ddl-auto: validate` only.** Never use `create` or `update`; all schema changes go through new sequential Flyway migrations (`V9__*.sql`, etc.). Never modify applied migrations.
3. **Zero committed secrets.** Load `DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_PASSWORD`, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, `GRAFANA_ADMIN_PASSWORD`, and `LLM_API_KEY` from environment variables (or gitignored `.env` locally).
4. **Preserve exact API contracts:**
   - `POST /api/orders` (`Idempotency-Key` header)
   - `POST /api/orders/{id}/status`
   - `GET /api/orders/{id}`
   - `GET /api/orders/{id}/track` (SSE, `Last-Event-ID`)
   - `POST /api/riders/{id}/location`
   - `GET /api/riders/{id}/offers` → `{"offers":[{"offer_id":"...","order_id":"..."}]}`
   - `POST /api/riders/{id}/offers/{offerId}/accept`
   - `POST /api/payments/webhook` (`X-Signature: t=<unix>,v1=<hex_hmac_sha256>`)
   - `POST /api/support/ask`
   - `POST /api/eval/actors` (gated by `EVAL_ACTORS_ENABLED=false` default; never enabled in production)
5. **Never fabricate business data, payments, coordinates, ETAs, or AI delay reasons.**
6. **Keep business logic out of controllers.** Use constructor injection, DTOs, and `GlobalExceptionHandler` with the standard 6-field `ApiErrorResponse` (`timestamp`, `status`, `code`, `message`, `path`, `traceId`).
7. **Always verify with real execution.** Never claim Docker/Testcontainers/external integrations pass unless actually executed.

## Local Mac Commands

Always set `JAVA_HOME` to JDK 21 (because `/opt/anaconda3/bin/mvn` defaults to Java 11):

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home

# Compile and run non-Docker unit/MockMvc/concurrency tests
mvn -B test -Dtest=EvalActorsWebTest,EvalActorsDisabledWebTest,OfferControllerWebTest,EvaluationControllerWebTest,ApiValidationWebTest,OrderStateMachineTest,OrderIdempotencyTest,SupportModuleTest,SupportControllerWebTest,EtaServiceTest,OrderTrackingServiceTest,OrderTrackingWebTest,DispatchEngineConcurrencyTest,DispatchIntelligenceTest,RiderLocationServiceTest,RiderLocationWebTest,WebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookWebTest,JwtServiceTest,AuthServiceTest,AuthSecurityWebTest

# Python AI support service grounding check
python3 -m unittest discover -s ai-support-service/tests -v

# Infrastructure & monitoring (requires Docker daemon)
docker compose up -d
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d

# Testcontainers integration tests (requires Docker daemon)
mvn -B test -Dtest=PostgresSchemaTestcontainersTest,DispatchEngineTestcontainersIT,TomatoLiveApplicationTests
```

## Key Docs

- [README.md](README.md) — Setup, endpoints, and ER diagram
- [docs/api-contract-audit.md](docs/api-contract-audit.md) — Mandatory API contract audit
- [docs/support-tool-contracts.md](docs/support-tool-contracts.md) — AI support tool contracts
- [docs/testing-and-load-test.md](docs/testing-and-load-test.md) — Test matrix & load-test guide
- [docs/deployment.md](docs/deployment.md) — Production deployment, migrations, backup & recovery
