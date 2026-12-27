# Tomato Live — Architecture

## 1. System context

Tomato Live is a food-delivery system with three primary actors:

- **Customer:** discovers restaurants, places orders and tracks delivery.
- **Restaurant operator:** receives orders, prepares them and marks them ready.
- **Rider:** publishes availability/location, receives delivery offers and completes assigned deliveries.

The backend is a Java 21 / Spring Boot modular monolith. The React application is the user-facing client. PostgreSQL stores durable state, Redis supports fast location/heartbeat access, and RabbitMQ transports asynchronous dispatch events. The Python FastAPI service is an optional support-composition component and is not on the dispatch-critical path.

## 2. Component architecture

```mermaid
flowchart LR
    subgraph Clients
      C[Customer UI]
      R[Restaurant UI]
      D[Rider UI]
    end
    C --> API
    R --> API
    D --> API
    subgraph Backend[Spring Boot]
      API[REST API + Security]
      ORD[Order lifecycle]
      RID[Rider availability + GPS]
      OUT[Transactional outbox publisher]
      WORK[Dispatch worker]
      OFF[Offers + assignments]
      SSE[SSE tracking + ETA]
      SUP[Optional support orchestration]
    end
    API --> ORD
    API --> RID
    API --> SSE
    API --> SUP
    ORD --> PG[(PostgreSQL)]
    RID --> REDIS[(Redis)]
    ORD --> OUT
    OUT --> MQ[(RabbitMQ)]
    MQ --> WORK
    WORK --> REDIS
    WORK --> PG
    WORK --> OFF
    OFF --> PG
    SSE --> REDIS
    SSE --> PG
    SUP -. authorized evidence only .-> AI[Optional FastAPI service]
```

## 3. Dispatch sequence and reliability

```mermaid
sequenceDiagram
    participant Restaurant
    participant API as Spring Boot API
    participant DB as PostgreSQL
    participant Publisher as Outbox publisher
    participant MQ as RabbitMQ
    participant Worker as Dispatch worker
    participant Redis
    participant Rider

    Restaurant->>API: Mark order READY
    API->>DB: Update order + timeline + outbox in one transaction
    Publisher->>DB: Claim due order.ready events (SKIP LOCKED)
    Publisher->>MQ: Publish order.ready with confirmation
    Worker->>MQ: Consume order.ready
    Worker->>Redis: Find nearby riders
    Worker->>DB: Validate eligibility/capacity and persist offer
    Rider->>API: Poll pending offers
    API->>DB: Read offers for authenticated rider
    Rider->>API: Accept offer
    API->>DB: Atomically reserve capacity and create assignment
```

### Event contract

- **Event type:** `order.ready`
- **Exchange:** `tomato.dispatch.exchange`
- **Routing key:** `order.ready`
- **Consumer queue:** `tomato.dispatch.order-ready.queue`
- **Retry queue:** `tomato.dispatch.order-ready.retry.queue`
- **Dead-letter queue:** `tomato.dispatch.order-ready.dlq`

The event is written to `outbox_events` in the same PostgreSQL transaction as the order transition. The publisher claims due events using row-level locking with `SKIP LOCKED`, publishes to RabbitMQ and records publish/retry state. The worker checks the order is still ready, then filters riders by active onboarding, fresh heartbeat, online state, location/radius, eligibility and remaining capacity. It persists a time-limited offer; rider acceptance is a separate authenticated transaction.

### Failure handling

| Failure | Expected handling |
|---|---|
| API transaction rolls back | Neither ready state nor outbox event commits |
| Publisher cannot reach RabbitMQ | Outbox remains retryable with backoff/error |
| Worker encounters transient processing error | Message routes through retry queue |
| Retry budget is exhausted | Message is routed to the dispatch DLQ for inspection/replay |
| No eligible rider exists | No offer is fabricated; retry/recovery policy applies |
| Offer expires or is rejected | Offer lifecycle and subsequent dispatch follow backend policy |

Never manually insert outbox rows, offers or assignments to make a demo appear successful. Use the real customer → payment → restaurant READY → rider flow.

## 4. Data model

PostgreSQL is the durable source of truth. The principal relationships are:

