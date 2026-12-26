# Payment Testing Guide (`PAYMENT_TESTING_GUIDE.md`)

**Date:** 2026-12-26

---

## 1. Automated Tests (No Live Charges)

Run all payment tests (mocked HTTP, zero real Razorpay calls):

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home
mvn test -Dtest=WebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookWebTest,RazorpayIntegrationTest
```

Covered scenarios:
- Exact INR → paise conversion (`620.00` → `62000`, `199.50` → `19950`) and rejection of zero/negative/sub-paisa values.
- Mocked Razorpay `POST /v1/orders` creation, zero secret exposure in DTO/toString, response amount mismatch (`502`), and provider timeout (`502`).
- Duplicate `initiatePayment` reuses existing `PENDING` Razorpay order without calling provider again.
- Valid vs invalid Razorpay Checkout signature, and cross-order `razorpay_order_id` spoofing rejection (`403`).
- Official Razorpay webhook signature verification, duplicate webhook atomic skip, `payment.captured` confirmation + outbox, and `payment.failed` blocking order confirmation.
- Production validator rejecting `RAZORPAY_MODE=test` / `rzp_test_*` keys and partial credentials.
- Preserved custom challenge `X-Signature` webhook tests (`WebhookSignatureVerifierTest`, `PaymentWebhookServiceTest`, `PaymentWebhookWebTest`).

---

## 2. Manual Razorpay Test Mode Walkthrough

1. Create a Razorpay account and switch the Dashboard to **Test Mode**.
2. Generate Test API Keys (`rzp_test_*`) and add to your local gitignored `.env`:
   ```env
   RAZORPAY_KEY_ID=rzp_test_xxxxxxxxxxxx
   RAZORPAY_KEY_SECRET=<your-test-key-secret>
   RAZORPAY_WEBHOOK_SECRET=<your-test-webhook-secret>
   RAZORPAY_MODE=test
   ```
3. Restart Spring Boot (`mvn spring-boot:run -Dspring-boot.run.profiles=api`) so Flyway applies `V12__add_payment_provider_order_id.sql` and registers `RazorpayPaymentProviderAdapter`.
4. Place an order on `http://127.0.0.1:5173/cart` → navigates to `/orders/{id}` (`PENDING_PAYMENT`).
5. Click **Initiate Payment** → opens Razorpay Test Checkout modal using public `keyId` and `order_...`.
6. Complete a test payment using Razorpay's official test UPI (`success@razorpay`) or test card from Razorpay's docs (never real card details).
7. Frontend sends `{ razorpay_order_id, razorpay_payment_id, razorpay_signature }` to `POST /api/orders/{id}/payment/razorpay/verify`.
8. Verify PostgreSQL:
   - `payments`: `provider = 'razorpay'`, `provider_order_id = 'order_...'`, `provider_payment_id = 'pay_...'`, `status = 'CAPTURED'`.
   - `orders`: `status = 'CONFIRMED'`.
   - `outbox_events`: `payment.succeeded` row inserted.

---

## 3. Local Webhook Testing

Use a tunnel (e.g., `ngrok` or Cloudflare Tunnel) pointing to `http://127.0.0.1:8080`, and configure the Razorpay Test Webhook URL as:
```text
https://<your-tunnel-host>/api/payments/webhooks/razorpay
```
with your exact `RAZORPAY_WEBHOOK_SECRET`. Subscribe to `payment.captured`, `order.paid`, and `payment.failed`.

Verify failure scenarios:
- Closing the checkout modal leaves order in `PENDING_PAYMENT`.
- Simulating a failed payment leaves `payments.status = FAILED` and blocks restaurant preparation/dispatch.
- Sending an altered raw body or wrong `X-Razorpay-Signature` returns `401 INVALID_WEBHOOK_SIGNATURE`.
