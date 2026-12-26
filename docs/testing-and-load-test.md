# Tomato Live — QA Audit Matrix & Test Execution Guide

## 18-Suite Coverage Matrix

| # | Test Area | Suite(s) | Requires Docker |
| --- | --- | --- | --- |
| 1 | Authentication & authorization | `JwtServiceTest`, `AuthServiceTest`, `AuthSecurityWebTest` | No |
| 2 | Order creation & idempotency | `OrderIdempotencyTest` | No |
| 3 | Order state machine | `OrderStateMachineTest` | No |
| 4 | Payment signature verification | `WebhookSignatureVerifierTest`, `PaymentWebhookWebTest` | No |
| 5 | Payment replay protection | `PaymentWebhookServiceTest`, `PaymentWebhookWebTest` | No |
| 6 | Rider location ingestion | `RiderLocationServiceTest`, `RiderLocationWebTest` | No |
| 7 | Rider offline detection | `RiderLocationServiceTest` | No |
| 8 | Dispatch worker | `DispatchEngineConcurrencyTest` | No |
| 9 | Parallel assignment races | `DispatchEngineConcurrencyTest`, `DispatchEngineTestcontainersIT` | Partial |
| 10 | Capacity reservations | `DispatchEngineConcurrencyTest`, `PostgresSchemaTestcontainersTest` | Partial |
| 11 | Offer expiration | `DispatchEngineConcurrencyTest` | No |
| 12 | Late acceptance | `DispatchEngineConcurrencyTest` | No |
| 13 | Duplicate RabbitMQ delivery | `DispatchEngineConcurrencyTest`, `DispatchEngineTestcontainersIT` | Partial |
| 14 | SSE tracking | `OrderTrackingServiceTest`, `OrderTrackingWebTest` | No |
| 15 | ETA provider failures | `EtaServiceTest` | No |
| 16 | AI data authorization | `SupportModuleTest`, `SupportControllerWebTest`, `ai-support-service/tests/test_grounding.py` | No |
| 17 | API validation | `ApiValidationWebTest`, `AuthSecurityWebTest`, `RiderLocationWebTest` | No |
| 18 | Evaluation endpoint | `EvaluationControllerWebTest` | No |

## Bugs Caught & Fixed During QA Audit

1. **Lazy-loading bug in `DispatchOfferRepository.findByIdForUpdate`**: `OfferService.acceptOffer` (on expired offers) and `OfferExpiryScheduler` accessed `offer.getOrder().getRestaurant().getId()` without fetching `restaurant` eagerly. Fixed query to `JOIN FETCH o.order ord JOIN FETCH ord.restaurant JOIN FETCH o.rider`.
2. **Missing authoritative `OrderStateMachine`**: Added `OrderStateMachine` with explicit allowed/forbidden transition validation (e.g., terminal `DELIVERED`/`CANCELLED`/`REJECTED`/`FAILED` states cannot transition).
3. **Missing `IdempotencyService` / repository wiring**: Added `IdempotencyKeyRepository` (`ON CONFLICT (scope, idempotency_key, owner_user_id) DO NOTHING`) and `IdempotencyService` enforcing hash conflict (`409 IDEMPOTENCY_KEY_CONFLICT`) and in-progress guards.
4. **Missing evaluation endpoint**: Added `GET /api/evaluation/metrics` (`ROLE_ADMIN`) exposing authoritative PostgreSQL invariant counters (`doubleActiveAssignments`, `capacityViolations`, `outboxPendingBacklog`, `outboxDeadLetters`, `onlineRiders`).

## Running All Non-Docker Tests

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home
mvn -B test -Dtest=OrderStateMachineTest,OrderIdempotencyTest,EvaluationControllerWebTest,ApiValidationWebTest,SupportModuleTest,SupportControllerWebTest,EtaServiceTest,OrderTrackingServiceTest,OrderTrackingWebTest,DispatchEngineConcurrencyTest,OfferControllerWebTest,RiderLocationServiceTest,RiderLocationWebTest,WebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookWebTest,JwtServiceTest,AuthServiceTest,AuthSecurityWebTest

python3 -m unittest discover -s ai-support-service/tests -v
```

## Running Testcontainers Suites (Docker Required)

```bash
mvn -B test -Dtest=PostgresSchemaTestcontainersTest,DispatchEngineTestcontainersIT,TomatoLiveApplicationTests
```

## Running the Reproducible 2-Minute Load Test (Docker Stack Required)

1. Start real PostgreSQL 17/PostGIS, Redis 7, RabbitMQ 4, and the Spring Boot app:
   ```bash
   docker compose --profile app up -d --build
   ```
2. Prepare real provisioned rider & order fixtures (`riders.json` and `orders.json`) — do not use fake credentials or unprovisioned IDs.
3. Run the simulator:
   ```bash
   python3 scripts/load_test_simulator.py \
     --base-url http://127.0.0.1:8080 \
     --webhook-secret "$PAYMENT_WEBHOOK_SECRET" \
     --riders-file riders.json \
     --orders-file orders.json \
     --admin-token "$ADMIN_JWT" \
     --duration-seconds 120 \
     --ping-interval-seconds 5 \
     --output load-test-report.json
   ```
4. Collect HikariCP, Redis, and RabbitMQ metrics directly from live services:
   - `GET /actuator/metrics/hikaricp.connections.active`
   - `GET /actuator/metrics/tomato.rider.location.ingestion.latency`
   - `GET /api/evaluation/metrics` (ADMIN JWT)
   - RabbitMQ Management API `http://127.0.0.1:15672/api/queues`
