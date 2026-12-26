# Tomato Live — Phase 2 Report: Database, Authentication & Security

**Date:** 2026-12-25  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Maven `3.9.9`, PostgreSQL `17.5` (`tomato_live`), Redis (`127.0.0.1:6379`), RabbitMQ `4.4.2` (`127.0.0.1:5672`).

---

## 1. Database Tables & Flyway Migrations (`V2`–`V9`)

Existing applied migrations (`V2`–`V8`) were **never modified** and no database records were deleted or reset. Hibernate stays at `spring.jpa.hibernate.ddl-auto=validate`.

| Version | Script | Key Tables / Objects | Status |
| --- | --- | --- | --- |
| `V2` | `V2__create_auth_tables.sql` | `users` (UUID PK, case-insensitive unique email, role `CHECK`), `refresh_tokens` (SHA-256 hash, family rotation) | Applied (`t`) |
| `V3` | `V3__create_actor_tables.sql` | `customers`, `restaurants`, `restaurant_operating_hours`, `riders`, `rider_availability` (+ capacity triggers, lat/lng range `CHECK`) | Applied (`t`) |
| `V4` | `V4__create_order_payment_tables.sql` | `orders`, `order_items`, `payments`, `payment_webhook_events` | Applied (`t`) |
| `V5` | `V5__create_dispatch_tracking_tables.sql` | `dispatch_offers`, `rider_assignments` (partial unique active index), `rider_location_history` (lat/lng, BRIN, purge function) | Applied (`t`) |
| `V6` | `V6__create_reliability_support_tables.sql` | `order_events` (append-only trigger), `outbox_events`, `idempotency_keys`, `support_interactions` | Applied (`t`) |
| `V7` | `V7__update_dispatch_offer_statuses.sql` | Offer lifecycle constraints & pending expiry index | Applied (`t`) |
| `V8` | `V8__create_dispatch_intelligence_tables.sql` | `dispatch_decisions`, `dispatch_batches` | Applied (`t`) |
| **`V9`** | **`V9__create_audit_logs.sql`** *(new)* | **`audit_logs`** (UUID PK, `actor_user_id` FK, `actor_role`, `action`, `resource_type`, `resource_id`, `outcome`, `trace_id`, `metadata JSONB`, `created_at TIMESTAMPTZ`, indexes, append-only trigger `trg_audit_logs_immutable`) | **Applied (`t`)** |

> **PostGIS transparency note:** PostGIS is **not** installed in `/Library/PostgreSQL/17/share/postgresql/extension/` on this Mac, so PostgreSQL stores validated `DOUBLE PRECISION` coordinates while **Redis GEO** handles real-time rider proximity queries.

---

## 2. Authentication Endpoints & OpenAPI Documentation

All endpoints are served under `/api/auth` in `AuthController.java`, use DTOs (never JPA entities), return the standard 6-field `ApiErrorResponse` on errors, and are documented with `@ApiResponses` in Swagger UI at **`/docs`** (JSON at `/v3/api-docs`):

| Method & Path | Description | Auth | Responses Documented |
| --- | --- | --- | --- |
| `POST /api/auth/register` | Creates `CUSTOMER` account (client `role` ignored; BCrypt password hash; hashed refresh token) | Public | `201`, `400`, `409` |
| `POST /api/auth/login` | Verifies email + BCrypt password (constant-time dummy check for unknown email), checks `enabled` | Public | `200`, `400`, `401`, `403` |
| `POST /api/auth/refresh` | Rotates refresh token within family; reuse of revoked token revokes entire family | Public | `200`, `400`, `401`, `403` |
| `POST /api/auth/logout` | Idempotently revokes refresh token family; blocks cross-user token revocation | Optional Bearer | `204`, `400`, `403` |

---

## 3. Security & Code Changes Made in Phase 2

