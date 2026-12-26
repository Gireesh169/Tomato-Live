# Tomato Live

Production-oriented food delivery dispatch and real-time tracking backend built as a **Java 21 / Spring Boot 3.5.16** modular monolith with independently runnable **API** and **dispatch worker** processes.

Designed to run **natively on Intel Mac (`x86_64`) without Docker** using **Spring Tool Suite (STS)**, real **PostgreSQL 17 + PostGIS**, **Redis 7**, and **RabbitMQ 4**. (Optional Docker Compose and production deployment docs remain available under [`docs/deployment.md`](docs/deployment.md).)

No H2/in-memory databases, fake brokers, or hardcoded secrets are used.

## Tech Stack

- **Java 21** (Eclipse Temurin JDK 21)
- **Spring Boot 3.5.16** & **Maven 3.9+**
- **Spring Security** + **JWT** (`JJWT 0.13.0`) + **BCrypt**
- **PostgreSQL 17** with **Hibernate Spatial** (`ddl-auto: validate`)
- **Flyway** sequential migrations (`V2`–`V11`)
- **Redis 7** (GEO indexing, heartbeats, SSE Pub/Sub fan-out, ETA cache)
- **RabbitMQ 4** (durable queues, retry queue, dead-letter exchange, publisher confirms)
- **Server-Sent Events (SSE)** for live order tracking (`Last-Event-ID` replay)
- **Spring Boot Actuator** (`db`, `postgis`, `redis`, `rabbit`, `diskSpace` probes), **Prometheus**, **OpenTelemetry**
- **Springdoc OpenAPI / Swagger UI** at `/docs`
- **Python FastAPI** grounded AI support service (`ai-support-service/`)

## Architecture & Module Map

```text
src/main/java/com/tomatolive/
├── TomatoLiveApplication.java
├── common/                 # Error contracts (6-field ApiErrorResponse), TraceIdFilter, GlobalExceptionHandler
├── config/                 # SecurityConfig, OpenApiConfig, RedisConfig, RabbitMqConfig
├── health/                 # Custom PostgisHealthIndicator
└── modules/
    ├── auth/               # Users, roles, JWT, refresh-token rotation/revocation, RBAC guards
    ├── customer/           # Customer entity & repository
    ├── restaurant/         # Restaurant & operating-hours entities & repositories
    ├── rider/              # Rider entity, availability, Redis GEO location ingestion & 60s offline cleanup
    ├── order/              # Order, OrderItem, OrderEvent, OrderStatus, OrderStateMachine
    ├── payment/            # Signed webhook verifier (HMAC-SHA256), replay protection, provider adapter
    ├── dispatch/           # Outbox publisher, RabbitMQ worker, offers, expiry scheduler, scoring & batching
    ├── platform/           # OutboxEvent & IdempotencyKey persistence/service
    ├── tracking/           # SSE registry, Redis Pub/Sub fan-out, RoutingProvider, ETA confidence engine
    ├── support/            # Authorized tools, DelayClassifier, grounding validator, FastAPI client
    └── evaluation/         # Eval actor bootstrap (EVAL_ACTORS_ENABLED=false default) & metrics endpoint
```

## Native Prerequisites (Intel Mac, No Docker)

| Requirement                   | Version  | Native Verification Command                                                              |
| ----------------------------- | -------- | ---------------------------------------------------------------------------------------- |
| Eclipse Temurin JDK           | 21       | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home java -version` |
| Maven                         | 3.9+     | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home mvn -version`  |
| PostgreSQL + PostGIS          | 17 + 3.5 | `pg_isready -h 127.0.0.1 -p 5432`                                                        |
| Redis                         | 7        | `redis-cli ping`                                                                         |
| RabbitMQ                      | 4        | `rabbitmqctl status`                                                                     |
| Spring Tool Suite (STS)       | 4.x      | Install for macOS Intel (`x86_64`)                                                       |
| Python (optional, AI service) | 3.11+    | `python3 --version`                                                                      |

> **Anaconda Maven note:** If `/opt/anaconda3/bin/mvn` is on your `PATH`, it defaults to Java 11. Always set `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home` in terminal commands and select **JDK 21** inside STS.

### Prepare Native PostgreSQL

Tomato Live's current schema does **not** require PostGIS. Delivery and rider coordinates are validated latitude/longitude values; nearby rider discovery uses Redis GEO. Create the database and application user, then apply the Flyway migrations through the API profile:

```sql
CREATE USER tomato_app WITH PASSWORD '<your-local-db-password>';
CREATE DATABASE tomato_live OWNER tomato_app;
```

Do not manually create application tables. Flyway owns schema creation and upgrades.

### Configure Native Redis 7 & RabbitMQ 4

1. **Redis 7:** Start `redis-server` on `127.0.0.1:6379`. Set `requirepass <your-local-redis-password>` in `redis.conf` (matching `REDIS_PASSWORD` in `.env`, because the app enforces non-empty credentials by default).
2. **RabbitMQ 4:** Start `rabbitmq-server` on `127.0.0.1:5672` (management UI on `15672`). Create a dedicated user matching `.env`:

```bash
rabbitmqctl add_user tomato_mq '<your-local-rabbitmq-password>'
rabbitmqctl set_permissions -p / tomato_mq ".*" ".*" ".*"
rabbitmqctl set_user_tags tomato_mq administrator
```

## Configure Environment Variables (`.env`)

Copy `.env.example` to `.env` (gitignored) and replace every placeholder with strong local values:

```bash
cp .env.example .env
```

Generate secrets safely without committing them:

```bash
openssl rand -base64 48   # JWT_SECRET
openssl rand -hex 32      # DB_PASSWORD / REDIS_PASSWORD / RABBITMQ_PASSWORD
```

Spring Boot loads `.env` automatically from the project working directory via `spring.config.import: optional:file:.env[.properties]`.

For detailed local health responses, set in `.env` (keep `when_authorized` in production):

```dotenv
ACTUATOR_HEALTH_SHOW_DETAILS=always
```

For local webhook evaluation testing, set `PAYMENT_WEBHOOK_SECRET` in `.env` to the evaluator-supplied secret (never hardcode it in source files).

## Running Directly from Spring Tool Suite (STS)

### 1. Configure JDK 21 in STS

1. Open **Spring Tool Suite → Settings → Java → Installed JREs**.
2. Click **Add → Standard VM**, set **JRE home** to:
   `/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home`
3. Check the JDK 21 entry as the default JRE and apply.

### 2. Import the Maven Project

1. **File → Import → Maven → Existing Maven Projects**.
2. Select `/Users/apple/Documents/3@year/projects/Tomato_project`.
3. Confirm `pom.xml` is checked and click **Finish**.
4. Wait for Maven dependency download & workspace build to complete (right-click project → **Maven → Update Project** if needed).

STS-generated `.project`, `.classpath`, `.settings/`, `.springBeans`, and `.sts4-cache/` are already listed in `.gitignore`.

### 3. Run the API Process (`Run As → Spring Boot App`)

1. In **Package Explorer**, right-click `src/main/java/com/tomatolive/TomatoLiveApplication.java`.
2. Select **Run As → Spring Boot App**.
3. Open **Run → Run Configurations… → Spring Boot App → TomatoLiveApplication**:
   - **Name:** `tomato-live-api`
   - **Profile:** `api` (sets `server.port=8080`, `app.dispatch.worker-enabled=false`, Flyway enabled)
   - **Arguments → Working directory:** Project root (`${workspace_loc:tomato-live}`) so `.env` is discovered automatically.
   - **JRE:** Select **JDK 21** (`temurin-21.jdk`).
   - _(Optional)_ **Environment** tab: override variables such as `EVAL_ACTORS_ENABLED=true` for local evaluation only (must stay `false` in production).
4. Click **Apply → Run**.

Wait until Flyway runs `V2`–`V11` cleanly and Tomcat starts on port `8080`.

### 4. Run the Dispatch Worker Process Side-by-Side in STS

1. Open **Run → Run Configurations… → Spring Boot App**.
2. Right-click `tomato-live-api` → **Duplicate**.
3. Edit the duplicated configuration:
   - **Name:** `tomato-live-worker`
   - **Profile:** `worker` (sets `server.port=8081`, `app.dispatch.worker-enabled=true`, `spring.flyway.enabled=false` so it does not race the API on migrations)
   - Keep **Working directory** as project root and **JRE** as JDK 21.
4. Click **Apply → Run**.

Both processes now run independently against the same native PostgreSQL 17 + PostGIS, Redis 7, and RabbitMQ 4 instances:

| STS Launch Config    | Spring Profile | Port                   | Flyway                            | Dispatch Worker / Outbox / Expiry |
| -------------------- | -------------- | ---------------------- | --------------------------------- | --------------------------------- |
| `tomato-live-api`    | `api`          | `8080` (`APP_PORT`)    | `true`                            | `false`                           |
| `tomato-live-worker` | `worker`       | `8081` (`WORKER_PORT`) | `false` (`WORKER_FLYWAY_ENABLED`) | `true`                            |

## Command-Line Build & Test Commands

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home

# Compile
mvn -B test-compile

# Run non-Docker unit, MockMvc, security, state-machine, and concurrency tests
mvn -B test -Dtest=EvalActorsWebTest,EvalActorsDisabledWebTest,OfferControllerWebTest,EvaluationControllerWebTest,ApiValidationWebTest,OrderStateMachineTest,OrderIdempotencyTest,SupportModuleTest,SupportControllerWebTest,EtaServiceTest,OrderTrackingServiceTest,OrderTrackingWebTest,DispatchEngineConcurrencyTest,DispatchIntelligenceTest,RiderLocationServiceTest,RiderLocationWebTest,WebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookWebTest,JwtServiceTest,AuthServiceTest,AuthSecurityWebTest,AdminRiderServiceTest

# Python AI support grounding tests
python3 -m unittest discover -s ai-support-service/tests -v

# Run API / Worker from CLI without STS
mvn -B spring-boot:run -Dspring-boot.run.profiles=api
mvn -B spring-boot:run -Dspring-boot.run.profiles=worker
```

## Verification Endpoints

When `tomato-live-api` is running on port `8080`:

- **Health (overall):** `http://127.0.0.1:8080/actuator/health`
- **Readiness (`db`, `postgis`, `redis`, `rabbit`, `diskSpace`):** `http://127.0.0.1:8080/actuator/health/readiness`
- **Liveness (`ping`):** `http://127.0.0.1:8080/actuator/health/liveness`
- **Swagger UI:** `http://127.0.0.1:8080/docs`
- **OpenAPI JSON:** `http://127.0.0.1:8080/v3/api-docs`

### Required Challenge API Contracts

See [`docs/api-contract-audit.md`](docs/api-contract-audit.md) for the full contract audit.

| Method & Path                                           | Key Requirement                                                        |
| ------------------------------------------------------- | ---------------------------------------------------------------------- |
| `POST /api/auth/register`, `login`, `refresh`, `logout` | JWT + BCrypt + refresh rotation/revocation                             |
| `POST /api/orders`                                      | Idempotency-Key + server-side menu pricing (implemented)                |
| `POST /api/orders/{id}/status`                          | Validated state transitions and role/ownership guards                  |
| `GET /api/orders/{id}`                                  | Authorized order details and timeline                                  |
| `GET /api/orders/{id}/track`                            | SSE tracking with `Last-Event-ID` & heartbeats                         |
| `POST /api/riders/{id}/location`                        | Redis GEO + sequence/heartbeat validation + batched PostGIS history    |
| `GET /api/riders/{id}/offers`                           | Returns `{"offers":[{"offer_id":"...","order_id":"..."}]}`             |
| `POST /api/riders/{id}/offers/{offerId}/accept`         | Transactional acceptance, expiry & capacity checks                     |
| `POST /api/payments/webhook`                            | `X-Signature: t=<unix>,v1=<hex_hmac_sha256>` raw-body verification     |
| `POST /api/support/ask`                                 | Grounded AI customer support via authorized tools                      |
| `POST /api/eval/actors`                                 | Gated by `EVAL_ACTORS_ENABLED=false` default                           |

## Database & Migrations (`V2`–`V11`)

Flyway runs automatically on the `api` profile (`classpath:db/migration`). Hibernate enforces `ddl-auto: validate` and `open-in-view: false`.

