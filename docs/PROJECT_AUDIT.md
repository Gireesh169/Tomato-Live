# Tomato Live — Phase 1 Complete Project Audit

**Audit date:** 2026-12-25  
**Scope:** Strictly read-only audit + safe validation commands (no business code modified, no databases reset, no secrets printed).  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Eclipse Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Maven `3.9.9` (`apache-maven-3.9.9`), PostgreSQL `17.5` (`tomato_live`), Redis (`127.0.0.1:6379`), RabbitMQ `4.4.2` (`127.0.0.1:5672`), Node/npm installed globally, Python `3.15.3` (`ai-support-service/venv`).

---

## 1. Project Architecture

Modular monolith with two independently runnable Spring Boot execution profiles plus a separate Python FastAPI AI support service (no Docker required for local development):

```mermaid
flowchart LR
    Client["React Frontend (NOT YET PRESENT)"] -->|HTTP / SSE| API["Spring Boot API (profile: default / api, port 8080)"]
    API -->|Auth, Orders, Payments, Offers| PG[("PostgreSQL 17.5 (tomato_live, Flyway V2-V8)")]
    API -->|Live GPS, GEO, Heartbeats, SSE Pub/Sub| Redis[("Redis (127.0.0.1:6379)")]
    API -->|POST /v1/support/compose| AI["Python FastAPI AI Support (ai-support-service, port 8000)"]
    AI -->|Official OpenAI SDK (gpt-4.1-mini)| OpenAI["OpenAI API"]
    Worker["Spring Boot Dispatch Worker (profile: worker, port 8081)"] -->|Outbox Poll & Lock| PG
    Worker -->|Publish / Consume ORDER_READY| MQ["RabbitMQ 4.4.2 (127.0.0.1:5672)"]
    Worker -->|GEO Search| Redis
```

- **Root package:** `com.tomatolive` (note: not `com.tomato.live`).
- **API vs Worker isolation:** `application.yml` defaults `server.port: 8080` and `app.dispatch.worker-enabled: false`; `application-worker.yml` sets `server.port: 8081`, `app.dispatch.worker-enabled: true`, and `spring.flyway.enabled: false`.
- **Exception handling:** Centralized `GlobalExceptionHandler` returning the 6-field `ApiErrorResponse` (`timestamp`, `status`, `code`, `message`, `path`, `traceId`) plus `TraceIdFilter` and `AppException`.

---

## 2. Existing Folder Structure

```text
Tomato_project/
├── .env                          # Local secrets/config (gitignored; values never printed)
├── .env.example                  # Non-secret template
├── .github/workflows/ci-cd.yml   # GitHub Actions CI/CD workflow
├── .gitignore                    # Ignores target/, .env*, IDE/STS files
├── AGENTS.md                     # Engineering rules
├── Dockerfile / .dockerignore    # Optional container build
├── docker-compose*.yml           # Optional Compose & monitoring stack
├── monitoring/                   # Prometheus config + Grafana dashboard JSON
├── pom.xml                       # Java 21, Spring Boot 3.5.16, PostgreSQL, Redis, AMQP, Flyway
├── README.md                     # Native STS setup, ER diagram, verification docs
├── scripts/load_test_simulator.py
├── docs/
│   ├── PROJECT_AUDIT.md          # This report
│   ├── api-contract-audit.md     # Existing audit (stale on postgis & missing order endpoints)
│   ├── deployment.md
│   ├── support-tool-contracts.md
│   └── testing-and-load-test.md
├── ai-support-service/
│   ├── .env.example              # Scrubbed variable names only
│   ├── Dockerfile
│   ├── requirements.txt          # fastapi, uvicorn, openai, python-dotenv, httpx, pydantic, pytest
│   ├── app/                      # main.py, llm_provider.py, grounding.py, schemas.py
│   ├── tests/                    # test_grounding.py, test_openai_provider.py
│   └── venv/                     # Python 3.15.3 venv (openai package NOT installed yet)
└── src/
    ├── main/java/com/tomatolive/
    │   ├── TomatoLiveApplication.java
    │   ├── common/               # ApiErrorCode, ApiErrorResponse, GlobalExceptionHandler, TraceIdFilter, AppException
    │   ├── config/               # SecurityConfig, OpenApiConfig, RedisConfig, RabbitMqConfig, DevRabbitMqConnectivityConfig
    │   ├── health/               # Empty directory (PostgisHealthIndicator removed)
    │   └── modules/
    │       ├── auth/ (21 files)
    │       ├── customer/ (2 files)
    │       ├── dispatch/ (32 files)
    │       ├── evaluation/ (5 files)
    │       ├── order/ (7 files)
    │       ├── payment/ (18 files)
    │       ├── platform/ (7 files)
    │       ├── restaurant/ (4 files)
    │       ├── rider/ (19 files)
    │       ├── support/ (22 files)
    │       └── tracking/ (16 files)
    ├── main/resources/
    │   ├── application.yml, application-api.yml, application-worker.yml, application-prod.yml
    │   └── db/migration/         # V2__ through V8__ (7 migrations; V1__enable_postgis.sql removed)
    └── test/java/com/tomatolive/ # 26 test files (24 runnable without Docker + 2 Testcontainers)
```

