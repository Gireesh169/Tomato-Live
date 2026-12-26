# Tomato Live — Phase 9 Test Cases Catalog

This catalog records **only** tests that actually exist in the repository and were verified (or explicitly blocked) during Phase 9.

**Last Verified:** 2026-12-26

---

## 1. Backend Java Test Suites (Maven — Non-Docker)

Executed command:
```bash
mvn -B -o test -Dtest='!*Testcontainers*'
```
Aggregate result: **`Tests run: 84, Failures: 0, Errors: 0, Skipped: 0` (`52.172 s`, `BUILD SUCCESS`)**

| # | Test Class | Module | Tests | Time | Status |
| --- | --- | --- | ---: | ---: | --- |
| 1 | `com.tomatolive.LocalInfrastructureConnectivityTest` | Infrastructure (live PG, Redis GEO, RabbitMQ) | 1 | `19.00 s` | **PASS** |
| 2 | `com.tomatolive.TomatoLiveApplicationTests` | Spring Boot context load | 1 | `8.697 s` | **PASS** |
| 3 | `com.tomatolive.modules.order.api.OrderControllerWebTest` | Order REST contracts | 1 | `2.963 s` | **PASS** |
| 4 | `com.tomatolive.modules.order.service.OrderServiceTest` | Order creation, status updates, authz | 4 | `1.498 s` | **PASS** |
| 5 | `com.tomatolive.modules.order.domain.OrderStateMachineTest` | Valid/invalid state transitions | 2 | `0.008 s` | **PASS** |
| 6 | `com.tomatolive.modules.rider.api.RiderLocationWebTest` | `POST /api/riders/{id}/location` | 1 | `1.911 s` | **PASS** |
| 7 | `com.tomatolive.modules.rider.service.RiderAvailabilityServiceTest` | Availability transitions | 1 | `0.123 s` | **PASS** |
| 8 | `com.tomatolive.modules.rider.service.RiderLocationServiceTest` | Coordinates, sequence ordering, latency measurement | 7 | `0.166 s` | **PASS** |
| 9 | `com.tomatolive.modules.auth.security.JwtServiceTest` | JWT signing, expiry, invalid token | 6 | `0.034 s` | **PASS** |
| 10 | `com.tomatolive.modules.auth.api.AuthSecurityWebTest` | Roles, CORS, 401/403, cross-user authz | 10 | `2.047 s` | **PASS** |
| 11 | `com.tomatolive.modules.auth.service.AuthServiceTest` | Register, login, refresh rotation, logout | 9 | `0.137 s` | **PASS** |
| 12 | `com.tomatolive.modules.payment.api.PaymentWebhookWebTest` | Raw body webhook endpoint & error responses | 3 | `1.163 s` | **PASS** |
| 13 | `com.tomatolive.modules.payment.service.PaymentWebhookServiceTest` | Replay prevention, amount checks, idempotency | 6 | `0.165 s` | **PASS** |
| 14 | `com.tomatolive.modules.payment.service.WebhookSignatureVerifierTest` | HMAC-SHA256, constant-time compare, timestamp window | 6 | `0.028 s` | **PASS** |
| 15 | `com.tomatolive.modules.dispatch.api.OfferControllerWebTest` | `GET /api/riders/{id}/offers`, accept contract | 1 | `1.099 s` | **PASS** |
| 16 | `com.tomatolive.modules.dispatch.service.DispatchIntelligenceTest` | Scoring weights, perf, delay intelligence, batching | 5 | `0.584 s` | **PASS** |
| 17 | `com.tomatolive.modules.dispatch.service.DispatchEngineConcurrencyTest` | 100-rider/300-order race, expiry, retry/DLQ, outbox | 4 | `0.980 s` | **PASS** |
| 18 | `com.tomatolive.modules.platform.service.OrderIdempotencyTest` | Idempotency-Key deduplication & payload mismatch | 1 | `0.204 s` | **PASS** |
| 19 | `com.tomatolive.modules.common.api.ApiValidationWebTest` | Bean validation & 6-field `ApiErrorResponse` | 1 | `1.149 s` | **PASS** |
| 20 | `com.tomatolive.modules.support.api.SupportControllerWebTest` | `POST /api/support/ask` contract | 1 | `0.880 s` | **PASS** |
| 21 | `com.tomatolive.modules.support.service.SupportModuleTest` | Ownership guard, intent classification, fallback | 5 | `0.254 s` | **PASS** |
| 22 | `com.tomatolive.modules.evaluation.api.EvaluationControllerWebTest` | Evaluation metrics endpoint | 1 | `1.163 s` | **PASS** |
| 23 | `com.tomatolive.modules.evaluation.api.EvalActorsDisabledWebTest` | `EVAL_ACTORS_ENABLED=false` gating | 1 | `1.214 s` | **PASS** |
| 24 | `com.tomatolive.modules.evaluation.api.EvalActorsWebTest` | `POST /api/eval/actors` exact JSON contract | 1 | `1.001 s` | **PASS** |
| 25 | `com.tomatolive.modules.tracking.api.OrderTrackingWebTest` | `GET /api/orders/{id}/track` SSE contract | 1 | `1.658 s` | **PASS** |
| 26 | `com.tomatolive.modules.tracking.eta.EtaServiceTest` | ETA calculation & explicit `UNAVAILABLE` fallback | 2 | `0.010 s` | **PASS** |
| 27 | `com.tomatolive.modules.tracking.service.OrderTrackingServiceTest` | SSE registry, reconnect, terminal `closeOrder` | 2 | `0.016 s` | **PASS** |

