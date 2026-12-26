# Tomato Live — Phase 4 Report: Rider Location Management & Availability

**Date:** 2026-12-25  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Maven `3.9.9`, PostgreSQL `17.5` (`tomato_live`), Redis (`127.0.0.1:6379`), RabbitMQ `4.4.2` (`127.0.0.1:5672`).

---

## 1. Location Architecture & Redis GEO Design

- **Hot path (zero synchronous DB writes per GPS ping):**
  - `POST /api/riders/{id}/location` validates rider ownership, latitude (`[-90, 90]`), longitude (`[-180, 180]`), timestamp / future skew, and monotonic `sequenceNumber`.
  - Executes atomic Lua script (`INGEST_SCRIPT`) inside `RedisRiderLocationStore`:
    - Rejects stale sequence numbers (`STALE_SEQUENCE`) and out-of-order timestamps (`OUT_OF_ORDER_TIMESTAMP`).
    - Updates Redis GEO member **in place** (`riders:geo`, keyed by rider UUID — never duplicates members per ping).
    - Records heartbeat score in sorted set `riders:heartbeats`.
    - Tracks online set `riders:online`.
    - Stores live metadata hash `rider:meta:<riderId>` with TTL.
- **Cold path (batched async persistence):**
  - `RiderLocationHistoryWriter` buffers valid pings in a bounded `ArrayBlockingQueue` (default capacity `50,000`) and flushes asynchronously via JDBC `batchUpdate` (default batch size `500`, interval `2000ms`), re-queuing on transient DB failures and draining on graceful shutdown (`@PreDestroy`).
- **Heartbeat & 60-second offline detection:**
  - `RiderOfflineCleanupScheduler` runs periodically (`10s` default), atomically executes `EVICT_EXPIRED_SCRIPT` for heartbeats older than `60s`, removes expired riders from `riders:geo` / `riders:heartbeats` / `riders:online`, and marks `rider_availability.status = 'OFFLINE'` in PostgreSQL.

---

## 2. Database Schema Note (PostGIS Transparency)

- Table `rider_location_history` (from `V5__create_dispatch_tracking_tables.sql`) stores `id`, `rider_id`, `latitude`, `longitude` (`DOUBLE PRECISION` with range `CHECK` constraints), `accuracy_meters`, `speed_mps`, `heading_degrees`, `recorded_at`, `ingested_at`, `BRIN` index on `recorded_at`, B-tree indexes, and `purge_expired_rider_location_history(...)`.
- PostGIS is **not** installed in `/Library/PostgreSQL/17` on this Mac; real-time spatial proximity queries run natively in **Redis GEO**.

---

## 3. APIs Implemented / Verified

| Method & Path | Auth & Ownership | Description |
| --- | --- | --- |
| `POST /api/riders/{id}/location` | `ROLE_RIDER` (owner) | Existing live GPS ingestion endpoint (validated coordinates, timestamp skew, sequence monotonicity, Redis GEO + async DB batching). |
| **`POST /api/riders/{id}/availability`** *(new)* | `ROLE_RIDER` (owner) or `ADMIN` | Supports `ONLINE`, `OFFLINE`, `BUSY`. Uses pessimistic row lock (`findByRiderIdForUpdate`). Blocks going `OFFLINE` with active deliveries (`activeOrderCount > 0`) and blocks switching `ONLINE` at full capacity. Immediately calls `locationStore.removeRider(riderId)` when switching `OFFLINE`. |

---

## 4. Files Added / Modified in Phase 4

- **Added:**
  - `src/main/java/com/tomatolive/modules/rider/api/dto/RiderAvailabilityRequest.java`
  - `src/main/java/com/tomatolive/modules/rider/api/dto/RiderAvailabilityResponse.java`
  - `src/main/java/com/tomatolive/modules/rider/service/RiderAvailabilityService.java`
  - `src/main/java/com/tomatolive/modules/rider/api/RiderAvailabilityController.java`
  - `src/test/java/com/tomatolive/modules/rider/service/RiderAvailabilityServiceTest.java`
- **Extended:**
  - `RiderLocationStore.java` (`default void removeRider(UUID riderId)`)
  - `RedisRiderLocationStore.java` (implemented `removeRider`)
  - `RiderAvailability.java` (`updateStatus`)
  - `RiderAvailabilityRepository.java` (`findByRiderId`, `findByRiderIdForUpdate`)
  - `LocalInfrastructureConnectivityTest.java` (added controlled live Redis GEO `recordLocationAtomic` → `findNearbyOnlineRiders` → `removeRider` verification with cleanup)

---

## 5. Verification Results (Actual Execution)

| Check | Command | Actual Result |
| --- | --- | --- |
| Clean compile + 27 non-Docker test suites | `mvn -B -o clean test -Dtest='!*Testcontainers*'` (JDK `21.0.12`) | **`Tests run: 84, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`49.482 s`) |
| Valid ping, invalid coords, unauthorized rider, stale/out-of-order, future timestamp, heartbeat expiry | `RiderLocationServiceTest`, `RiderLocationWebTest` | **PASS** |
| Availability transitions, ownership, active delivery & capacity guards, Redis eviction on `OFFLINE` | `RiderAvailabilityServiceTest` | **PASS** |
| Live Redis GEO (`GEOADD` → nearby radius distance → cleanup) | `LocalInfrastructureConnectivityTest` (real `127.0.0.1:6379`) | **PASS** |

---

## 6. Performance Considerations & Remaining Issues

- **Performance:** All hot-path location updates execute in a single atomic Redis Lua round-trip with zero synchronous PostgreSQL writes; batched JDBC flushes avoid write amplification. No claim of live 50,000 orders/day throughput is made until the Phase 10 simulator runs against live API + worker.
- **Note on request DTO naming:** Existing `POST /api/riders/{id}/location` uses `timestamp` + `sequenceNumber` (preserved to avoid breaking existing contract/tests); `accuracyMeters`, `speedMps`, `headingDegrees` remain optional.
- **Remaining:** Request rate limiting on location endpoint; `-Xlint:unchecked` warning in `RiderLocationServiceTest.java`; PostGIS absent locally; Testcontainers ITs require Docker.
- **Next phases:** RabbitMQ confirm/return callbacks + wiring `IntelligentRiderScoringService` & SSE publishers (Phases 5–7), `openai` SDK install & E2E AI check (Phase 8), React + Vite frontend (Phase 9).
