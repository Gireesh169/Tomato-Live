# Tomato Live — Real-Time Tracking, SSE & ETA Architecture

## 1. End-to-End Event Flow

```mermaid
flowchart LR
    OrderSvc["OrderService (status updates)"] -->|AFTER_COMMIT| Bridge["TrackingEventBridge"]
    OfferSvc["OfferService (offer accepted)"] -->|AFTER_COMMIT| Bridge
    LocSvc["RiderLocationService (GPS ping accepted)"] -->|AFTER_COMMIT| Bridge
    Bridge --> TrackSvc["OrderTrackingService"]
    Bridge --> NotifSvc["NotificationService (in-app V11)"]
    TrackSvc --> RedisPub["Redis Pub/Sub + Replay Buffer (TTL 30m, cap 50)"]
    RedisPub --> Sub["TrackingRedisSubscriber (all API instances)"]
    Sub --> Reg["OrderTrackingRegistry (per-order cap 20, global cap 2000)"]
    Reg -->|SSE text/event-stream| Client["Authorized Customer Client (GET /api/orders/{id}/track)"]
```

## 2. SSE Contract & Security

- **Endpoint:** `GET /api/orders/{id}/track` (`produces = text/event-stream`)
- **Auth:** JWT Bearer (`ROLE_CUSTOMER` owning order, or `ROLE_ADMIN`). Other customers receive `403 ACCESS_DENIED`.
- **Reconnection:** Supports `Last-Event-ID` header, replaying missed events from the bounded Redis replay buffer before resuming live updates.
- **Heartbeats:** Periodic `heartbeat` events every `15s` (`TRACKING_HEARTBEAT_INTERVAL_MS`).
- **Connection caps:** `20` emitters per order and `2000` global emitters per instance (`429 Too Many Requests` when exceeded).
- **Terminal cleanup:** Publishing `DELIVERED`, `CANCELLED`, or `REJECTED` evicts the cached ETA and calls `registry.closeOrder(orderId)` to close open emitters cleanly.
- **Event types:** `ORDER_STATUS_CHANGED`, `RIDER_ASSIGNED`, `RIDER_LOCATION_UPDATED`, `ETA_UPDATED`, `ORDER_DELIVERED`, `ORDER_CANCELLED`, `heartbeat`.

## 3. ETA Calculation & Confidence

- Uses `RoutingProvider` (`OsrmRoutingProvider`) behind `ROUTING_PROVIDER_BASE_URL`.
- Never invents road travel duration from straight-line distance: when routing data is missing, timed out, or unconfigured, returns explicit `status = "UNAVAILABLE"` with reason.
- Cached in Redis (`ETA_CACHE_TTL`, default `60s`) and recalculated only when the rider moves materially (`>= 75m`).
- `EtaConfidenceEngine` supports explainable confidence levels (`HIGH`, `MEDIUM`, `LOW`) factoring in restaurant preparation time remaining and rider speed variance.

## 4. In-App Notifications (`V11`)

- Table: `notifications` (UUID PK, `recipient_user_id` FK, `order_id` FK, `event_type`, `title`, `message`, `read_at`, `created_at`).
- API: `GET /api/notifications`, `POST /api/notifications/{id}/read`.
- Strictly **in-app only** — does not claim SMS, email, or push delivery.
