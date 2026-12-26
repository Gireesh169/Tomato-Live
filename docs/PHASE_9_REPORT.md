# Phase 9 Report — End-to-End Integration, Concurrency & Load Testing

**Date:** 2026-12-26  
**Project:** Tomato Live (`com.tomatolive`)  
**Workspace:** `/Users/apple/Documents/3@year/projects/Tomato_project`  
**Environment:** Native macOS Monterey `12.7.6` (`x86_64` Intel Mac), Java `21` (Temurin `21.0.12`), Spring Boot `3.5.16`, Maven `3.9.9` (portable), PostgreSQL `17.5` (no PostGIS installed), Redis `8.12.2`, RabbitMQ `4.4.2`, Python `3.15.3` (`ai-support-service/venv`), Node `v24.14.1` / npm `11.11.0`, React `18.3.1` + Vite `6.4.6`. **No Docker daemon** is installed on this host.

> [!NOTE]
> Application source code was **not** modified during Phase 9 verification. Every result below comes from actual executed commands in this environment. No secrets, passwords, JWTs, or API keys are included.

---

## 1. Service Availability Report (Live Probe)

| Service | Host / Port | Status | Evidence |
| --- | --- | --- | --- |
| PostgreSQL `17.5` (`tomato_live`) | `localhost:5432` | **UP** | Port open; Actuator `db` health check `UP`; `LocalInfrastructureConnectivityTest` passed against live DB (`V2`–`V11` applied) |
| Redis `8.12.2` | `localhost:6379` | **UP** | Port open; Actuator `redis` health check `UP`; live Redis GEO check passed |
| RabbitMQ `4.4.2` | `localhost:5672` | **UP** | Port open; Actuator `rabbit` health check `UP`; live connectivity check passed |
| Spring Boot API (`api` profile) | `localhost:8080` | **UP** | `GET /actuator/health` → `HTTP 200 {"status":"UP"}`; `GET /actuator/health/readiness` → `HTTP 200 {"status":"UP"}`; `GET /docs` → `HTTP 302` |
| Dispatch Worker (`worker` profile) | `localhost:8081` | **STOPPED** | Port closed during Phase 9 probe (previously smoke-tested standalone on `8081` with 4 consumers) |
| FastAPI AI Support Service | `localhost:8000` | **UP** | `GET /health` → `HTTP 200 {"status":"ok","provider":"unavailable"}` |
| React Vite Dev Server | `localhost:5173` | **STOPPED** | Port closed during Phase 9 probe (Vitest & production `vite build` executed separately) |

### Live Unauthenticated Security Probes (`http://127.0.0.1:8080`)

| Request | HTTP Status | Result |
| --- | --- | --- |
| `GET /api/orders/00000000-0000-0000-0000-000000000001` | `401 Unauthorized` | **PASS** |
| `GET /api/evaluation/metrics` | `401 Unauthorized` | **PASS** |
| `POST /api/eval/actors` | `401 Unauthorized` | **PASS** |

---

## 2. Executed Test Suites Summary

| Layer | Command | Result | Duration |
| --- | --- | --- | --- |
| Backend Maven (non-Docker, incl. live PG/Redis/RabbitMQ) | `mvn -B -o test -Dtest='!*Testcontainers*'` | **PASS** — `Tests run: 84, Failures: 0, Errors: 0, Skipped: 0` (27 suites) | `52.172 s` |
| Backend Testcontainers ITs (`PostgresSchemaTestcontainersTest`, `DispatchEngineTestcontainersIT`) | Not executed (no Docker daemon) | **BLOCKED (Environment)** | — |
| Frontend Vitest | `npm --prefix frontend run test` | **PASS** — `Test Files 1 passed (1), Tests 3 passed (3)` | `1.76 s` |
| Python AI Support Service (`pytest`) | `ai-support-service/venv/bin/pytest -v ai-support-service/tests` | **FAIL** — `5 passed, 1 failed` (`ModuleNotFoundError: No module named 'openai'`) | `0.97 s` |
| Live HTTP Load Test (`100` riders / `300` orders / `2` min) | Not executed (worker `8081` stopped; requires eval actors + admin JWT) | **NOT EXECUTED** (see [LOAD_TEST_REPORT.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/LOAD_TEST_REPORT.md)) | — |

---

## 3. Category-by-Category PASS / FAIL Report