- **React frontend directory:** **NONE FOUND.** Searching up to depth 5 across the repository returned zero `package.json`, `.jsx`, `.tsx`, or `index.html` files.

---

## 3. Infrastructure Configuration Status

| Service | Configuration | Live Status | Notes |
| --- | --- | --- | --- |
| **PostgreSQL 17.5** | `localhost:5432/tomato_live`, `ddl-auto: validate` | **UP & VERIFIED** | Flyway `V2`–`V8` applied (`success = t`). Schema validation passes for all JPA entities. |
| **PostGIS** | Removed (`V1` deleted; `DOUBLE PRECISION` lat/lng) | **NOT INSTALLED** | `/Library/PostgreSQL/17/share/postgresql/extension/` has no PostGIS control file. Currently replaced by `DOUBLE PRECISION` + range `CHECK` constraints in PostgreSQL and **Redis GEO** for spatial searches. |
| **Redis** | `localhost:6379`, empty password in local `.env` | **UP & VERIFIED** | `StringRedisTemplate` round-trip (write, read, verify, delete) passed in `LocalInfrastructureConnectivityTest`. |
| **RabbitMQ 4.4.2** | `localhost:5672`, dev `guest`/`guest` | **UP & VERIFIED** | Correlated publisher confirms & returns enabled in `application.yml`. Dev exchange `tomato.events` / queue `tomato.connection.test` publish/consume verified. |
| **Spring Boot API** | `default` / `api` profile, port `8080`, `worker-enabled: false`, Flyway `true` | **COMPILES & CONTEXT LOADS** | Previous `mvn spring-boot:run` hit `Port 8080 was already in use` from an external process. |
| **Dispatch Worker** | `worker` profile, port `8081`, `worker-enabled: true`, Flyway `false` | **COMPILES** | Separate port prevents conflict with API; not yet smoke-tested as a standalone running process. |
| **Python FastAPI** | `ai-support-service/`, `GET /health`, `POST /v1/support/compose` | **PARTIAL** | `TestClient` verified; `openai` SDK missing from `venv`; `AI_SUPPORT_SERVICE_URL` unset in root `.env`. |
| **React Frontend** | Missing | **NOT STARTED** | Node & npm are installed globally (`/usr/local/bin/node`, `/usr/local/bin/npm`), no project exists yet. |

---

## 4. 20-Item Requirements Audit

