# Razorpay Test Mode Integration (`RAZORPAY_INTEGRATION.md`)

**Date:** 2026-12-26

---

## 1. Architecture Summary

Razorpay integrates cleanly behind the existing `PaymentProviderAdapter` port without modifying or breaking the required challenge webhook contract (`POST /api/payments/webhook` with `X-Signature: t=<unix>,v1=<hex>`).

- **Flyway migration:** [V12__add_payment_provider_order_id.sql](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/resources/db/migration/V12__add_payment_provider_order_id.sql) adds `payments.provider_order_id` (`VARCHAR(191)`) with partial unique index `uq_payments_provider_order_id`. Razorpay issues `order_...` before payment and `pay_...` after completion — stored cleanly in separate columns.
- **Adapter activation:** [RazorpayPaymentProviderAdapter.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/payment/adapter/RazorpayPaymentProviderAdapter.java) activates automatically when both `RAZORPAY_KEY_ID` and `RAZORPAY_KEY_SECRET` are set. When unset, `UnconfiguredPaymentProviderAdapter` remains active (`503 PAYMENT_NOT_CONFIGURED`).
- **Two distinct signature verifiers:**
  - `WebhookSignatureVerifier` — custom challenge `X-Signature: t=<unix>,v1=<hex>` on `POST /api/payments/webhook`.
  - [RazorpaySignatureVerifier.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/payment/service/RazorpaySignatureVerifier.java) — official Razorpay checkout (`order_id|payment_id` with `keySecret`) and webhook (`X-Razorpay-Signature` on exact raw bytes with `webhookSecret`), both using constant-time `MessageDigest.isEqual`.

---

## 2. Environment Variables

Configure only in local gitignored `.env` (or your cloud secrets manager in production):

```env
RAZORPAY_KEY_ID=rzp_test_xxxxxxxxxxxx
RAZORPAY_KEY_SECRET=<server-only-secret>
RAZORPAY_WEBHOOK_SECRET=<server-only-webhook-secret>
RAZORPAY_MODE=test
```

Optional tuning:
- `RAZORPAY_API_BASE_URL` (default `https://api.razorpay.com`)
- `RAZORPAY_CONNECT_TIMEOUT_MS` (default `5000`)
- `RAZORPAY_READ_TIMEOUT_MS` (default `10000`)

**Safety guards:**
- `RAZORPAY_KEY_SECRET` and `RAZORPAY_WEBHOOK_SECRET` are **never** returned to React or logged.
- `ProductionConfigValidator` rejects partial credentials (`keyId` without `keySecret`) and rejects `RAZORPAY_MODE=test` or `rzp_test_*` keys when the `prod` profile is active.

---

## 3. API Contracts

| Method | Path | Auth | Description |
| --- | --- | --- | --- |
| `POST` | `/api/orders/{id}/payment/initiate` | Order owner / `ADMIN` | Reuses an existing `PENDING` Razorpay order for safe retry; otherwise converts backend `order.totalAmount` to paise (`× 100`, exact) and calls `POST https://api.razorpay.com/v1/orders`. Returns only public checkout metadata (`provider`, `providerOrderId`, `publicKeyId`, `amountSubunits`, `currency`, `status`). |
| `POST` | `/api/orders/{id}/payment/razorpay/verify` | Order owner / `ADMIN` | Verifies `{ razorpay_order_id, razorpay_payment_id, razorpay_signature }` using server-side `keySecret`, verifies `razorpay_order_id` belongs to `{id}`, marks `CAPTURED`, transitions `PENDING_PAYMENT → CONFIRMED`, writes `outbox_events`, and emits `OrderStatusChangedEvent` (`AFTER_COMMIT`). |
| `POST` | `/api/payments/webhooks/razorpay` | `X-Razorpay-Signature` | Raw-byte HMAC-SHA256 verification, atomic replay guard via `X-Razorpay-Event-Id` (or SHA-256 fallback) in `payment_webhook_events`, validates amount (paise) + currency + `order_id`, handles `payment.captured`, `order.paid`, and `payment.failed`. |
| `POST` | `/api/payments/webhook` | `X-Signature` | Preserved original challenge contract (unchanged). |

---

## 4. Production Requirements

- Switch to Razorpay Live Mode (`RAZORPAY_MODE=live`, `rzp_live_*` keys) and a separate live webhook secret in your secrets manager.
- Configure HTTPS webhook URL `https://api.<your-domain>/api/payments/webhooks/razorpay` in Razorpay Dashboard subscribed to `payment.captured`, `order.paid`, and `payment.failed`.
- Never place `RAZORPAY_KEY_SECRET` in `VITE_*` variables.
- Set `PAYMENT_DEV_SIMULATION_ENABLED=false` (hard-locked `false` in `application-prod.yml`).
