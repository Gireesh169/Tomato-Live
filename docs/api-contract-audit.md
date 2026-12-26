# Tomato Live — API Contract Audit

**Verified against source:** 2026-12-27  
**OpenAPI UI:** `/docs` when enabled; raw specification at `/v3/api-docs`.

This file documents implemented source contracts. Runtime availability still depends on configured infrastructure and the active Spring profile.

| Method | Path | Auth | Purpose / contract |
|---|---|---|---|
| POST | `/api/auth/register` | Public | Register customer; server assigns CUSTOMER role. |
| POST | `/api/auth/login` | Public | Authenticate and issue access/refresh tokens. |
| POST | `/api/auth/refresh` | Public | Rotate refresh token and issue new token pair. |
| POST | `/api/auth/logout` | Optional Bearer | Revoke refresh token. |
| GET | `/api/me/profile` | Authenticated | Return current account and actor profile IDs. |
| GET | `/api/restaurants` | Public | Discover restaurants. |
| GET | `/api/restaurants/{id}` | Public | Restaurant details. |
| GET | `/api/restaurants/{id}/menu` | Public | Available menu items. |
| POST | `/api/orders` | CUSTOMER | Create order using server-side menu prices; supports `Idempotency-Key`. |
| GET | `/api/orders/{id}` | Authorized owner / restaurant / rider / admin according to service guards | Retrieve order and timeline. |
| POST | `/api/orders/{id}/status` | Role and ownership guarded | Apply validated order state transition. |
| GET | `/api/customers/{id}/orders` | Customer owner / admin | List customer orders. |
| GET | `/api/restaurants/{id}/orders` | Restaurant owner / admin | List restaurant orders. |
| GET | `/api/orders/{id}/payment` | Authorized order owner | Read payment status. |
| GET | `/api/orders/{id}/payment/options` | Authorized order owner | Read configured payment provider options. |
| POST | `/api/orders/{id}/payment/initiate` | Authorized order owner | Initiate configured provider; mock adapter remains PENDING until signed webhook simulation. |
| POST | `/api/payments/webhook` | HMAC signature | Verify raw-body signature, timestamp, and replay protection before applying provider event. |
| POST | `/api/dev/payments/{orderId}/simulate` | Authenticated order owner; non-prod profile only | Simulate signed payment outcome when dev simulation is explicitly enabled. |
| GET | `/api/riders/{id}/availability` | Rider owner / admin | Read persisted availability and capacity. |
| POST | `/api/riders/{id}/availability` | Rider owner / admin | Change rider availability. |
| POST | `/api/riders/{id}/location` | Rider owner / admin | Ingest validated GPS location into Redis GEO and async history pipeline. |
| GET | `/api/riders/{id}/offers` | Rider owner / admin | List current dispatch offers. |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | Rider owner / admin | Accept offer with capacity and assignment protections. |
| POST | `/api/riders/{id}/offers/{offerId}/reject` | Rider owner / admin | Reject offer. |
| GET | `/api/riders/{id}/assignments` | Rider owner / admin | List rider assignments. |
| GET | `/api/orders/{id}/track` | Customer owner / admin | SSE tracking stream with `Last-Event-ID` replay. |
| GET | `/api/notifications` | Authenticated | Read in-app notifications. |
| POST | `/api/notifications/{id}/read` | Notification owner | Mark notification read. |
| POST | `/api/support/ask` | Customer owner / admin | Evidence-grounded AI support; AI provider can be unavailable if not configured. |
| GET | `/api/evaluation/metrics` | ADMIN | Read evaluation metrics. |
| POST | `/api/eval/actors` | Disabled by default; evaluation only | Provision test actors only when explicitly enabled; never enable in production. |
| GET | `/actuator/health` | Health endpoint policy | Health status; readiness details depend on profile/security configuration. |

## Important operational notes

- The dispatch worker is a separate Spring profile/process. An API-only process does not prove that RabbitMQ consumers and outbox publishing are running.
- Mock payment initiation does **not** mark an order paid. Use the signed development simulation endpoint only in non-production environments with the feature flag enabled.
- ETA is explicitly unavailable when no routing provider is configured; do not invent a road ETA.
- `/api/eval/actors` must remain disabled in production.
- Production/staging require a non-empty, strong `AI_SUPPORT_INTERNAL_TOKEN` on the Spring Boot service and the matching token on FastAPI. FastAPI must run with `APP_ENV=staging` or `APP_ENV=production` to enforce token authentication.
- This contract inventory is not a claim that every endpoint has passed a live cloud E2E test. See `docs/HACKATHON_PRODUCTION_AUDIT.md` and `docs/PHASE_10_REPORT.md`.
