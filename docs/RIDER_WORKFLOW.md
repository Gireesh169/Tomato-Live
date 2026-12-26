# Rider Workflow (`RIDER_WORKFLOW.md`)

**Date:** 2026-12-26

## Endpoints

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `POST` | `/api/riders/{id}/availability` | Owning `RIDER` / `ADMIN` | Toggle `ONLINE` / `OFFLINE` / `BUSY` |
| `POST` | `/api/riders/{id}/location` | Owning `RIDER` | Send live GPS ping (`latitude`, `longitude`, `timestamp`, `sequenceNumber`) → Redis GEO + batched history |
| `GET` | `/api/riders/{id}/offers` | Owning `RIDER` | Returns `{"offers":[{"offer_id":"...","order_id":"..."}]}` (30s expiry) |
| `POST` | `/api/riders/{id}/offers/{offerId}/accept` | Owning `RIDER` | Atomic lock + capacity reservation + `rider_assignments` insert |
| `POST` | `/api/riders/{id}/offers/{offerId}/reject` | Owning `RIDER` | Rejects offer and releases capacity |
| `GET` | `/api/riders/{id}/assignments` | Owning `RIDER` / `ADMIN` | Active & historical deliveries with pickup/drop-off addresses & coordinates |
| `POST` | `/api/orders/{id}/status` | Assigned `RIDER` | `PICKED_UP` (updates `rider_assignments.picked_up_at`) → `DELIVERED` (updates `completed_at` + releases capacity) |

## Dashboard (`RiderDashboardPage.jsx`)

- Toggle **Go ONLINE / Go OFFLINE** (starts/stops real `navigator.geolocation.watchPosition`).
- Accept/reject incoming offers (`30s` expiry window).
- View **Active** and **History** deliveries with OpenStreetMap navigation links for both pickup and drop-off, **Confirm Pickup**, and **Mark Delivered**.