| # | Requirement | Status | Evidence & Remaining Gaps |
| --- | --- | --- | --- |
| 1 | JWT authentication | **DONE** | `AuthController` (`/api/auth/register`, `/login`, `/refresh`, `/logout`), `JwtService` (JJWT `0.13.0`), BCrypt, refresh rotation/revocation. Passed `JwtServiceTest`, `AuthServiceTest`, `AuthSecurityWebTest`. |
| 2 | Customer, restaurant, rider & admin roles | **PARTIAL** | `UserRole` enum & `SecurityConfig` RBAC rules implemented and tested. Missing CRUD/dashboard APIs for `customer`, `restaurant`, `rider`, and `admin` (only eval metrics exist for `ADMIN`). |
| 3 | Order creation & idempotency | **PARTIAL** | `IdempotencyService`, `Order`, `OrderItem`, `OrderEvent`, `OrderIdempotencyTest` exist. **Missing:** `OrderController` & `OrderService` for `POST /api/orders` (`Idempotency-Key`), `GET /api/orders/{id}`, customer/restaurant order listing, and menu catalog for server-side totals. |
| 4 | Order state machine | **PARTIAL** | `OrderStateMachine` implemented and unit tested (`OrderStateMachineTest`). **Missing:** HTTP endpoint `POST /api/orders/{id}/status` and alignment between `PENDING_PAYMENT/CONFIRMED/PREPARING/READY_FOR_PICKUP/OUT_FOR_DELIVERY` and challenge labels `PLACED/ACCEPTED/READY/PICKED_UP`. |
| 5 | Payment webhook | **DONE (webhook)** | `POST /api/payments/webhook`, raw-body HMAC-SHA256, constant-time verify, timestamp tolerance, replay protection, outbox event. Tested (`WebhookSignatureVerifierTest`, `PaymentWebhookServiceTest`, `PaymentWebhookWebTest`). **Missing:** payment initiation/status API. Local `.env` webhook secret is a 64-char random string (not evaluation value). |
| 6 | Rider location ingestion | **DONE** | `POST /api/riders/{id}/location`, coordinate/auth/sequence checks, async batched PostgreSQL writer (`RiderLocationHistoryWriter`). Tested (`RiderLocationServiceTest`, `RiderLocationWebTest`). |
| 7 | Redis GEO | **DONE** | `RedisRiderLocationStore` uses atomic Lua + `GEOADD` / `radius` (`KEY_GEO = "riders:geo"`). Live Redis verified via `LocalInfrastructureConnectivityTest`. |
| 8 | Rider offline detection | **DONE** | `RiderOfflineCleanupScheduler` expires heartbeats > `60s` and updates Redis + PostgreSQL availability. |
| 9 | RabbitMQ messaging | **DONE** | `DispatchQueueConfiguration` (durable queue, retry TTL queue, DLQ) + `DevRabbitMqConnectivityConfig` (`tomato.events` / `tomato.connection.test`). Live RabbitMQ verified. **Gap:** explicit `ConfirmCallback` / `ReturnsCallback` handlers not yet registered on `RabbitTemplate`. |
| 10 | Transactional outbox | **DONE (unwired trigger)** | `DispatchOutboxPublisher` polls `outbox_events` with `FOR UPDATE SKIP LOCKED`, backoff & dead-lettering. **Gap:** `DispatchService.markOrderReadyAndEnqueue` has zero HTTP callers until `OrderController` is added. |
| 11 | Intelligent rider dispatch | **PARTIAL** | `DispatchService` + `DispatchWorker` + `RiderEligibilityService` work and are concurrency-tested. **Gap:** `IntelligentRiderScoringService` and `OrderBatchingService` are implemented & unit-tested but have **zero callers** in `DispatchService`; scoring has sequential per-candidate routing/DB lookups (N+1 risk). |
| 12 | 30-second offer expiry | **DONE** | `OfferExpiryScheduler` + atomic `markExpiredIfStillPending`, releases capacity and re-queues dispatch. Tested (`DispatchEngineConcurrencyTest`). |
| 13 | Concurrency-safe assignment | **DONE (unit/sim); Testcontainers blocked** | Partial unique active index `uq_rider_assignments_active_order`, `uq_dispatch_offers_pending_order`, row locking, idempotent accept. Passed 100-rider/300-order `DispatchEngineConcurrencyTest`. `DispatchEngineTestcontainersIT` requires Docker. |
| 14 | Rider capacity protection | **DONE** | PostgreSQL triggers `trg_enforce_rider_capacity` & `trg_enforce_rider_max_capacity_decrease` + optimistic locking + atomic conditional update. Verified in schema migrations & concurrency tests. |
| 15 | SSE live tracking | **PARTIAL** | `GET /api/orders/{id}/track`, `OrderTrackingRegistry`, Redis Pub/Sub fan-out, `Last-Event-ID` replay, heartbeats. Tested (`OrderTrackingServiceTest`, `OrderTrackingWebTest`). **Gap:** `publishStatusChange`, `publishRiderAssigned`, and `publishRiderLocationAndEta` have **zero external callers**. |
| 16 | ETA calculation | **PARTIAL** | `OsrmRoutingProvider`, `EtaService`, `EtaConfidenceEngine` exist and unit-test cleanly (`EtaServiceTest`, `DispatchIntelligenceTest`). **Gap:** `EtaConfidenceEngine` has zero callers; `ROUTING_PROVIDER_BASE_URL` is blank in `.env` (returns explicit `UNAVAILABLE` ETA). |
| 17 | OpenAI integration | **PARTIAL** | `OpenAILLMProvider` implemented using official OpenAI Python SDK (`gpt-4.1-mini` default, timeouts, safe logging). **Gap:** `openai` package not installed in `ai-support-service/venv`; `AI_SUPPORT_SERVICE_URL` unset in root `.env`. |
| 18 | Grounded AI support | **DONE (code); live E2E pending** | Spring Boot `POST /api/support/ask`, all 6 `AuthorizedSupportTools`, `DelayClassifier` (all 6 causes), `ResponseGroundingValidator`, FastAPI `grounding.py`, missing-evidence guard. **Gap:** `ExplainableDelayIntelligenceService` has zero callers; live Spring Boot ↔ FastAPI E2E not yet verified. |
| 19 | React frontend integration | **MISSING** | Zero frontend files exist in repository. |
| 20 | Automated testing | **PARTIAL** | `77/77` runnable Java tests pass (including live DB/Redis/RabbitMQ). **Gaps:** `1/6` pytest fails (`openai` missing), `2` Testcontainers ITs need Docker, `0` frontend tests, live 100-rider/200-order simulator not executed against running API+worker. |

