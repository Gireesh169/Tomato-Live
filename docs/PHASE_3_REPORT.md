# Tomato Live — Phase 3 Report: Order Management & Payment Integration

**Date:** 2026-12-25  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Maven `3.9.9`, PostgreSQL `17.5` (`tomato_live`), Redis (`127.0.0.1:6379`), RabbitMQ `4.4.2` (`127.0.0.1:5672`).

---

## 1. Database Schema Changes (`V10`)

Existing applied migrations (`V2`–`V9`) were **never modified** and no database records were deleted or reset. Hibernate remains on `spring.jpa.hibernate.ddl-auto=validate`.

- **New migration:** `V10__create_menu_items.sql`
  - `menu_items`: UUID PK, `restaurant_id` FK (`ON DELETE CASCADE`), `name`, `description`, `price NUMERIC(12,2) CHECK (price >= 0)`, `currency CHAR(3) CHECK (~ '^[A-Z]{3}$')`, `available BOOLEAN`, `created_at`, `updated_at`, index `idx_menu_items_restaurant_available`.
- **Existing order & payment tables reused (from `V4`, `V6`):**
  - `orders`: UUID PK, `order_number` UK, `customer_id` FK, `restaurant_id` FK, `status`, `currency`, `subtotal_amount`, `delivery_fee_amount`, `tax_amount`, `discount_amount`, `total_amount` (`chk_orders_total_balance`), immutable drop-off `delivery_latitude`/`delivery_longitude`, optimistic locking `version`.
  - `order_items`: UUID PK, `order_id` FK, `menu_item_ref`, `item_name`, `quantity`, `unit_price`, `line_total` (`chk_order_items_line_total`).
  - `order_events`: append-only immutable timeline (enforced by DB trigger `trg_order_events_immutable`).
  - `idempotency_keys`: `UNIQUE NULLS NOT DISTINCT (scope, idempotency_key, owner_user_id)` with request hash and cached response.
  - `payments`: UUID PK, `order_id` FK, `provider`, `provider_payment_id`, `status`, `amount`, `currency`, `refunded_amount`, partial unique active payment index `uq_payments_active_order`.
  - `payment_webhook_events`: `UNIQUE (provider, provider_event_id)` for atomic replay protection.

---

## 2. Implemented API Contracts

| Method & Path | Auth & Ownership | Key Contract Details |
| --- | --- | --- |
| `POST /api/orders` | `CUSTOMER` / `ADMIN` | Requires `Idempotency-Key` header. Computes totals strictly from persisted `menu_items` (never trusts client prices/totals). Stores price snapshots in `order_items`, creates `PENDING` `Payment`, records `ORDER_PLACED` timeline event + `order.placed` outbox event. Returns `201 Created` (`200 OK` on idempotent replay) with **`id`**, **`status`**, **`total`**. |
| `GET /api/orders/{id}` | Owning `CUSTOMER`, owning `RESTAURANT`, assigned `RIDER`, or `ADMIN` | Returns full order DTO with `items`, `paymentStatus`, and immutable `timeline`. |
| `POST /api/orders/{id}/status` | Role-gated (`RESTAURANT` owner, assigned `RIDER`, `CUSTOMER` cancel-only, `ADMIN`) | Validates transitions through `OrderStateMachine`. Accepts both challenge aliases (`PLACED`, `ACCEPTED`, `READY`, `PICKED_UP`, `DELIVERED`) and internal names (`PENDING_PAYMENT`, `CONFIRMED`, `READY_FOR_PICKUP`, `OUT_FOR_DELIVERY`). Requires verified `CAPTURED` payment before restaurant can accept/prepare/mark ready. Marking `READY` delegates atomically to `DispatchService.markOrderReadyAndEnqueue` (`ORDER_READY` + `order.ready` outbox). |
| `GET /api/customers/{id}/orders` | Owning `CUSTOMER` or `ADMIN` | Lists customer orders newest-first. |
| `GET /api/restaurants/{id}/orders` | Owning `RESTAURANT` or `ADMIN` | Lists restaurant orders newest-first. |
| `GET /api/orders/{id}/payment` | Owning `CUSTOMER`, owning `RESTAURANT`, or `ADMIN` | Returns real persisted payment status (never invents success). |
| `POST /api/orders/{id}/payment/initiate` | Owning `CUSTOMER` or `ADMIN` | Delegates to `PaymentProviderAdapter` (fails safely with `503 PAYMENT_NOT_CONFIGURED` when no real gateway bean is configured). |
| `POST /api/payments/webhook` | Raw-body HMAC-SHA256 (`X-Signature: t=<unix>,v1=<hex>`) | Existing verified webhook preserved unchanged. Reads `PAYMENT_WEBHOOK_SECRET` from env; constant-time compare, timestamp tolerance, atomic replay guard, amount/currency validation, transactional order confirmation + outbox. |