```mermaid
erDiagram
    USERS ||--o| CUSTOMERS : profile
    USERS ||--o| RIDERS : profile
    USERS ||--o{ RESTAURANTS : owns
    CUSTOMERS ||--o{ ORDERS : places
    RESTAURANTS ||--o{ ORDERS : receives
    RESTAURANTS ||--o{ MENU_ITEMS : offers
    ORDERS ||--o{ ORDER_ITEMS : contains
    ORDERS ||--o{ PAYMENTS : payment
    ORDERS ||--o{ ORDER_EVENTS : timeline
    ORDERS ||--o{ OUTBOX_EVENTS : emits
    RIDERS ||--|| RIDER_AVAILABILITY : availability
    RIDERS ||--o{ RIDER_LOCATION_HISTORY : history
    ORDERS ||--o{ DISPATCH_OFFERS : offered
    RIDERS ||--o{ DISPATCH_OFFERS : receives
    ORDERS ||--o{ RIDER_ASSIGNMENTS : assigned
    RIDERS ||--o{ RIDER_ASSIGNMENTS : performs
    PAYMENTS ||--o{ PAYMENT_WEBHOOK_EVENTS : verified_by
```

### Data ownership

| Data | Store | Reason |
|---|---|---|
| Users, roles, customers, restaurants and menu | PostgreSQL | Durable business records |
| Orders, items, payments and state timeline | PostgreSQL | Transactional source of truth |
| Outbox events, offers and assignments | PostgreSQL | Recoverable workflow and auditability |
| Rider online status and recent heartbeat | PostgreSQL + Redis | Durable availability plus fast operational lookup |
| Current rider GEO index | Redis GEO | Efficient nearby-rider search |
| Rider location history | PostgreSQL | Auditable history and reporting |
| Live tracking fan-out/replay cache | Redis | Low-latency transient delivery |
| Optional support interaction audit | PostgreSQL | Traceable customer-support activity |

## 5. Key design trade-offs

1. **Modular monolith instead of microservices:** keeps domain boundaries explicit while avoiding distributed transactions and operational overhead for a small project/team.
2. **Transactional outbox + RabbitMQ:** avoids the dual-write failure where an order becomes ready but its dispatch event is lost. Delivery is asynchronous and must be idempotent.
3. **PostgreSQL as source of truth, Redis as acceleration:** Redis loss must not erase orders, assignments or audit history. Rider clients can repopulate fresh location state.
4. **Offer then accept, rather than immediate assignment:** riders receive a time-limited offer and the backend rechecks expiry/capacity when accepting.
5. **SSE for customer tracking:** one-way server-to-client updates fit order progress without requiring a bidirectional WebSocket for every client.
6. **Payment webhook verification:** payment state changes only after signature, timestamp, replay and amount/currency checks. UI state is never trusted as proof of payment.
7. **AI support is optional and isolated:** the support service receives authorized evidence only and has no direct database/broker credentials. It cannot decide dispatch or invent ETA/delay facts.

## 6. Security boundaries

- JWT authentication is required for protected operations.
- Role and resource ownership checks apply to customer, restaurant and rider operations.
- Rider GPS and offer endpoints must resolve the authenticated rider identity; a client-supplied ID alone is not authorization.
- Payment webhook uses HMAC-SHA256 verification and replay protection.
- Secrets stay in server-side environment configuration; never commit `.env` or expose secrets through `VITE_*` variables.
- Evaluation/bootstrap endpoints remain disabled by default and must not be enabled on a public production deployment.
- AI support tools are read-only, ownership-verified and return only authorized order evidence.

## 7. Operational profiles

| Profile | Role | Dispatch worker | Flyway |
|---|---|---:|---:|
| `local` | Single-process local end-to-end development | Enabled | Normal local migration config |
| `api` / `prod,api` | HTTP and SSE API process | Disabled | API/migration process |
| `worker` / `prod,worker` | Queue consumer and scheduled dispatch processing | Enabled | Disabled by default |

A deployment must run one API process and at least one worker process for asynchronous dispatch. On a constrained free-tier host, a single process can run both only when the active profile/configuration explicitly enables both; this trades isolation and capacity for lower cost. Do not infer worker health from API health.

## 8. Verification criteria

A dispatch release is verified only when all of the following are observed for the same test order:

1. Restaurant action transitions the order to `READY_FOR_PICKUP`.
2. A matching `order.ready` row is committed to `outbox_events`.
3. Publisher log confirms `OUTBOX_EVENT_PUBLISHED`.
4. Worker log confirms `ORDER_READY_CONSUMED`.
5. A `PENDING` row appears in `dispatch_offers` for an eligible rider.
6. Rider offers API returns that offer to the authenticated rider.
7. Accepting it creates one active assignment and updates rider capacity atomically.

Use [docs/LOCAL_ORDER_TO_RIDER_RUNBOOK.md](docs/LOCAL_ORDER_TO_RIDER_RUNBOOK.md) for the exact diagnostic SQL and failure-stage table.
