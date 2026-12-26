# Tomato Live — Mandatory API Contract Audit

All endpoints below are documented via OpenAPI 3 / Swagger UI at **`/docs`** (raw JSON at `/v3/api-docs`).

| Method | Path | Auth | Required Headers | Request Format | Response Format | Status |
| --- | --- | --- | --- | --- | --- | --- |
| `POST` | `/api/auth/register` | Public | `Content-Type: application/json` | `{ email, password, fullName }` (client `role` ignored; always `CUSTOMER`) | `{ tokenType, accessToken, accessTokenExpiresAt, refreshToken, refreshTokenExpiresAt, user }` | Implemented & Tested |
| `POST` | `/api/auth/login` | Public | `Content-Type: application/json` | `{ email, password }` | Same as register | Implemented & Tested |
| `POST` | `/api/auth/refresh` | Public | `Content-Type: application/json` | `{ refreshToken }` | Rotated token pair + user | Implemented & Tested |
| `POST` | `/api/auth/logout` | Public / Optional Bearer | `Content-Type: application/json` | `{ refreshToken }` | `204 No Content` | Implemented & Tested |
| `POST` | `/api/payments/webhook` | HMAC Signature | `X-Signature: t=<unix>,v1=<hex_hmac_sha256>` | `{ id, type, data: { order_id, amount, ... } }` | `{ status, eventId, orderId, paymentId }` | Implemented & Tested |
| `POST` | `/api/riders/{id}/location` | `ROLE_RIDER` (owner) | `Authorization: Bearer <jwt>` | `{ latitude, longitude, timestamp, sequenceNumber, ... }` | `{ riderId, status, sequenceNumber, recordedAt, serverReceivedAt, queuedForHistory }` | Implemented & Tested |
| `GET` | `/api/riders/{id}/offers` | `ROLE_RIDER` (owner) / `ADMIN` | `Authorization: Bearer <jwt>` | Query `?includeHistory=false` | `{"offers":[{"offer_id":"...","order_id":"..."}]}` | **Updated & Verified** |
| `POST` | `/api/riders/{id}/offers/{offerId}/accept` | `ROLE_RIDER` (owner) / `ADMIN` | `Authorization: Bearer <jwt>` | Empty | `{ offerId, orderId, riderId, assignmentId, offerStatus, assignmentStatus, acceptedAt, idempotentReplay }` | Implemented & Tested |
| `POST` | `/api/riders/{id}/offers/{offerId}/reject` | `ROLE_RIDER` (owner) / `ADMIN` | `Authorization: Bearer <jwt>` | Empty | `OfferResponse` | Implemented & Tested |
| `GET` | `/api/orders/{id}/track` | `ROLE_CUSTOMER` (owner) / `ADMIN` | `Authorization: Bearer <jwt>`, optional `Last-Event-ID` | SSE stream | `text/event-stream` (`ORDER_STATUS_CHANGED`, `RIDER_ASSIGNED`, `RIDER_LOCATION_UPDATED`, `ETA_UPDATED`, `ORDER_DELIVERED`, `heartbeat`) | Implemented & Tested |
| `POST` | `/api/support/ask` | `ROLE_CUSTOMER` (owner) / `ADMIN` | `Authorization: Bearer <jwt>` | `{ orderId, question }` | `{ interactionId, orderId, question, intent, answer, delayClassification, toolExecutions, grounded, aiProviderAvailable, provider }` | Implemented & Tested |
| `POST` | `/api/eval/actors` | Disabled by default (`EVAL_ACTORS_ENABLED=true` only) | `Content-Type: application/json` | `{"riders":2,"restaurants":1,"customers":2,"near":{"lat":16.5,"lng":80.6},"rider_capacity":2}` | `{"riders":[{"id":"...","token":"...","capacity":2}],"restaurants":[{"id":"...","token":"..."}],"customers":[{"id":"...","token":"..."}]}` | **Implemented & Verified** |
| `GET` | `/api/evaluation/metrics` | `ROLE_ADMIN` | `Authorization: Bearer <jwt>` | Empty | PostgreSQL invariant counters | Implemented & Tested |
| `GET` | `/actuator/health` | Public | — | — | Actuator health JSON (`db`, `postgis`, `redis`, `rabbit`, probes) | Implemented |
| `GET` | `/docs` | Public | — | — | Swagger UI (OpenAPI 3) | Implemented |

## Security Audit Note on `POST /api/eval/actors`

- Property `app.eval.actors-enabled` binds to `${EVAL_ACTORS_ENABLED:false}`.
- When `false` (default): neither `EvalActorsController` nor `EvalActorsService` is registered in the Spring context, **and** `SecurityConfig` applies `.requestMatchers("/api/eval/actors").denyAll()`.
- When `true` (evaluation environment only): creates real persisted `users`, `riders` (+ `ONLINE` `rider_availability` with requested `max_concurrent_orders`), `restaurants`, and `customers` rows with valid signed JWTs. Never enable in production.

## Gap Noted

- Customer-facing order creation (`POST /api/orders`) and restaurant-facing `READY` (`POST /api/orders/{id}/ready`) HTTP controllers are not yet wired (the underlying `OrderStateMachine`, `IdempotencyService`, and `DispatchService.markOrderReadyAndEnqueue` are implemented and tested).
