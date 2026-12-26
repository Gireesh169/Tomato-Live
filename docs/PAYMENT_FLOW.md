# Payment Flow (`PAYMENT_FLOW.md`)

**Date:** 2026-12-26

## Endpoints

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `GET` | `/api/orders/{id}/payment` | Order owner / `ADMIN` | Inspect current payment record & status |
| `POST` | `/api/orders/{id}/payment/initiate` | Order owner / `ADMIN` | Calls configured `PaymentProviderAdapter` (returns `503 PAYMENT_NOT_CONFIGURED` until a real gateway is wired) |
| `POST` | `/api/payments/webhook` | HMAC `X-Signature` | Required contract webhook (`t=<unix>,v1=<hex_hmac_sha256>`) |
| `POST` | `/api/dev/payments/{orderId}/simulate?outcome=succeeded\|failed` | Order owner / `ADMIN` | **Local-dev only** (`@Profile("!prod & !staging")` + `PAYMENT_DEV_SIMULATION_ENABLED=true`). Signs exact raw bytes using `PAYMENT_WEBHOOK_SECRET` and runs `PaymentWebhookService.processWebhook(...)`. |

## Security Guarantees

- Raw request bytes are preserved before JSON parsing.
- HMAC-SHA256 verified with constant-time comparison and timestamp tolerance (`PT5M`).
- Duplicate/replayed `provider_event_id` ignored atomically via `ON CONFLICT DO NOTHING`.
- Order amount and currency validated against PostgreSQL `orders`.
- Never trusts a frontend button click as proof of payment.
- `payment.succeeded` / `payment.failed` emit `OrderStatusChangedEvent` (`AFTER_COMMIT`) for live SSE + customer notification.

## Local Dev Simulation Setup

Add to local gitignored `.env` (never in `prod`/`staging`, where it is hardcoded `false`):
```env
PAYMENT_DEV_SIMULATION_ENABLED=true
```
Restart Spring Boot, then open `/orders/{id}` and click **Dev: Simulate Paid Webhook** (or **Failed**).