- `V9__create_audit_logs.sql` — Immutable audit log records.
- `V10__create_menu_items.sql` — Restaurant menu catalog.
- `V11__create_notifications.sql` — In-app notifications.
- `V2__create_auth_tables.sql` — `users`, `refresh_tokens`.
- `V3__create_actor_tables.sql` — `customers`, `restaurants`, `restaurant_operating_hours`, `riders`, `rider_availability` (with DB-layer rider capacity triggers).
- `V4__create_order_payment_tables.sql` — `orders`, `order_items`, `payments`, `payment_webhook_events`.
- `V5__create_dispatch_tracking_tables.sql` — `dispatch_offers`, `rider_assignments` (partial unique active assignment index), `rider_location_history` (PostGIS `geography(Point, 4326)`, GiST + BRIN indexes, retention purge function).
- `V6__create_reliability_support_tables.sql` — `order_events` (append-only trigger), `outbox_events`, `idempotency_keys` (`UNIQUE NULLS NOT DISTINCT`), `support_interactions`.
- `V7__update_dispatch_offer_statuses.sql` — Offer lifecycle constraints (`PENDING`, `ACCEPTED`, `REJECTED`, `EXPIRED`, `CANCELLED`), `uq_dispatch_offers_pending_order`, `idx_dispatch_offers_pending_expiry`.
- `V8__create_dispatch_intelligence_tables.sql` — `dispatch_decisions`, `dispatch_batches`.

### Key Production Design Decisions

- **No live GPS in `orders`**: `orders.delivery_location` is strictly the immutable drop-off snapshot at placement time. Live rider GPS telemetry lives in Redis GEO and `rider_location_history`.
- **Safe rider capacity reservation**: `rider_availability.active_order_count` uses optimistic locking (`version`) AND PostgreSQL triggers (`trg_enforce_rider_capacity`, `trg_enforce_rider_max_capacity_decrease`) locking the parent `riders` row `FOR SHARE`.
- **Single active assignment per order**: Partial unique index `uq_rider_assignments_active_order ON rider_assignments (order_id) WHERE status IN ('ASSIGNED', 'PICKED_UP')`.
- **Immutable order audit log**: Trigger `trg_order_events_immutable` rejects `UPDATE` and `DELETE` on `order_events`.
- **RabbitMQ durability**: Correlated publisher confirms (`publisher-confirm-type: correlated`), `publisher-returns: true`, `template.mandatory: true`, retry queue TTL, and dead-letter queue (`tomato.dispatch.dlq`).
- **Location history retention**: `BRIN` index on `recorded_at` + `purge_expired_rider_location_history(p_retention, p_batch_size)`.

### Entity-Relationship Diagram

