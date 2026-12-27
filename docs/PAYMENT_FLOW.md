# Payment Flow (`PAYMENT_FLOW.md`)

**Date:** 2026-12-26

---

## 1. Architecture & Providers

Tomato Live routes payment initiation through the `PaymentProviderAdapter` port:

- **Local Development (`!prod & !staging` + `PAYMENT_PROVIDER_NAME=mock`):** [MockPaymentProviderAdapter.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/payment/adapter/MockPaymentProviderAdapter.java) generates a unique `mock_order_<uuid>` ID and **always returns `PENDING`**. It never marks an order paid during initiation and never fabricates refund success.
- **Unconfigured / Production Default:** [UnconfiguredPaymentProviderAdapter.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/payment/adapter/UnconfiguredPaymentProviderAdapter.java) fails safely with `503 PAYMENT_NOT_CONFIGURED` until a real external payment gateway adapter is implemented.
- **Safety Lock:** `mock` remains forbidden in `prod` and `staging`. A separate no-charge `demo` adapter is available only when a dedicated `prod` demo deployment explicitly sets `APP_DEMO_MODE=true`, `PAYMENT_PROVIDER_NAME=demo`, and `PAYMENT_DEV_SIMULATION_ENABLED=true`. Staging never exposes the simulator; ordinary production remains disabled by default. Demo initiation creates only a `PENDING` payment reference and completion still requires the authenticated signed webhook simulation endpoint. No real money is collected.

---

## 2. Endpoints

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `GET` | `/api/orders/{id}/payment` | Order owner / `ADMIN` | Inspect current payment record & status (includes generic `providerOrderId`). |
| `POST` | `/api/orders/{id}/payment/initiate` | Order owner / `ADMIN` | Uses backend `order.totalAmount`; reuses any existing `PENDING` provider order for safe retry; returns `{ provider, providerOrderId, providerPaymentId, currency, clientSecret, status }`. |
| `POST` | `/api/payments/webhook` | HMAC `X-Signature` | Required contract webhook (`t=<unix>,v1=<hex_hmac_sha256>`). |
| `POST` | `/api/dev/payments/{orderId}/simulate?outcome=succeeded\|failed` | Owning customer / `ADMIN` | Local simulation outside prod/staging when enabled; dedicated production demo only with `APP_DEMO_MODE=true`, provider `demo`, and `PAYMENT_DEV_SIMULATION_ENABLED=true`. Signs exact raw bytes using `PAYMENT_WEBHOOK_SECRET` and executes `PaymentWebhookService.processWebhook(...)`. |

---

## 3. Security Guarantees

- Raw request bytes are preserved before JSON parsing.
- HMAC-SHA256 verified with constant-time comparison and timestamp tolerance (`PT5M`).
- Duplicate/replayed `provider_event_id` ignored atomically via `ON CONFLICT DO NOTHING`.
- Order amount and currency validated strictly against PostgreSQL `orders`.
- Never trusts a frontend button click as proof of payment.
- `PAYMENT_WEBHOOK_SECRET` stays strictly on the backend; never expose it to React.
- `payment.succeeded` / `payment.failed` emit `OrderStatusChangedEvent` (`AFTER_COMMIT`) for live SSE updates and in-app notifications.

---

## 4. Local Development Configuration

Add to your local gitignored `.env` (never in `prod` or `staging`):

```env
PAYMENT_PROVIDER_NAME=mock
PAYMENT_DEV_SIMULATION_ENABLED=true
PAYMENT_WEBHOOK_SECRET=<your-local-secret>
```


## 5. Dedicated Deployed Demo Configuration

For an isolated public demo backend (not a real customer/payment environment), configure:

```env
SPRING_PROFILES_ACTIVE=prod,api
APP_DEMO_MODE=true
PAYMENT_PROVIDER_NAME=demo
PAYMENT_DEV_SIMULATION_ENABLED=true
PAYMENT_WEBHOOK_SECRET=<dedicated-demo-secret-at-least-16-characters>
```

Keep the normal production backend on the defaults:

```env
APP_DEMO_MODE=false
PAYMENT_PROVIDER_NAME=default
PAYMENT_DEV_SIMULATION_ENABLED=false
```

The demo adapter returns a pending reference only and never contacts a payment gateway or moves money. A customer can simulate only their own order, and the backend still verifies its internally generated HMAC webhook through the normal webhook service. Staging rejects demo mode. Use a separate database and secrets for the public demo instance; do not point it at production customer/order data.