---

## 3. State Machine & Contract Mapping

| Challenge Contract Status | Internal DB Status | Allowed Next Transitions |
| --- | --- | --- |
| `PLACED` | `PENDING_PAYMENT` | `ACCEPTED` (`CONFIRMED`), `FAILED`, `CANCELLED` |
| `ACCEPTED` | `CONFIRMED` | `PREPARING`, `READY` (`READY_FOR_PICKUP`), `REJECTED`, `CANCELLED` |
| `PREPARING` | `PREPARING` | `READY` (`READY_FOR_PICKUP`), `CANCELLED` |
| `READY` | `READY_FOR_PICKUP` | `PICKED_UP` (`OUT_FOR_DELIVERY`), `CANCELLED` |
| `PICKED_UP` | `OUT_FOR_DELIVERY` | `DELIVERED`, `CANCELLED` |
| `DELIVERED` / `CANCELLED` / `REJECTED` / `FAILED` | Same | Terminal (no further transitions) |

---

## 4. Files Added / Modified in Phase 3

- **Added:**
  - `src/main/resources/db/migration/V10__create_menu_items.sql`
  - `src/main/java/com/tomatolive/modules/restaurant/domain/MenuItem.java`
  - `src/main/java/com/tomatolive/modules/restaurant/repository/MenuItemRepository.java`
  - `src/main/java/com/tomatolive/modules/order/repository/OrderItemRepository.java`
  - `src/main/java/com/tomatolive/modules/order/api/dto/{CreateOrderRequest,UpdateOrderStatusRequest,OrderResponse}.java`
  - `src/main/java/com/tomatolive/modules/order/service/OrderService.java`
  - `src/main/java/com/tomatolive/modules/order/api/OrderController.java`
  - `src/main/java/com/tomatolive/modules/payment/api/dto/PaymentResponse.java`
  - `src/main/java/com/tomatolive/modules/payment/service/PaymentService.java`
  - `src/main/java/com/tomatolive/modules/payment/api/PaymentController.java`
  - `src/test/java/com/tomatolive/modules/order/service/OrderServiceTest.java`
  - `src/test/java/com/tomatolive/modules/order/api/OrderControllerWebTest.java`
- **Extended:** `ApiErrorCode.java`, `CustomerRepository.java`, `RestaurantRepository.java`, `OrderStatus.java`, `Order.java`, `OrderItem.java`, `OrderEvent.java`, `OrderRepository.java`, `Payment.java`.

---

## 5. Verification Results (Actual Execution)

| Check | Command | Actual Result |
| --- | --- | --- |
| Clean compile + `V10` migration + 26 non-Docker test suites | `mvn -B -o clean test -Dtest='!*Testcontainers*'` (JDK `21.0.12`) | **`Tests run: 83, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`1m 24s`) |
| Order creation, server-side totals, price snapshot, idempotent replay, payload mismatch conflict | `OrderServiceTest`, `OrderIdempotencyTest`, `OrderControllerWebTest` | **PASS** |
| State machine, invalid transitions, payment gate, customer/restaurant/rider ownership checks | `OrderServiceTest`, `OrderStateMachineTest` | **PASS** |
| Payment webhook HMAC signature, expired timestamp, duplicate replay, wrong amount, rollback | `WebhookSignatureVerifierTest`, `PaymentWebhookServiceTest`, `PaymentWebhookWebTest` | **PASS** |
| Live PostgreSQL `17.5`, Redis, RabbitMQ connectivity & Hibernate `ddl-auto: validate` | `LocalInfrastructureConnectivityTest`, `TomatoLiveApplicationTests` | **PASS** |

---

## 6. Remaining Limitations

- **Real payment gateway adapter:** `UnconfiguredPaymentProviderAdapter` returns `503 PAYMENT_NOT_CONFIGURED` on `/payment/initiate` until a real Stripe/Razorpay adapter is wired; never fabricates charges.
- **Webhook evaluation secret:** Set `PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test` directly in your local gitignored `.env` when running evaluation webhooks (never hardcoded in source).
- **Menu CRUD & discovery endpoints:** `menu_items` table and repo are ready; restaurant discovery / menu browsing HTTP endpoints come alongside the next phases and React frontend.
- **PostGIS / Testcontainers:** PostGIS is not installed locally (`DOUBLE PRECISION` + Redis GEO in use); Testcontainers ITs require Docker.
- **Next phases:** Rider management endpoints (Phase 4), RabbitMQ confirm/return callbacks + wiring `IntelligentRiderScoringService` & SSE publishers (Phases 5–7), completing `openai` venv install & E2E AI check (Phase 8), React + Vite frontend (Phase 9).