```mermaid
erDiagram
    users ||--o{ refresh_tokens : "issues"
    users ||--o| customers : "profile"
    users ||--o| riders : "profile"
    users ||--o{ restaurants : "owns"
    users ||--o{ order_events : "acts_on"
    users ||--o{ idempotency_keys : "owns"
    users ||--o{ support_interactions : "creates"
    users ||--o{ support_interactions : "assigned_to"

    restaurants ||--o{ restaurant_operating_hours : "schedule"
    restaurants ||--o{ orders : "receives"
    restaurants ||--o{ support_interactions : "subject"

    customers ||--o{ orders : "places"
    customers ||--o{ support_interactions : "subject"

    riders ||--|| rider_availability : "tracks"
    riders ||--o{ dispatch_offers : "receives"
    riders ||--o{ rider_assignments : "executes"
    riders ||--o{ rider_location_history : "emits"
    riders ||--o{ dispatch_batches : "carries"
    riders ||--o{ support_interactions : "subject"

    orders ||--o{ order_items : "contains"
    orders ||--o{ payments : "paid_by"
    orders ||--o{ dispatch_offers : "dispatched_via"
    orders ||--o{ rider_assignments : "assigned_via"
    orders ||--o{ order_events : "audited_by"
    orders ||--o{ dispatch_decisions : "explained_by"
    orders ||--o{ support_interactions : "referenced_by"

    payments ||--o{ payment_webhook_events : "updated_by"
    dispatch_offers ||--o| rider_assignments : "accepted_into"

    users {
        uuid id PK
        varchar email UK
        varchar password_hash
        varchar full_name
        varchar role
        boolean enabled
        timestamptz created_at
        timestamptz updated_at
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK
        char token_hash UK
        uuid family_id
        timestamptz expires_at
        timestamptz revoked_at
        uuid replaced_by_id
    }
    customers {
        uuid id PK
        uuid user_id FK, UK
        varchar phone
        geography default_location
        bigint version
    }
    restaurants {
        uuid id PK
        uuid owner_user_id FK
        varchar slug UK
        varchar name
        geography location
        varchar status
        boolean accepting_orders
        bigint version
    }
    restaurant_operating_hours {
        uuid id PK
        uuid restaurant_id FK
        smallint day_of_week
        time open_time
        time close_time
        boolean is_closed
    }
    riders {
        uuid id PK
        uuid user_id FK, UK
        varchar phone UK
        varchar vehicle_type
        varchar onboarding_status
        smallint max_concurrent_orders
        bigint version
    }
    rider_availability {
        uuid id PK
        uuid rider_id FK, UK
        varchar status
        smallint active_order_count
        timestamptz last_heartbeat_at
        bigint version
    }
    orders {
        uuid id PK
        varchar order_number UK
        uuid customer_id FK
        uuid restaurant_id FK
        varchar status
        char currency
        numeric total_amount
        geography delivery_location
        bigint version
    }
    order_items {
        uuid id PK
        uuid order_id FK
        varchar menu_item_ref
        int quantity
        numeric unit_price
        numeric line_total
        jsonb modifiers
    }
    payments {
        uuid id PK
        uuid order_id FK
        varchar provider
        varchar provider_payment_id
        varchar status
        numeric amount
        numeric refunded_amount
        bigint version
    }
    payment_webhook_events {
        uuid id PK
        varchar provider
        varchar provider_event_id
        uuid payment_id FK
        varchar event_type
        jsonb payload
        varchar processing_status
    }
    dispatch_offers {
        uuid id PK
        uuid order_id FK
        uuid rider_id FK
        varchar status
        numeric estimated_payout_amount
        timestamptz expires_at
        bigint version
    }
    rider_assignments {
        uuid id PK
        uuid order_id FK
        uuid rider_id FK
        uuid dispatch_offer_id FK, UK
        varchar status
        timestamptz assigned_at
        bigint version
    }
    rider_location_history {
        uuid id PK
        uuid rider_id FK
        geography location
        numeric accuracy_meters
        numeric speed_mps
        numeric heading_degrees
        timestamptz recorded_at
    }
    order_events {
        uuid id PK
        uuid order_id FK
        varchar event_type
        varchar from_status
        varchar to_status
        uuid actor_user_id FK
        jsonb metadata
        timestamptz occurred_at
    }
    outbox_events {
        uuid id PK
        varchar aggregate_type
        uuid aggregate_id
        varchar event_type
        jsonb payload
        varchar status
        int attempt_count
        timestamptz next_attempt_at
    }
    idempotency_keys {
        uuid id PK
        varchar scope
        varchar idempotency_key
        uuid owner_user_id FK
        char request_hash
        varchar status
        timestamptz expires_at
    }
    dispatch_decisions {
        uuid id PK
        uuid order_id FK
        uuid selected_rider_id FK
        uuid offer_id FK
        varchar algorithm_version
        jsonb weights
        jsonb candidates
        varchar reason
        timestamptz decided_at
    }
    dispatch_batches {
        uuid id PK
        uuid rider_id FK
        uuid primary_order_id FK
        uuid secondary_order_id FK
        varchar status
        double pickup_separation_meters
        double detour_ratio
        int estimated_window_minutes
        timestamptz expires_at
        bigint version
    }
    support_interactions {
        uuid id PK
        uuid order_id FK
        uuid customer_id FK
        uuid rider_id FK
        uuid restaurant_id FK
        uuid created_by_user_id FK
        uuid assigned_agent_user_id FK
        varchar status
        varchar priority
        bigint version
    }
```

## Documentation

- [`AGENTS.md`](AGENTS.md) — Engineering rules & local commands
- [`docs/api-contract-audit.md`](docs/api-contract-audit.md) — Mandatory API contract audit
- [`docs/support-tool-contracts.md`](docs/support-tool-contracts.md) — AI support tool contracts
- [`docs/testing-and-load-test.md`](docs/testing-and-load-test.md) — Test matrix & load-test simulator guide
- [`docs/deployment.md`](docs/deployment.md) — Production deployment, backups, recovery & optional Docker setup
# Tomato-Live


## Local end-to-end dispatch

For a single local process that runs both the HTTP API and automatic dispatch worker, start the app with:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

Keep PostgreSQL, Redis and RabbitMQ running. The `local` profile enables the dispatch outbox publisher and RabbitMQ consumer in the same process. Do not use the `api` profile alone for end-to-end dispatch; it intentionally disables worker components. For split-process deployments, run the `api` and `worker` profiles separately.

Follow [docs/LOCAL_END_TO_END_DISPATCH.md](docs/LOCAL_END_TO_END_DISPATCH.md) for the complete customer payment → restaurant preparation → READY → automatic rider offer → rider acceptance verification steps.
