# Local Order-to-Rider Dispatch Runbook

This runbook describes the current implementation in the repository. It is the operational checklist for verifying one order from restaurant preparation through rider offer creation.

## 1. Services required for dispatch

| Service | Required | Purpose |
| --- | --- | --- |
| PostgreSQL | Yes | Orders, outbox events, offers, assignments and availability |
| Redis | Yes | Rider GEO index and live location |
| RabbitMQ | Yes | Asynchronous `order.ready` delivery to the dispatch worker |
| Spring Boot | Yes | Order API, outbox publisher and dispatch consumer |
| React frontend | Yes | Restaurant and rider dashboards |
| FastAPI AI support | No | Optional customer support composition only |
| OpenAI API key | No | Not used by order dispatch |

AI support is deliberately outside the dispatch-critical path. A missing AI URL, Python dependency or OpenAI key must not prevent order assignment.

## 2. Start local infrastructure

Start PostgreSQL, Redis and RabbitMQ using the local services already installed on the development machine. Confirm that the database `tomato_live` is reachable and that Redis and RabbitMQ accept connections.

## 3. Start Spring Boot with the local profile

The default profile has `app.dispatch.worker-enabled=false`. For a single-process local run, activate the existing `local` profile, which enables the outbox publisher and RabbitMQ consumer in the API process.

From the repository root:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

Verify the startup log says:

```
The following 1 profile is active: "local"
```

Do not assume dispatch is running just because the API answers on port 8080. If using the separate `api` and `worker` profiles instead, both processes must be running; the frontend must still call the API on port 8080.

## 4. Start the React frontend

In a second terminal:

```bash
cd frontend
npm install
npm run dev
```

Open the Vite URL (normally `http://127.0.0.1:5173`). Sign in using the appropriate customer, restaurant and rider accounts.

## 5. Required order lifecycle

Use a paid test order. The supported path is:

1. Customer places an order: internal status `PENDING_PAYMENT`; outbox event `order.placed`.
2. Verified payment webhook succeeds: internal status becomes `CONFIRMED`; outbox event `payment.succeeded`.
3. Restaurant owner selects **Start Preparing**: status becomes `PREPARING`.
4. Restaurant owner selects **Mark READY**: status becomes `READY_FOR_PICKUP`; the same database transaction records an `ORDER_READY` timeline event and `order.ready` outbox event.
5. The local-profile outbox publisher publishes `order.ready` to RabbitMQ.
6. The dispatch consumer checks fresh rider availability, Redis GEO proximity, eligibility and capacity, then creates a pending rider offer.
7. The rider dashboard polls its offers endpoint and displays the pending offer.

The admin dashboard's `ACCEPTED` label maps to the backend's `CONFIRMED` state. `ACCEPTED` alone does not create a dispatch offer. The restaurant must mark the order ready.

## 6. Diagnostic SQL

Inspect recent order lifecycle states:

```sql
SELECT id, order_number, status, created_at, updated_at
FROM public.orders
ORDER BY created_at DESC
LIMIT 10;
```

Inspect the order-ready outbox event and publisher result:

```sql
SELECT event_type, status, attempt_count, next_attempt_at,
       published_at, last_error, created_at, aggregate_id, payload
FROM public.outbox_events
WHERE event_type IN ('order.ready', 'order.placed', 'payment.succeeded')
ORDER BY created_at DESC
LIMIT 30;
```

Inspect rider heartbeat freshness (the actual schema uses `status`, not `is_online`):

```sql
SELECT rider_id, status, active_order_count, last_heartbeat_at,
       updated_at, NOW() - last_heartbeat_at AS heartbeat_age
FROM public.rider_availability
ORDER BY updated_at DESC;
```

Inspect offers (the primary persisted evidence that a rider offer was created):

```sql
SELECT id, order_id, rider_id, status, distance_meters,
       offered_at, expires_at, responded_at
FROM public.dispatch_offers
ORDER BY offered_at DESC
LIMIT 30;
```

The `dispatch_batches` and `dispatch_decisions` tables are not prerequisites for the basic one-order offer flow. Do not use their emptiness alone to conclude the RabbitMQ worker is broken.

## 7. Interpret the first missing stage

| Observation | Next component to inspect |
| --- | --- |
| Order remains `CONFIRMED` | Restaurant dashboard action, request response and authorization/payment gate |
| Order is `READY_FOR_PICKUP`, but no `order.ready` outbox row | `OrderService.updateStatus` / `DispatchService.markOrderReadyAndEnqueue` transaction and server logs |
| `order.ready` is `PENDING` or `FAILED` | Local profile, outbox publisher logs, RabbitMQ connectivity and `last_error` |
| `order.ready` is `PUBLISHED`, but no offer | RabbitMQ consumer logs, rider heartbeat freshness, Redis GEO membership, search radius and eligibility |
| Offer exists, but rider UI is empty | Rider identity/profile, offers API response, authentication and frontend polling |

Do not manually insert outbox rows, offers, assignments, or update order/rider statuses in SQL. Use the application workflows so state transitions, audit events and outbox records remain consistent.

## 8. AI support service

FastAPI is used only for optional evidence-grounded customer support at `POST /api/support/ask`. It is not involved in order-ready events, RabbitMQ, rider selection or offer creation.

Run it only when testing AI support. Configure `AI_SUPPORT_SERVICE_URL=http://localhost:8000` in the root local environment and provide the optional internal token consistently on both services. To use OpenAI-generated phrasing, install `ai-support-service/requirements.txt` and configure `OPENAI_API_KEY` plus `LLM_PROVIDER=openai` in the AI service's ignored local `.env`. Without a configured provider, the Spring Boot support module should use its evidence-grounded fallback.

Never commit API keys, JWT secrets, payment webhook secrets or internal service tokens.