- **New migration & audit layer:**
  - `src/main/resources/db/migration/V9__create_audit_logs.sql`
  - `src/main/java/com/tomatolive/modules/platform/domain/AuditLog.java`
  - `src/main/java/com/tomatolive/modules/platform/repository/AuditLogRepository.java`
  - `src/main/java/com/tomatolive/modules/platform/service/AuditLogService.java`
- **Auth audit wiring:** `AuthService.java` now records `AUTH_REGISTER`, `AUTH_LOGIN` (`SUCCESS`/`FAILURE`/`DENIED`), `AUTH_REFRESH`, `AUTH_REFRESH_REUSE_DETECTED`, and `AUTH_LOGOUT` events in `audit_logs` (never storing passwords or raw tokens).
- **CORS & `AuthenticationManager`:** `SecurityConfig.java` now registers:
  - `CorsConfigurationSource` reading explicit origins from `app.security.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS`, default `http://localhost:5173,http://127.0.0.1:5173`; wildcard `*` stripped when credentials are enabled).
  - `.cors(Customizer.withDefaults())` on `SecurityFilterChain`.
  - `AuthenticationManager` bean via `AuthenticationConfiguration`.
- **Ownership guard:** Added `assertRestaurantOwnerAccess(...)` in `AuthorizationGuards.java` alongside `assertCustomerOrderAccess(...)` and `assertRiderOfferAccess(...)`.
- **Bug fix:** Fixed `EvalActorsService.java` phone generation to emit strictly decimal digits instead of hex characters.
- **OpenAPI:** Added explicit `@ApiResponses` referencing `ApiErrorResponse` schema on all 4 `AuthController` endpoints.
- **Config template:** Added `CORS_ALLOWED_ORIGINS` to `.env.example` and `application.yml`.
- **Tests updated:** `AuthServiceTest.java` (verifies `auditLogService.record` on register) and `AuthSecurityWebTest.java` (added cross-restaurant ownership checks and CORS allowed/rejected origin preflight test).

---

## 4. Verification Results (Actual Execution)

| Check | Command | Actual Result |
| --- | --- | --- |
| Clean compile + V9 migration + 24 non-Docker test suites | `mvn -B -o clean test -Dtest='!*Testcontainers*'` (JDK `21.0.12`) | **`Tests run: 78, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`1m 04s`) |
| Registration, duplicate email, login, invalid password, disabled user | `AuthServiceTest`, `AuthSecurityWebTest` | **PASS** |
| Expired JWT, invalid JWT, refresh rotation, family reuse revocation, logout | `JwtServiceTest`, `AuthServiceTest`, `AuthSecurityWebTest` | **PASS** |
| Customer, Rider, Restaurant, and Admin role & cross-user/cross-restaurant isolation | `AuthSecurityWebTest` | **PASS** |
| CORS preflight (allowed `http://localhost:5173`, rejected `https://untrusted.example`) | `AuthSecurityWebTest` | **PASS** |
| Live PostgreSQL `17.5` `ddl-auto: validate` (including `audit_logs`), Redis, RabbitMQ | `LocalInfrastructureConnectivityTest`, `TomatoLiveApplicationTests` | **PASS** |

---

## 5. Remaining Issues (For Later Phases)

- **PostGIS:** Not installed in local `/Library/PostgreSQL/17`; coordinates use `DOUBLE PRECISION` + Redis GEO.
- **Testcontainers ITs:** `PostgresSchemaTestcontainersTest` and `DispatchEngineTestcontainersIT` require Docker (unavailable on this Mac).
- **Rate limiting:** Not yet added on `/api/auth/**`, `/api/riders/*/location`, or `/api/support/ask`.
- **Warning:** `RiderLocationServiceTest.java` still compiles with `-Xlint:unchecked`.
- **Next phase (Phase 3):** Menu catalog (`V10__create_menu_items.sql`) + `OrderService` / `OrderController` (`POST /api/orders` w/ `Idempotency-Key`, `GET /api/orders/{id}`, `POST /api/orders/{id}/status`, cancellation, server-side totals, wiring `DispatchService.markOrderReadyAndEnqueue`) + payment initiation/status endpoint.