---

## 5. Safe Validation Results (Fresh Execution — 2026-12-25)

| Check | Command | Actual Result |
| --- | --- | --- |
| Maven compile | `mvn -B -o clean compile` (JDK `21.0.12`, Maven `3.9.9`) | **`BUILD SUCCESS`** (`6.242 s`, `167` source files) |
| Maven tests (non-Docker) | `mvn -B -o test -Dtest='!*Testcontainers*'` | **`Tests run: 77, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`53.186 s`, includes live PostgreSQL `17.5`, Redis, RabbitMQ `4.4.2`) |
| Testcontainers ITs | `PostgresSchemaTestcontainersTest`, `DispatchEngineTestcontainersIT` | **Cannot run** — Docker daemon not installed on host |
| Frontend (`npm install` / `npm run build`) | Searched depth 5 for `package.json` | **Cannot run** — no React frontend directory exists (`node`/`npm` are installed globally) |
| Python tests | `ai-support-service/venv/bin/pytest -v ai-support-service/tests` | **`5 passed, 1 failed in 0.95s`** — `ModuleNotFoundError: No module named 'openai'` in `test_factory_configures_openai_provider_with_default_model` |

### Compiler / Runtime Warnings Noted
- `RiderLocationServiceTest.java`: compiles with `-Xlint:unchecked` notice.
- `maven-compiler-plugin`: future JDK annotation processing hint (`-proc:none` / explicit `-processor`).
- Prior `mvn spring-boot:run` attempt failed with `Port 8080 was already in use` (stop existing process on `8080` before launching API).
- `ai-support-service` `TestClient` emits `StarletteDeprecationWarning` regarding `httpx`.
- Spring Boot `@WebMvcTest` slices emit harmless `Using generated security password` warning from `UserDetailsServiceAutoConfiguration`.

---

## 6. Security, Frontend, AI & Testing Gaps

### Security Issues
1. **CRITICAL (remediated on disk, rotation pending):** A real OpenAI API key was previously inside `ai-support-service/.env.example`; it was scrubbed earlier, **must be revoked and rotated** in the OpenAI dashboard.
2. **HIGH:** No CORS configuration (`CorsConfiguration`) anywhere in `src/main/java`.
3. **MEDIUM:** No rate limiting on auth, payment webhook, rider location, or AI support endpoints.
4. **MEDIUM:** `EvalActorsService.java:78` builds phone numbers using hex characters (`batchId.substring(0, 6)`) instead of decimal digits.
5. **MEDIUM:** No `.git/` directory initialized (version control not active yet; `.gitignore` is properly configured).
6. **LOW:** `docs/api-contract-audit.md` is stale (mentions `postgis` health check, missing `GET /api/orders/{id}` and `POST /api/orders/{id}/status`).

### Frontend Integration Gaps
- Complete React + Vite + Tailwind CSS application has not been created yet (Customer, Restaurant, Rider, and Admin views, Axios client, JWT/refresh handling, protected role routes, SSE EventSource tracking, AI support chat).

### AI Integration Gaps
- `openai>=1.60,<3.0` is listed in `ai-support-service/requirements.txt` but not yet installed inside `ai-support-service/venv`.
- Local `ai-support-service/.env` must be created with the rotated `OPENAI_API_KEY`.
- Root `.env` needs `AI_SUPPORT_SERVICE_URL=http://127.0.0.1:8000` and `AI_SUPPORT_TIMEOUT_MS=8000`.
- `ExplainableDelayIntelligenceService` is not wired into `SupportOrchestratorService`.

### Testing Gaps
- Missing HTTP integration tests for `POST /api/orders`, `GET /api/orders/{id}`, `POST /api/orders/{id}/status` (once implemented).
- Missing live end-to-end test covering `Order READY → Outbox → RabbitMQ Worker → Offer → Accept → SSE → AI Support`.
- Missing live 200-order / 100-rider simulator run metrics (never fabricate throughput numbers).
- Missing React component, API integration, and auth workflow tests.
- Missing Testcontainers runs (blocked by absent Docker daemon).

