# Tomato Live — Dispatch Algorithm & Concurrency Architecture

## 1. End-to-End Dispatch Lifecycle

```mermaid
flowchart LR
    Rest["Restaurant marks READY (POST /api/orders/{id}/status)"] --> Tx["Single DB Transaction: READY_FOR_PICKUP + ORDER_READY event + outbox_events"]
    Tx --> Outbox["DispatchOutboxPublisher (worker only, FOR UPDATE SKIP LOCKED)"]
    Outbox --> MQ["RabbitMQ: tomato.dispatch.exchange -> tomato.dispatch.order-ready.queue"]
    MQ --> Worker["DispatchWorker (4 concurrent consumers)"]
    Worker --> Geo["Redis GEO radius search (riders:geo + heartbeat filter)"]
    Geo --> Elig["RiderEligibilityService (PostgreSQL ACTIVE + ONLINE + capacity)"]
    Elig --> Reserve["RiderCapacityReservationService (atomic conditional UPDATE)"]
    Reserve --> Offer["dispatch_offers (PENDING, 30s TTL) + unique active-order index"]
    Offer -->|Accept| Assign["rider_assignments (ASSIGNED) + partial unique active index"]
    Offer -->|Reject / 30s Expiry| Release["Release reservation + re-enqueue ORDER_READY outbox"]
```

## 2. RabbitMQ Topology (`DispatchQueueConfiguration`)

- **Exchange:** `tomato.dispatch.exchange` (durable `TopicExchange`), routing key `order.ready`
- **Dead-letter Exchange:** `tomato.dispatch.dlx` (durable `DirectExchange`)
- **Queues (all durable):**
  - `tomato.dispatch.order-ready.queue` — primary work queue (`4` concurrent consumers on `worker` profile)
  - `tomato.dispatch.order-ready.retry.queue` — TTL retry queue (`x-message-ttl`, dead-letters back to `tomato.dispatch.exchange` / `order.ready`)
  - `tomato.dispatch.order-ready.dlq` — dead-letter queue after `maxRetries` (default `5`)
- **Publisher Reliability (`application.yml` + `RabbitMqConfig.java`):**
  - `publisher-confirm-type: correlated`, `publisher-returns: true`, `template.mandatory: true`
  - Registered `ConfirmCallback` & `ReturnsCallback` with Micrometer counters (`tomato.rabbitmq.publisher.confirms`, `tomato.rabbitmq.publisher.returns`) and structured error logs.

## 3. Transactional Outbox Pattern (`DispatchOutboxPublisher`)

- Order `READY` transition and `outbox_events` (`PENDING`, `event_type = 'order.ready'`) commit atomically in a single PostgreSQL transaction.
- Worker claims batches via `FOR UPDATE SKIP LOCKED` (`claimReadyEvents`), preventing duplicate publishing across multiple worker replicas.
- On broker outage: exponential backoff (`baseBackoffMs * 2^attempt`, capped at `60s`), marking `DEAD_LETTER` after `maxAttempts` (default `8`).

## 4. Candidate Discovery & Explainable Scoring

1. **Redis GEO filter:** `findNearbyOnlineRiders(lat, lon, radiusMeters, maxCandidates, minHeartbeatAt)` returns distance-sorted riders whose heartbeat is within `60s`.
2. **PostgreSQL eligibility filter:** `RiderEligibilityService` verifies `onboarding_status = 'ACTIVE'`, `status = 'ONLINE'`, fresh heartbeat, remaining capacity (`active_order_count < max_concurrent_orders`), and excludes riders already exhausted for this order.
3. **Configurable Multi-Factor Scoring (`IntelligentRiderScoringService`, `weighted-v1`):**
   - Road ETA weight: `0.35` *(neutral `0.5` with explicit `source="unavailable"` when routing provider has no data — never fabricates travel time)*
   - Distance weight: `0.20`
   - Capacity utilization weight: `0.20`
   - Historical reliability weight: `0.15` *(loaded in **one bulk SQL query** `WHERE rider_id IN (...) GROUP BY rider_id` — zero N+1)*
   - Existing workload weight: `0.10`
   - Decisions and weights can be persisted to `dispatch_decisions` for auditability.

## 5. Concurrency Safety Guarantees (PostgreSQL Source of Truth)

| Failure Mode | Protection Layer |
| --- | --- |
| Double active order assignment | Partial unique index `uq_rider_assignments_active_order ON rider_assignments (order_id) WHERE status IN ('ASSIGNED', 'PICKED_UP')` + row lock |
| Duplicate pending offer | Partial unique index `uq_dispatch_offers_pending_order ON dispatch_offers (order_id) WHERE status = 'PENDING'` |
| Rider capacity overflow | Atomic conditional reservation + DB triggers `trg_enforce_rider_capacity` & `trg_enforce_rider_max_capacity_decrease` (`FOR SHARE` lock) |
| Late / duplicate offer accept | `OfferService.acceptOffer` locks offer & order; rejects expired offers (`409 OFFER_EXPIRED`), returns idempotent response on duplicate accept |
| Concurrent expiry sweep | `OfferExpiryScheduler` runs atomic `markExpiredIfStillPending`; only winning thread (`updated == 1`) releases capacity & re-enqueues |
| API accidentally consuming queues | `matchIfMissing = false` on `DispatchOutboxPublisher`, `DispatchWorker`, `OfferExpiryScheduler` (only `worker` profile sets `worker-enabled: true`) |
