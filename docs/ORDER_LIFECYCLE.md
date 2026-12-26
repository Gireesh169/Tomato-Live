# Tomato Live — Complete Order Lifecycle (`ORDER_LIFECYCLE.md`)

**Date:** 2026-12-26

```mermaid
flowchart LR
    P["PENDING_PAYMENT\n(contract: PLACED)"] -->|"payment.succeeded\n(HMAC webhook)"| C["CONFIRMED\n(contract: ACCEPTED)"]
    P -->|"payment.failed"| F["FAILED"]
    P -->|"CANCELLED"| X["CANCELLED"]
    C -->|"PREPARING"| PR["PREPARING"]
    C -->|"REJECTED"| RJ["REJECTED"]
    C -->|"READY"| R["READY_FOR_PICKUP\n(contract: READY)"]
    PR -->|"READY"| R
    R -->|"Rider picks up"| O["OUT_FOR_DELIVERY\n(contract: PICKED_UP)"]
    O -->|"Rider delivers"| D["DELIVERED"]
```

## Contract vs Internal Status Mapping

| Public Contract (`status`) | Internal DB (`internalStatus`) | Trigger / Actor |
| --- | --- | --- |
| `PLACED` | `PENDING_PAYMENT` | Customer `POST /api/orders` (`Idempotency-Key`) |
| `ACCEPTED` | `CONFIRMED` | Verified `payment.succeeded` webhook (or idempotent restaurant accept) |
| `PREPARING` | `PREPARING` | Restaurant owner `POST /api/orders/{id}/status` |
| `READY` | `READY_FOR_PICKUP` | Restaurant owner `POST /api/orders/{id}/status` → `DispatchService.markOrderReadyAndEnqueue` |
| `PICKED_UP` | `OUT_FOR_DELIVERY` | Assigned rider `POST /api/orders/{id}/status` → updates `rider_assignments.status = PICKED_UP` |
| `DELIVERED` | `DELIVERED` | Assigned rider `POST /api/orders/{id}/status` → updates `rider_assignments.status = DELIVERED` + releases rider capacity |
| `REJECTED` / `CANCELLED` / `FAILED` | Same | Restaurant reject / authorized cancel / verified `payment.failed` webhook |

## Event Flow & Source of Truth

1. **Order placement:** Server computes prices from `menu_items`, validates/rounds delivery coordinates (6 decimals), auto-provisions missing `customers` profile if needed, writes `orders`, `order_items`, `order_events`, and `idempotency_keys` in one transaction.
2. **Payment verification:** `PaymentWebhookService` verifies raw-body HMAC-SHA256, checks timestamp tolerance and unique event ID, marks `payments = CAPTURED`, transitions `PENDING_PAYMENT → CONFIRMED`, writes `outbox_events`, and publishes `OrderStatusChangedEvent` (`AFTER_COMMIT`).
3. **Dispatch trigger:** Marking `READY` transitions `orders`, records `ORDER_READY`, and inserts an `outbox_events` row atomically. The standalone worker (`worker` profile) consumes RabbitMQ `tomato.dispatch.order-ready.queue`.
4. **Assignment & delivery:** Offer acceptance locks offer + order (`FOR UPDATE`), creates `rider_assignments` (`uq_rider_assignments_active_order`), and reserves capacity (`trg_enforce_rider_capacity`). On `DELIVERED`, `OrderService` marks the assignment delivered and releases rider capacity atomically.
5. **Tracking & notifications:** `TrackingEventBridge` (`AFTER_COMMIT`) fans out status changes, rider assignments, and GPS updates to SSE (via Redis Pub/Sub) and persists in-app `notifications`.

## Remaining Honest Gaps

- Full live multi-process RabbitMQ + worker (`8081`) E2E run and Testcontainers ITs (`PostgresSchemaTestcontainersTest`, `DispatchEngineTestcontainersIT`) require starting the worker / Docker host.
- Real charging requires plugging a live payment gateway into `PaymentProviderAdapter`.
- Real road ETA requires configuring `ROUTING_PROVIDER_BASE_URL` (OSRM/commercial).
- Full OpenAI-backed support answers require installing `openai` in `ai-support-service/venv` and configuring `OPENAI_API_KEY` + `AI_SUPPORT_SERVICE_URL`.
