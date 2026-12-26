# Live Tracking Flow (`LIVE_TRACKING_FLOW.md`)

**Date:** 2026-12-26

## Endpoints & Events

- `GET /api/orders/{id}/track` — Authenticated SSE stream (`Authorization` header via Fetch streaming in `trackingStream.js`, `Last-Event-ID` reconnect supported, bounded emitter caps `20`/order and `2000`/global).
- Events emitted via `TrackingEventBridge` (`TransactionPhase.AFTER_COMMIT`) → Redis Pub/Sub → SSE:
  - `ORDER_STATUS_CHANGED` (including `payment.succeeded` / `payment.failed` transitions!)
  - `RIDER_ASSIGNED`
  - `RIDER_LOCATION_UPDATED`
  - `ETA_UPDATED`
  - `ORDER_DELIVERED`
  - `ORDER_CANCELLED`
- In-app notifications persisted to `notifications` table (`GET /api/notifications`, `POST /api/notifications/{id}/read`).

## Tracking UI (`OrderTrackingPage.jsx` + `DeliveryTrackingMap.jsx`)

- 6-stage progress bar (`Placed → Accepted → Preparing → Ready → Picked Up → Delivered`).
- Interactive Leaflet map showing:
  - Saved delivery destination pin (`order.deliveryLatitude`, `order.deliveryLongitude`).
  - Live rider marker (`R`) **only** when real rider GPS coordinates arrive via SSE.
- Explicit `Unavailable` display when rider location or routing ETA is missing (never invents data).
- Auto-refreshes order details & timeline whenever SSE signals status change or rider assignment.
- Embedded **AI Order Support** chat calling `POST /api/support/ask` (grounded strictly in authorized backend data).
