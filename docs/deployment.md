# Tomato Live — Production Deployment Runbook

## 1. Execution Architecture & Honest HA Statement

Tomato Live separates HTTP/SSE serving from asynchronous queue processing using Spring profiles on a single hardened image:

- **API process:** `SPRING_PROFILES_ACTIVE=prod,api` — Serves REST APIs and SSE streams on `APP_PORT` (`8080`); internal Actuator/Prometheus on `MANAGEMENT_PORT` (`9090`). Does **not** run RabbitMQ dispatch consumers or outbox/expiry schedulers.
- **Worker process:** `SPRING_PROFILES_ACTIVE=prod,worker` — Runs `DispatchWorker`, `DispatchOutboxPublisher`, and `OfferExpiryScheduler`. Runs on internal `MANAGEMENT_PORT` (`9090`).

> **High-availability notice:** The provided `docker-compose.yml` is a **single-node development topology** and is **not** highly available. For true HA in production, deploy:
> - Managed PostgreSQL 17 + PostGIS with Multi-AZ failover & PITR (e.g., AWS RDS / Cloud SQL / Azure Flexible Server).
> - Managed Redis 7 with replication & automatic failover (e.g., ElastiCache / Memorystore).
> - Clustered RabbitMQ 4 (≥3 nodes with quorum queues for production durability).
> - At least 2 replicas each of `api` and `worker` behind a TLS-terminating load balancer.

## 2. Production Security Rules

- **No committed secrets:** Inject `DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_PASSWORD`, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, and `LLM_API_KEY` from a secrets manager (AWS Secrets Manager, Vault, GCP Secret Manager, etc.).
- **No default admin password:** No admin user is seeded by Flyway. Provision admin accounts through an audited onboarding step.
- **Evaluation endpoint disabled:** `EVAL_ACTORS_ENABLED` defaults to `false` and is hardcoded to `false` in `application-prod.yml`.
- **Debug/docs locked down:** `springdoc.api-docs.enabled=false` and `springdoc.swagger-ui.enabled=false` by default in `prod`. Management port `9090` (`/actuator/prometheus`, `/actuator/health`) must only be reachable on the private network.
- **Network isolation & TLS:** Never expose PostgreSQL (`5432`), Redis (`6379`), RabbitMQ (`5672`/`15672`), or `9090` publicly. Terminate TLS 1.2+/1.3 at the ingress/load balancer and forward `X-Forwarded-*` headers (`server.forward-headers-strategy=framework`).

## 3. Database Migration Deployment Strategy

1. Flyway migrations (`V1`–`V7`) run automatically with `validate-on-migrate=true` and `baseline-on-migrate=false`. Hibernate is locked to `ddl-auto=validate`.
2. **Rollout sequence (zero-downtime):**
   - Take a pre-deployment snapshot of PostgreSQL.
   - Run migrations **once** from a migration job or the API rollout (`WORKER_FLYWAY_ENABLED=false` ensures workers do not race migrations).
   - Use the **expand / contract** pattern for breaking schema changes: add nullable column → deploy code writing both → backfill → enforce `NOT NULL` → drop old column in a later release.
   - Never modify an already-applied `V*__.sql` file.

## 4. Queue Durability, Retries & Dead-Letter Handling

- All exchanges (`tomato.dispatch.exchange`, `tomato.dispatch.dlx`) and queues (`tomato.dispatch.order-ready.queue`, `tomato.dispatch.order-ready.retry.queue`, `tomato.dispatch.order-ready.dlq`) are declared **durable**.
- `ORDER_READY` events are persisted in PostgreSQL `outbox_events` inside the order transaction and claimed via `FOR UPDATE SKIP LOCKED`.
- Consumer failures route through the TTL retry queue (`DISPATCH_RETRY_DELAY_MS`, default `5000ms`) up to `DISPATCH_MAX_RETRIES` (`5`), then land in `tomato.dispatch.order-ready.dlq`.
- **Alert & replay:** Alert when `tomato.dispatch.order-ready.dlq` depth > `0` or `outbox_events.status = 'DEAD_LETTER'`. Inspect headers (`x-dispatch-attempt`, `x-last-error`, `X-Trace-Id`), fix root cause, and shovel/re-publish back to `tomato.dispatch.exchange` (`order.ready`).

## 5. Observability Stack

- **Structured JSON logs:** `application-prod.yml` enables Spring Boot's native Logstash JSON console format (`traceId` included via `TraceIdFilter` MDC).
- **OpenTelemetry:** Configured via `OTEL_EXPORTER_OTLP_ENDPOINT` and `OTEL_TRACING_SAMPLE_RATE` (default `0.1`).
- **Prometheus & Grafana:**
  ```bash
  export GRAFANA_ADMIN_USER=ops_admin
  export GRAFANA_ADMIN_PASSWORD='<strong-random-password>'
  docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d
  ```
  Dashboard: `monitoring/grafana/dashboards/tomato-live-overview.json` covering HTTP rate, rider location ingestion latency (`p50`/`p95`/`p99`), HikariCP PostgreSQL pool utilization, RabbitMQ queue depth & DLQ, Redis memory/commands, history buffer flush/drop rate, and JVM heap.

## 6. Backup & Recovery Runbook

### PostgreSQL 17 + PostGIS
- **Automated backups:** Enable continuous WAL archiving / PITR (target **RPO ≤ 5 minutes**, **RTO ≤ 30 minutes**) plus daily encrypted `pg_dump -Fc` snapshots stored in immutable cross-region object storage (30-day retention).
  ```bash
  pg_dump -Fc -h "$DB_HOST" -U "$DB_USERNAME" -d "$DB_NAME" -f "tomato-live-$(date -u +%Y%m%dT%H%M%SZ).dump"
  ```
- **Restore drill (verify quarterly in isolated staging):**
  ```bash
  pg_restore --clean --if-exists --no-owner -h "$STAGING_HOST" -U "$DB_USERNAME" -d "$STAGING_DB" backup.dump
  ```
  Confirm Flyway schema history (`SELECT * FROM flyway_schema_history ORDER BY installed_rank;`) and `SELECT PostGIS_Version();`.

### Redis 7
- Redis holds **ephemeral** hot state (live GPS GEO, heartbeats, Pub/Sub replay buffer). Durable source of truth is PostgreSQL (`rider_location_history`, `rider_availability`, `order_events`).
- Enable AOF (`--appendonly yes`) for faster restarts; on complete Redis loss, online riders repopulate `riders:geo` automatically on their next 5-second ping.

## 7. Graceful Shutdown & Verification

- `server.shutdown=graceful` with `spring.lifecycle.timeout-per-shutdown-phase=30s`.
- `RiderLocationHistoryWriter` drains buffered GPS records to PostgreSQL in `@PreDestroy`.
- Verify image build locally (on a host with Docker):
  ```bash
  docker build -t tomato-live:prod .
  ```
- Verify CI pipeline & security scanning: `.github/workflows/ci-cd.yml` runs unit/concurrency tests, Testcontainers ITs, Gitleaks secret scanning, Trivy dependency/misconfig/container CVE scanning, and multi-stage image build.
