# Concurrency Test Report — Dispatch Engine & PostgreSQL Safety

**Date:** 2026-12-26  
**Status:** **PASS (In-Process Simulation & Code/Schema Verification)** | **BLOCKED (Docker Testcontainers IT)**

---

## 1. Measured In-Process Concurrency Simulation

Source test: `DispatchEngineConcurrencyTest.simulates100RidersAnd300ConcurrentDispatchesWithZeroViolations`  
Executed as part of `mvn -B -o test -Dtest='!*Testcontainers*'` (`Time elapsed: 0.980 s` for the entire 4-test class).

Actual printed stdout:
```text
DISPATCH_SIMULATION riders=100 orders=300 attempts=360 offered=200 skippedDuplicate=60 retriedNoCapacity=100 reservedSlots=200 maxObservedPerRider=2 capacityViolations=0 doubleAssignments=0
```

| Metric | Measured Value | Expected | Verdict |
| --- | ---: | ---: | --- |
| Riders | `100` | `100` | — |
| Orders | `300` | `300` | — |
| Dispatch attempts (incl. duplicates) | `360` | `>= 300` | — |
| Offers created | `200` | `<= 200` (100 riders × capacity 2) | **PASS** |
| Skipped duplicate events | `60` | `60` | **PASS** |
| Retried (no rider capacity remaining) | `100` | `100` | **PASS** |
| Reserved capacity slots | `200` | `200` | **PASS** |
| Max observed active slots per rider | `2` | `<= 2` | **PASS** |
| **Capacity violations** | **`0`** | **`0`** | **PASS** |
| **Double assignments** | **`0`** | **`0`** | **PASS** |

> [!IMPORTANT]
> The output above is from an **in-process concurrent Java test** (`DispatchEngineConcurrencyTest`) using mocked/in-memory repositories with real thread contention — **not** multi-container live PostgreSQL transaction locking under `DispatchEngineTestcontainersIT`. Treat PostgreSQL schema enforcement (Section 3) as verified by live migration application (`V2`–`V11`), while live multi-process DB race execution remains pending Docker availability or a dedicated live-DB test profile.

---

## 2. Scenario A–F Coverage Matrix

| Scenario | Requirement | Verification Mechanism | Status |
| --- | --- | --- | --- |
| **A** | One order offered to multiple riders → only one accepts | `OfferService.acceptOffer` locks offer via `findByIdForUpdate(offerId)` and order via `findByIdForUpdate(orderId)`; PostgreSQL partial unique indexes `uq_dispatch_offers_accepted_order` and `uq_rider_assignments_active_order` enforce uniqueness at DB level | **PASS (Unit + Schema)** |
| **B** | Two workers process the same dispatch event → no duplicate active assignment | `skippedDuplicate=60`, `doubleAssignments=0` in `DispatchEngineConcurrencyTest`; DB partial unique indexes `uq_dispatch_offers_pending_order` (`V7`) and `uq_rider_assignments_active_order` (`V5`) | **PASS (Unit + Schema)** |
| **C** | One rider receives multiple simultaneous offers → never exceeds capacity | `maxObservedPerRider=2`, `capacityViolations=0` in `DispatchEngineConcurrencyTest`; `RiderCapacityReservationService` + PostgreSQL trigger `trg_enforce_rider_capacity` (`V3`) | **PASS (Unit + Schema)** |
| **D** | Rider accepts an expired offer → rejected | `DispatchEngineConcurrencyTest.expiredOfferCannotBeAcceptedAndDuplicateAcceptIsIdempotent`; `OfferService.acceptOffer` throws `ExpiredOfferCommitException` and atomically expires + releases reservation | **PASS (Unit)** |
| **E** | Two riders compete for the same order / duplicate accept | `DispatchEngineConcurrencyTest.expiredOfferCannotBeAcceptedAndDuplicateAcceptIsIdempotent`; `findByIdForUpdate` + `uq_rider_assignments_active_order` | **PASS (Unit + Schema)** |
| **F** | Rider becomes offline / offer expires during dispatch | `DispatchEngineConcurrencyTest.expirySchedulerReleasesReservationAndRedispatchesOnlyOnce`; `OfferExpiryScheduler.expirePendingOffers` atomically expires pending offers past 30s and releases reservation via `findByIdForUpdate` | **PASS (Unit)** |
| **Retry / DLQ** | Failed dispatch retries, DLQ routing & outbox backoff | `DispatchEngineConcurrencyTest.dispatchWorkerRetriesAndDeadLettersAndOutboxPublisherBacksOff` | **PASS (Unit)** |

---

## 3. PostgreSQL Final-Source-of-Truth Constraints (Verified Applied in `tomato_live`)

All migrations `V2`–`V11` are applied (`success = t`) on live PostgreSQL `17.5`:

- `uq_rider_assignments_active_order` (`V5__create_dispatch_tracking_tables.sql`) — prevents two active rider assignments for the same order.
- `uq_dispatch_offers_pending_order` (`V7__update_dispatch_offer_statuses.sql`) — prevents multiple simultaneous `PENDING` offers for the same order (replaces `uq_dispatch_offers_open_order_rider`).
- `uq_dispatch_offers_accepted_order` (`V5__create_dispatch_tracking_tables.sql`) — prevents two accepted offers for the same order.
- `trg_enforce_rider_capacity` (`V3__create_actor_tables.sql`) — PostgreSQL trigger enforcing `active_order_count <= max_concurrent_orders`.
- `uq_dispatch_batches_pending_primary` & `uq_dispatch_batches_pending_secondary` (`V8__create_dispatch_intelligence_tables.sql`) — prevents duplicate pending batch offers for an order.
- `chk_orders_total_balance` & `chk_orders_amounts_non_negative` (`V4__create_order_payment_tables.sql`) — monetary integrity constraints.
- `chk_rider_location_latitude` / `chk_rider_location_longitude` (`V5__create_dispatch_tracking_tables.sql`) — coordinate range checks (note: `DOUBLE PRECISION` used instead of PostGIS because PostGIS is not installed locally).

---

## 4. Remaining Gap

- `DispatchEngineTestcontainersIT` (`src/test/java/com/tomatolive/modules/dispatch/DispatchEngineTestcontainersIT.java`) and `PostgresSchemaTestcontainersTest` (`src/test/java/com/tomatolive/schema/PostgresSchemaTestcontainersTest.java`) **could not be executed** because Docker is not available on this macOS host.
- Multi-process worker (`8081`) vs API (`8080`) live race testing over HTTP + RabbitMQ was **not executed** in this pass (port `8081` stopped).
