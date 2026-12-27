# Tomato Live

**Tomato Live** is a full-stack food-delivery platform focused on reliable order dispatch and live delivery tracking. It connects customers, restaurants, and riders through a React frontend and a Java Spring Boot backend.

The core engineering problem is turning a restaurant's **READY** order into a safe, auditable rider offer while keeping order state, rider availability, and live location consistent.

## Project at a glance

| Layer | Technology | Responsibility |
|---|---|---|
| Frontend | React 18, Vite, React Router, Leaflet | Customer, restaurant, rider experiences and map views |
| Backend | Java 21, Spring Boot 3.5, Spring Security | REST APIs, business rules, authentication and authorization |
| Database | PostgreSQL, Flyway | Durable business records, order lifecycle, outbox and audit history |
| Live location/cache | Redis GEO, heartbeat and Pub/Sub | Nearby rider lookup and live tracking state |
| Messaging | RabbitMQ | Asynchronous order-ready dispatch, retries and dead-letter handling |
| Optional support | Python FastAPI | Evidence-grounded customer support; not required for dispatch |

## Core user journeys

1. **Customer:** register/sign in, browse restaurants/menu, place an order, follow order status and delivery progress.
2. **Restaurant:** view incoming orders, start preparation, mark an order ready for pickup.
3. **Rider:** go online, send GPS/heartbeat updates, receive a time-limited offer, accept/reject and update delivery progress.
4. **Platform:** authenticate and authorize requests, validate state transitions, record an immutable timeline, dispatch eligible orders and expose health/metrics.

## Dispatch lifecycle

```mermaid
flowchart TD
    A[Customer places order] --> B[Payment is verified]
    B --> C[Restaurant starts preparation]
    C --> D[Restaurant marks READY]
    D --> E[Order + order.ready outbox event committed]
    E --> F[Outbox publisher sends event to RabbitMQ]
    F --> G[Dispatch worker consumes event]
    G --> H[Check rider status, heartbeat, GPS, eligibility and capacity]
    H --> I[Create expiring rider offer]
    I --> J[Rider accepts]
    J --> K[Create assignment and track delivery]
```

The transactional outbox prevents the order state from being committed without its dispatch event. RabbitMQ retries transient failures and routes exhausted messages to a dead-letter queue. PostgreSQL remains the source of truth; Redis is used for fast location/availability lookups. The dispatch worker is a separate Spring profile in production-capable deployments. For a single-process local run, use the `local` profile.

## Repository structure

```text
Tomato-Live/
├── frontend/                 # React customer, restaurant and rider application
├── src/main/java/com/tomatolive/
│   ├── common/               # API errors, validation and trace correlation
│   ├── config/               # Security, Redis, RabbitMQ and OpenAPI configuration
│   ├── health/               # Custom health indicators
│   └── modules/
│       ├── auth/             # Users, JWT, refresh tokens and role-based access
│       ├── customer/         # Customer profile
│       ├── restaurant/       # Restaurant profile, menu and operating hours
│       ├── rider/            # Rider profile, availability and GPS ingestion
│       ├── order/            # Order lifecycle, items and event timeline
│       ├── payment/          # Provider adapter and signed webhook verification
│       ├── dispatch/         # Outbox publisher, worker, offers and assignments
│       ├── platform/         # Outbox and idempotency infrastructure
│       ├── tracking/         # SSE updates, location and ETA
│       ├── support/          # Optional evidence-grounded support orchestration
│       └── evaluation/       # Disabled-by-default evaluation utilities
├── src/main/resources/
│   └── db/migration/         # Versioned Flyway SQL migrations
├── ai-support-service/      # Optional Python FastAPI support composer
├── docs/                    # API, architecture, deployment and test runbooks
├── Dockerfile
├── docker-compose.yml
├── pom.xml
└── .env.example
```

See [ARCHITECTURE.md](ARCHITECTURE.md) for the component diagram, data model, event contracts and design trade-offs.

## Run locally

### Prerequisites

- JDK 21
- Maven 3.9+
- Node.js 20+ and npm
- PostgreSQL
- Redis
- RabbitMQ
- Python 3.11+ only if testing the optional AI support service

Start PostgreSQL, Redis and RabbitMQ, then create a local database and user. Apply schema changes through Flyway; do not create application tables manually.