| # | Category | Status | Evidence & Caveats |
| --- | --- | --- | --- |
| 1 | Environment & Infrastructure Verification | **PASS (Partial)** | PG `17.5`, Redis `8.12.2`, RabbitMQ `4.4.2`, API `8080`, FastAPI `8000` are **UP**. Worker `8081` and Vite `5173` are **STOPPED**. |
| 2 | Authentication, Authorization & Security Probes | **PASS** | `AuthSecurityWebTest` (`10/10`), `AuthServiceTest` (`9/9`), `JwtServiceTest` (`6/6`), live `401` probes all passed. Caveat: no rate limiting configured yet. |
| 3 | Order Lifecycle, State Machine & Idempotency | **PASS** | `OrderStateMachineTest` (`2/2`), `OrderServiceTest` (`4/4`), `OrderControllerWebTest` (`1/1`), `OrderIdempotencyTest` (`1/1`). |
| 4 | Payment Webhook Security & Replay Protection | **PASS** | `WebhookSignatureVerifierTest` (`6/6`), `PaymentWebhookServiceTest` (`6/6`), `PaymentWebhookWebTest` (`3/3`). Caveat: live payment gateway adapter not configured (`503` on `/initiate`); local `.env` `PAYMENT_WEBHOOK_SECRET` differs from `whsec_aiopen_r2_test`. |
| 5 | Dispatch Concurrency, Capacity & Offer Expiry | **PASS (In-Process) / BLOCKED (Docker IT)** | `DispatchEngineConcurrencyTest` (`4/4`: `0` capacity violations, `0` double assignments across `100` riders / `300` orders / `360` attempts), `DispatchIntelligenceTest` (`5/5`), `OfferControllerWebTest` (`1/1`). Full Testcontainers multi-thread DB race IT (`DispatchEngineTestcontainersIT`) is **blocked** (no Docker). |
| 6 | Rider Location, Redis GEO & Offline Detection | **PASS** | `RiderLocationServiceTest` (`7/7`, `400` pings measured at mean `112.23us`, max `5347.84us`), `RiderLocationWebTest` (`1/1`), `RiderAvailabilityServiceTest` (`1/1`), live Redis GEO check in `LocalInfrastructureConnectivityTest`. |
| 7 | RabbitMQ, Transactional Outbox & Retry/DLQ | **PASS (Unit + Connectivity)** | `DispatchEngineConcurrencyTest` covers retry/DLQ & outbox backoff; `LocalInfrastructureConnectivityTest` passes live RabbitMQ check. Worker `8081` live restart/redelivery E2E not re-run in this pass (port closed). |
| 8 | SSE Live Tracking & ETA Engine | **PASS (Unit / MockMvc)** | `OrderTrackingServiceTest` (`2/2`), `OrderTrackingWebTest` (`1/1`), `EtaServiceTest` (`2/2`). Caveat: `ROUTING_PROVIDER_BASE_URL` is unset so live ETA returns explicit `UNAVAILABLE`. |
| 9 | AI Customer Support & Grounding | **FAIL** | Java side passes (`SupportModuleTest` `5/5`, `SupportControllerWebTest` `1/1`), Python grounding & mocked tests pass `5/6`, **1 test fails**: `test_factory_configures_openai_provider_with_default_model` (`ModuleNotFoundError: No module named 'openai'`). Also `AI_SUPPORT_SERVICE_URL` is unset and FastAPI `/health` reports `"provider":"unavailable"`. |
| 10 | Frontend & Full Browser E2E Workflow | **PASS (Unit / Build) / NOT EXECUTED (Live Browser)** | Vitest `3/3` passed; Vite production build verified in Phase 8. Full 19-step live browser E2E workflow was **not executed** because Vite (`5173`) and worker (`8081`) are stopped. |

---

## 4. Related Phase 9 Reports

- [TEST_CASES.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/TEST_CASES.md) — Complete test catalog mapped to actual test classes and outcomes
- [CONCURRENCY_TEST_REPORT.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/CONCURRENCY_TEST_REPORT.md) — Scenarios A–F analysis, measured simulation output, and PostgreSQL safety guarantees
- [LOAD_TEST_REPORT.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/LOAD_TEST_REPORT.md) — Measured in-process benchmarks, simulator inspection, and reproducible live load-test instructions
- [KNOWN_ISSUES.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/KNOWN_ISSUES.md) — Prioritized severity list of all remaining gaps and manual action items
