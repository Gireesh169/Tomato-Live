# Restaurant Workflow (`RESTAURANT_WORKFLOW.md`)

**Date:** 2026-12-26

## Endpoints

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `GET` | `/api/restaurants/{id}/orders` | Owning `RESTAURANT` / `ADMIN` | List restaurant orders with items & delivery details |
| `POST` | `/api/orders/{id}/status` | Owning `RESTAURANT` / `ADMIN` | Transition order (`PREPARING`, `READY`, `REJECTED`, idempotent `ACCEPTED`) |
| `GET` | `/api/restaurants/{id}/menu/manage` | Owning `RESTAURANT` / `ADMIN` | Manage all menu items |
| `POST`/`PUT`/`PATCH`/`DELETE` | `/api/restaurants/{id}/menu/**` | Owning `RESTAURANT` / `ADMIN` | Menu CRUD & availability |

## Dashboard (`RestaurantDashboardPage.jsx`)

- **Incoming Paid** tab: paid (`CAPTURED`) active orders ready for preparation.
- **All Active** tab: includes `PENDING_PAYMENT` orders clearly marked *"Awaiting verified payment before preparation"*.
- **History** tab: delivered/rejected/cancelled/failed orders.
- **Menu** tab: reusable `MenuManager` component.
- Clicking **Mark READY** calls `POST /api/orders/{id}/status {"status": "READY"}`, which invokes `DispatchService.markOrderReadyAndEnqueue` inside the same database transaction (persisting `ORDER_READY` + `outbox_events`).