Copy the example environment file and replace every placeholder with local-only values:

```bash
cp .env.example .env
```

Never commit `.env`, credentials, tokens, private URLs or real customer data.

### Start backend

For a simple local end-to-end run (API and dispatch components in one process):

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

For split processes, run the API and worker in separate terminals:

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=api
mvn spring-boot:run -Dspring-boot.run.profiles=worker
```

### Start frontend

```bash
cd frontend
npm install
npm run dev
```

Use the Vite URL printed in the terminal. Configure the frontend API base URL using the project's existing Vite environment setting; do not place backend secrets in Vite variables.

## Important API contracts

The following route names are part of the current backend contract. See [docs/api-contract-audit.md](docs/api-contract-audit.md) and [docs/PAYMENT_FLOW.md](docs/PAYMENT_FLOW.md) for request/response details and authorization requirements.

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/auth/register` | Register account |
| POST | `/api/auth/login` | Authenticate and issue tokens |
| POST | `/api/auth/refresh` | Rotate refresh token |
| POST | `/api/auth/logout` | Revoke refresh token |
| POST | `/api/orders` | Create an idempotent order |
| POST | `/api/orders/{id}/status` | Validated order state transition |
| GET | `/api/orders/{id}` | Authorized order details and timeline |
| GET | `/api/orders/{id}/track` | Server-Sent Events tracking stream |
| POST | `/api/riders/{id}/location` | Rider GPS and heartbeat update |
| GET | `/api/riders/{id}/offers` | List rider's pending offers |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | Accept an offer |
| POST | `/api/payments/webhook` | Verify signed payment provider webhook |
| POST | `/api/support/ask` | Optional grounded customer support |
| POST | `/api/eval/actors` | Disabled-by-default evaluation actor setup |

The AI support composer exposes `POST /v1/support/compose` inside the optional FastAPI service. Its authorized tool contracts are documented in [docs/support-tool-contracts.md](docs/support-tool-contracts.md): `getOrderStatus`, `getLatestRiderLocation`, `getCurrentETA`, `getOrderTimeline`, `getRestaurantPreparationStatus`, and `getDelayEvidence`. These tools are read-only and ownership-checked.

## Testing and quality checks

Backend:

```bash
mvn -B test
```

Frontend:

```bash
cd frontend
npm test
npm run build
```

Optional AI support tests:

```bash
python3 -m unittest discover -s ai-support-service/tests -v
```

For the end-to-end dispatch verification sequence and diagnostic SQL, use [docs/LOCAL_ORDER_TO_RIDER_RUNBOOK.md](docs/LOCAL_ORDER_TO_RIDER_RUNBOOK.md). For deployment and production safeguards, use [docs/deployment.md](docs/deployment.md).

## Configuration and security

- Secrets are injected through environment variables and are never stored in frontend code.
- JWT authentication and role/ownership checks protect business operations.
- Payment success is accepted only through the signed webhook flow; a frontend click is not proof of payment.
- The local mock and dedicated demo payment modes are guarded and must not be used with real customer/payment data.
- Evaluation actor bootstrap is disabled by default.
- API documentation and detailed health data should remain restricted in production.
- Optional AI support is isolated from the dispatch-critical path and receives only authorized evidence.

## Current scope and honest status

**Core scope:** customer ordering, restaurant order preparation, rider availability/location, asynchronous dispatch offers, acceptance/assignment and delivery tracking.

**Optional scope:** evidence-grounded AI customer support, ETA enrichment, evaluation utilities and operational dashboards. These are not prerequisites for the core dispatch flow.

A successful frontend build or healthy API does not by itself prove automatic dispatch. A release is considered end-to-end verified only after a test order reaches `READY_FOR_PICKUP`, an `order.ready` event is published and consumed, a pending offer is persisted, and the correct online rider can see and accept it.

## Deployment

- Frontend: [Vercel deployment](https://tomato-live-seven.vercel.app)
- Backend: [Render service](https://tomato-live-backend-wwhh.onrender.com)
- Source: [GitHub repository](https://github.com/Gireesh169/Tomato-Live)

Deployment availability can change; verify live health and the order-to-rider journey before presenting a release as production-ready.