---

## 2. Backend Integration Tests (Docker / Testcontainers — Blocked)

| # | Test Class | Path | Status | Reason |
| --- | --- | --- | --- | --- |
| 1 | `PostgresSchemaTestcontainersTest` | `src/test/java/com/tomatolive/schema/PostgresSchemaTestcontainersTest.java` | **BLOCKED** | Docker daemon not installed on host |
| 2 | `DispatchEngineTestcontainersIT` | `src/test/java/com/tomatolive/modules/dispatch/DispatchEngineTestcontainersIT.java` | **BLOCKED** | Docker daemon not installed on host |

---

## 3. Frontend Vitest Suite (`frontend/`)

Executed command:
```bash
npm --prefix frontend run test
```
Aggregate result: **`Test Files 1 passed (1), Tests 3 passed (3)` (`1.76 s`)**

| # | Test Name | File | Status |
| --- | --- | --- | --- |
| 1 | `computes cart totals accurately` | `frontend/src/test/app.test.jsx` | **PASS** |
| 2 | `parses SSE event frames including partial remainders` | `frontend/src/test/app.test.jsx` | **PASS** |
| 3 | `redirects unauthenticated users and blocks unauthorized roles` | `frontend/src/test/app.test.jsx` | **PASS** |

---

## 4. Python AI Support Service (`ai-support-service/`)

Executed command:
```bash
ai-support-service/venv/bin/pytest -v ai-support-service/tests
```
Aggregate result: **`5 passed, 1 failed in 0.97s`**

| # | Test Name | File | Status | Notes |
| --- | --- | --- | --- | --- |
| 1 | `test_accepts_grounded_answer` | `ai-support-service/tests/test_grounding.py` | **PASS** | Verifies evidence-grounded response passes |
| 2 | `test_rejects_fabricated_claims` | `ai-support-service/tests/test_grounding.py` | **PASS** | Verifies fabricated claims are rejected |
| 3 | `test_factory_returns_unavailable_without_key_or_provider` | `ai-support-service/tests/test_openai_provider.py` | **PASS** | Returns unavailable provider safely |
| 4 | `test_factory_configures_openai_provider_with_default_model` | `ai-support-service/tests/test_openai_provider.py` | **FAIL** | `ModuleNotFoundError: No module named 'openai'` in `venv` |
| 5 | `test_generate_uses_mocked_openai_sdk_and_handles_errors_without_leaking_key` | `ai-support-service/tests/test_openai_provider.py` | **PASS** | Mocked SDK error path hides API key |
| 6 | `test_compose_endpoints_with_mocked_provider_and_grounding` | `ai-support-service/tests/test_openai_provider.py` | **PASS** | End-to-end FastAPI compose + grounding |

---

## 5. Live Unauthenticated Security Probes (`http://127.0.0.1:8080`)

| # | Request | Expected | Actual | Status |
| --- | --- | --- | --- | --- |
| 1 | `GET /api/orders/00000000-0000-0000-0000-000000000001` | `401` | `401` | **PASS** |
| 2 | `GET /api/evaluation/metrics` | `401` | `401` | **PASS** |
| 3 | `POST /api/eval/actors` | `401` | `401` | **PASS** |
| 4 | `GET /actuator/health` | `200 UP` | `200 UP` | **PASS** |
| 5 | `GET /actuator/health/readiness` | `200 UP` | `200 UP` | **PASS** |
| 6 | `GET /docs` | OpenAPI redirect/UI | `302` | **PASS** |
| 7 | `GET http://127.0.0.1:8000/health` | `200` | `200 {"status":"ok","provider":"unavailable"}` | **PASS (provider unavailable)** |
