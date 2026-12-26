# Tomato Live — Phase 5 Report: RabbitMQ & Intelligent Dispatch Engine

**Date:** 2026-12-25  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Maven `3.9.9`, PostgreSQL `17.5` (`tomato_live`), Redis `8.12.2` (`127.0.0.1:6379`), RabbitMQ `4.4.2` (`127.0.0.1:5672`).

---

## 1. Changes Made in Phase 5

Existing dispatch engine (`DispatchService`, `DispatchWorker`, `DispatchOutboxPublisher`, `OfferService`, `OfferExpiryScheduler`, `RiderEligibilityService`, `RiderCapacityReservationService`, `DispatchQueueConfiguration`) was preserved unchanged except for the targeted reliability, isolation, and performance improvements below:

- **RabbitMQ publisher confirms & returns ([RabbitMqConfig.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/config/RabbitMqConfig.java)):**
  - Registered explicit `ConfirmCallback` and `ReturnsCallback` on `RabbitTemplate` with Micrometer counters (`tomato.rabbitmq.publisher.confirms`, `tomato.rabbitmq.publisher.returns`) and structured error logging.
- **Strict API / Worker isolation:**
  - Changed `@ConditionalOnProperty` on `DispatchOutboxPublisher`, `DispatchWorker`, and `OfferExpiryScheduler` from `matchIfMissing = true` to **`matchIfMissing = false`** so only the `worker` profile (`worker-enabled: true`, port `8081`) runs consumers, outbox publishing, and expiry scans.
- **Eliminated N+1 query in [IntelligentRiderScoringService.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/dispatch/service/IntelligentRiderScoringService.java):**
  - Replaced per-candidate `fetchHistoricalReliability(riderId)` inside the loop with a single bulk SQL query `fetchHistoricalReliabilityBatch(List<UUID>)` (`WHERE rider_id IN (...) GROUP BY rider_id`).
- **Live PostgreSQL constraint verification:**
  - Extended `LocalInfrastructureConnectivityTest` to assert directly in `pg_indexes` / `pg_trigger` on `tomato_live` that `uq_rider_assignments_active_order`, `uq_dispatch_offers_pending_order`, and `trg_enforce_rider_capacity` exist.
- **Tests updated:** Updated `DispatchIntelligenceTest` mock to verify the new bulk `RowCallbackHandler` reliability query.
- **Algorithm doc:** Created [DISPATCH_ALGORITHM.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/DISPATCH_ALGORITHM.md).

---

## 2. Verification Results (Actual Execution)

| Check | Command / Target | Actual Result |
| --- | --- | --- |
| Full compile + 27 non-Docker test suites | `mvn -B -o clean test -Dtest='!*Testcontainers*'` (JDK `21.0.12`) | **`Tests run: 84, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`1m 06s`) |
| Standalone worker boot (`worker` profile, port `8081`) | `GET http://127.0.0.1:8081/actuator/health` | **`HTTP 200 {"status":"UP"}`** (`db: PostgreSQL UP`, `rabbit: 4.4.2 UP`, `redis: 8.12.2 UP`) |
| Worker readiness probe | `GET http://127.0.0.1:8081/actuator/health/readiness` | **`HTTP 200 {"status":"UP"}`** |
| Live RabbitMQ `4.4.2` durable queues | `rabbitmqctl list_queues -p / name durable messages consumers` | `tomato.dispatch.order-ready.queue` (`durable=true`, **`consumers=4`**), `tomato.dispatch.order-ready.retry.queue` (`durable=true`), `tomato.dispatch.order-ready.dlq` (`durable=true`), `tomato.connection.test` (`durable=true`) |
| 100-rider / 300-order concurrency simulation (360 attempts) | `DispatchEngineConcurrencyTest` | **PASS** (`0` double assignments, `0` capacity violations, exact retry/DLQ & expiry handling) |

*(The temporary worker process was cleanly stopped after verification so port `8081` is free for STS.)*

---

## 3. Remaining Limitations & Next Steps

- **Wiring `IntelligentRiderScoringService` into `DispatchService`:** Bulk reliability query is fixed; wiring `IntelligentRiderScoringService` (alongside `OrderBatchingService`) into the live offer selection path can happen once `ROUTING_PROVIDER_BASE_URL` (OSRM) is configured in production.
- **Testcontainers IT:** `DispatchEngineTestcontainersIT` still requires Docker (unavailable on this Mac).
- **Queue naming note:** Existing queues are `tomato.dispatch.order-ready.queue`, `tomato.dispatch.order-ready.retry.queue`, and `tomato.dispatch.order-ready.dlq` on `tomato.dispatch.exchange` / `tomato.dispatch.dlx` (preserved to avoid duplicate queue declarations).
- **Next phase:** Phase 7 — wiring `OrderTrackingService` SSE publishers (`publishStatusChange`, `publishRiderAssigned`, `publishRiderLocationAndEta`) across order, dispatch, offer, and rider location flows + `EtaConfidenceEngine`; then Phase 8 (installing `openai` in `ai-support-service/venv` and live E2E AI support) and Phase 9 (React + Vite frontend).