---

## 7. Prioritized Implementation Checklist (Phases 2–11)

- **Phase 2 — Database, Auth & Core Actors** *(Recommended Next)*
  - [ ] Fix `EvalActorsService.java:78` hex phone bug.
  - [ ] Add explicit CORS configuration (`SecurityConfig`) driven by environment variable `CORS_ALLOWED_ORIGINS`.
  - [ ] Add basic rate limiting on `/api/auth/**`, `/api/support/ask`, `/api/riders/*/location`.
  - [ ] Add `V9__create_menu_items.sql` + `MenuItem` entity/repo + `customer`/`restaurant` discovery & profile DTOs/controllers (no hardcoded prices).
  - [ ] Fix `-Xlint:unchecked` in `RiderLocationServiceTest.java`.
- **Phase 3 — Order Management & Payment Endpoints**
  - [ ] Implement `OrderService` and `OrderController`: `POST /api/orders` (`Idempotency-Key`, server-side total calculation), `GET /api/orders/{id}`, `POST /api/orders/{id}/status` (challenge transition mapping + cancellation rules), customer/restaurant order listings.
  - [ ] Wire `READY` status transition to `DispatchService.markOrderReadyAndEnqueue`.
  - [ ] Add payment initiation & status lookup endpoint (webhook remains intact; set evaluation secret via env).
- **Phase 4 — Rider Management & Location Hardening**
  - [ ] Add rider profile, availability toggle (`ONLINE`/`OFFLINE`), active deliveries, delivery status updates (`PICKED_UP`/`DELIVERED`), and delivery history endpoints.
- **Phase 5 & 6 — RabbitMQ Reliability, Scoring & Dispatch Wiring**
  - [ ] Register explicit RabbitMQ `ConfirmCallback` and `ReturnsCallback` handlers on `RabbitTemplate`.
  - [ ] Fix N+1 DB/routing calls in `IntelligentRiderScoringService` (bulk reliability query + route cache/top-K filter) and wire into `DispatchService`.
  - [ ] Wire `OrderBatchingService` behind a feature flag.
  - [ ] Verify standalone `worker` process (`-Dspring.profiles.active=worker`, port `8081`).
- **Phase 7 — Live Tracking, SSE & ETA Wiring**
  - [ ] Wire `OrderTrackingService.publishStatusChange`, `publishRiderAssigned`, and `publishRiderLocationAndEta` into order, payment, dispatch, offer, and location flows.
  - [ ] Wire `EtaConfidenceEngine` into tracking snapshots/updates; configure `ROUTING_PROVIDER_BASE_URL` when OSRM is available.
- **Phase 8 — OpenAI Support Service Completion**
  - [ ] Install `openai` in `ai-support-service/venv` and verify `pytest` passes `6/6`.
  - [ ] Configure local `ai-support-service/.env` with rotated key + root `.env` `AI_SUPPORT_SERVICE_URL` / `AI_SUPPORT_TIMEOUT_MS=8000`.
  - [ ] Wire `ExplainableDelayIntelligenceService` into `SupportOrchestratorService`.
  - [ ] Verify live `POST /api/support/ask` ↔ FastAPI round-trip.
- **Phase 9 — React + Vite Frontend**
  - [ ] Scaffold `frontend/` (React + Vite + Tailwind + Axios + React Router).
  - [ ] Implement JWT auth + refresh interceptor + protected role-based routes.
  - [ ] Build `CUSTOMER`, `RESTAURANT`, `RIDER`, and `ADMIN` screens backed strictly by live backend APIs.
- **Phase 10 — Integration, Concurrency & Simulator**
  - [ ] Run end-to-end API + worker + AI support tests.
  - [ ] Run `scripts/load_test_simulator.py` (100 moving riders, 200 concurrent orders) against live native services and record actual measured latencies/invariants.
  - [ ] Add frontend component/auth/workflow tests.
- **Phase 11 — Documentation & Deployment Prep**
  - [ ] Update `docs/api-contract-audit.md` and `README.md`.
  - [ ] Create `docs/ARCHITECTURE.md`, `docs/API_DOCUMENTATION.md`, `docs/DATABASE_SCHEMA.md`, `docs/DISPATCH_ALGORITHM.md`, `docs/AI_SUPPORT.md`, `docs/LOCAL_SETUP.md`, and `docs/TESTING.md`.
  - [ ] Initialize Git (`git init`) and confirm `.env` is excluded before first commit.
