# Payment Testing Guide (`PAYMENT_TESTING_GUIDE.md`)

**Date:** 2026-12-26

---

## 1. Automated Payment Tests

Run targeted payment tests:

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home
mvn test -Dtest=WebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookWebTest,MockPaymentProviderAdapterTest
```

Covered scenarios:
- `MockPaymentProviderAdapter` generates unique `mock_order_*` IDs, always returns `PENDING`, rejects zero/negative amounts, and refuses to fabricate refunds (`503 PAYMENT_NOT_CONFIGURED`).
- `PaymentService.initiatePayment` uses the persisted backend order amount, persists the `PENDING` `Payment` row with `provider_order_id`, reuses it on retry, and rejects unauthorized customers (`403`).
- `ProductionConfigValidator` blocks `PAYMENT_PROVIDER_NAME=mock` and `PAYMENT_DEV_SIMULATION_ENABLED=true` in both `prod` and `staging`.
- `WebhookSignatureVerifierTest`, `PaymentWebhookServiceTest`, and `PaymentWebhookWebTest` verify raw-body HMAC-SHA256 verification, timestamp tolerance, replay prevention, amount/currency mismatch rejection, and concurrent duplicate webhook safety.

---

## 2. Local Mock Payment Workflow (End-to-End)

1. Set in your local gitignored `.env`:
   ```env
   PAYMENT_PROVIDER_NAME=mock
   PAYMENT_DEV_SIMULATION_ENABLED=true
   ```
   Keep your existing `PAYMENT_WEBHOOK_SECRET` in `.env` (never expose it to React).
2. Restart Spring Boot (`mvn spring-boot:run -Dspring-boot.run.profiles=api`).
3. Place an order on `http://127.0.0.1:5173/cart` → redirects to `/orders/{id}` (`PENDING_PAYMENT`).
4. Click **Initiate Payment** → calls `POST /api/orders/{id}/payment/initiate`.
   - Returns `{ provider: "mock", providerOrderId: "mock_order_...", status: "PENDING" }`.
   - Order **remains `PENDING_PAYMENT`**.
5. Click **Dev: Simulate Paid Webhook** (or **Dev: Simulate Failed Webhook**) → calls `POST /api/dev/payments/{orderId}/simulate?outcome=succeeded|failed`.
   - Backend signs raw bytes with `PAYMENT_WEBHOOK_SECRET` and runs `PaymentWebhookService.processWebhook(...)`.
   - On `succeeded`: `payments.status = CAPTURED`, `orders.status = CONFIRMED`, `outbox_events` row written, SSE pushes live update.
   - On `failed`: `payments.status = FAILED`, `orders.status = FAILED`, blocks restaurant preparation/dispatch.

---

## 3. Manual Signed Webhook Test (`curl`)

```bash
SECRET="$PAYMENT_WEBHOOK_SECRET"
ORDER_ID="<order-uuid>"
AMOUNT="620.00"
TS=$(date +%s)
BODY="{\"id\":\"manual-evt-1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"$ORDER_ID\",\"amount\":$AMOUNT,\"currency\":\"INR\"}}"
SIG=$(printf "%s.%s" "$TS" "$BODY" | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $2}')

curl -i -X POST http://127.0.0.1:8080/api/payments/webhook \
  -H "Content-Type: application/json" \
  -H "X-Signature: t=$TS,v1=$SIG" \
  -d "$BODY"
```

Verify failure cases:
- Tampered body or wrong signature → `401 INVALID_WEBHOOK_SIGNATURE`.
- Expired timestamp → `401 WEBHOOK_TIMESTAMP_EXPIRED`.
- Replayed event ID → `200 {"status":"duplicate",...}` with no double charge or duplicate event.
