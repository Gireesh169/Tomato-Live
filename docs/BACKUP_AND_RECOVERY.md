# Tomato Live — Backup & Disaster Recovery Runbook

**Date:** 2026-12-26

---

## 1. Persistent Data vs Disposable Cache Classification

| Store | Data Classification | Source of Truth? | Recovery Strategy |
| --- | --- | --- | --- |
| **PostgreSQL 17 (`tomato_live`)** | **Critical Persistent Business Data** (users, orders, payments, webhook events, assignments, outbox, audit logs, Flyway history) | **YES** | Automated PITR/WAL + encrypted daily `pg_dump -Fc` offsite snapshots |
| **RabbitMQ 4** | **Durable In-Flight Messaging** (dispatch queue, retry queue, DLQ) | **NO** (`outbox_events` in PG is durable) | Durable queues + replay unpublished/failed rows from PostgreSQL `outbox_events` and DLQ |
| **Redis 7** | **Ephemeral Hot Cache** (`riders:geo`, heartbeats, tracking replay cache, ETA cache) | **NO** | AOF optional for fast restart; auto-repopulates from 5s rider GPS pings and PostgreSQL |

---

## 2. PostgreSQL 17 Backup Procedure

> [!WARNING]
> **macOS client version note:** On this Intel Mac, `/usr/local/bin/pg_dump` is Homebrew `14.19`, which aborts against PostgreSQL `17.5` (`server version mismatch`). Always use matching major version binaries (`/Library/PostgreSQL/17/bin/pg_dump`, `pg_restore`, `psql`) or run inside a `postgres:17` container.

### Logical Snapshot (Daily / Pre-Deployment)
```bash
PG_BIN=/Library/PostgreSQL/17/bin
"$PG_BIN/pg_dump" -Fc -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USERNAME" -d "$DB_NAME" \
  -f "tomato-live-$(date -u +%Y%m%dT%H%M%SZ).dump"
```
Verify archive readability immediately after creation:
```bash
"$PG_BIN/pg_restore" --list tomato-live-backup.dump | head -n 40
```

In production, pair daily encrypted `pg_dump -Fc` (stored in immutable cross-region object storage, 30-day retention) with managed continuous WAL archiving / **Point-in-Time Recovery (PITR)** (target **RPO ≤ 5 min**, **RTO ≤ 30 min**).

---

## 3. PostgreSQL 17 Restore Procedure

```bash
PG_BIN=/Library/PostgreSQL/17/bin
"$PG_BIN/psql" -h "$TARGET_HOST" -p "$TARGET_PORT" -U "$DB_USERNAME" -d postgres \
  -v ON_ERROR_STOP=1 -c "CREATE DATABASE tomato_live_restore;"

"$PG_BIN/pg_restore" --no-owner --no-privileges \
  -h "$TARGET_HOST" -p "$TARGET_PORT" -U "$DB_USERNAME" \
  -d tomato_live_restore tomato-live-backup.dump

# Verify schema & Flyway history before switching traffic
"$PG_BIN/psql" -h "$TARGET_HOST" -U "$DB_USERNAME" -d tomato_live_restore \
  -c "SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank;"
```

---

## 4. Verified Local Backup & Restore Drill (2026-12-26)

Executed against live local PostgreSQL `17.5` (`tomato_live`) using `/Library/PostgreSQL/17/bin/{pg_dump,pg_restore,psql}` into a temporary database `tomato_live_restore_drill` (immediately dropped afterward; production DB untouched; dump file deleted):

```text
DUMP_OK bytes=89730 toc_entries=187
SOURCE tables=27 flyway_success=10
RESTORED tables=27 flyway_success=10
RESTORE_VERIFY_OK
CLEANUP_OK
```

- **Status:** **PASS** (100% table count & Flyway migration history parity verified).
- **Note:** Automated scheduled offsite backups (S3/GCS/RDS PITR) are **not** yet provisioned — they require an external cloud hosting account.

---

## 5. Migration Recovery (Expand / Contract)

- **Never** modify or delete an applied `V*__.sql` file (`validate-on-migrate: true`).
- Always snapshot PostgreSQL **before** rolling out a new migration.
- For breaking changes, use **expand / contract**: add nullable column → deploy code writing both → backfill → enforce `NOT NULL` → drop old column in a subsequent release.
- If a migration fails mid-deploy: stop API rollout, inspect `flyway_schema_history` (`success = false`), restore pre-deploy snapshot (preferred) or apply a forward corrective migration.

---

## 6. Redis & RabbitMQ Recovery

- **Redis outage/loss:** API returns safe fallback (`503`/degraded readiness). After restart, online riders automatically repopulate `riders:geo` on their next 5-second GPS ping; active assignments remain intact in PostgreSQL.
- **RabbitMQ outage/loss:** `ORDER_READY` events committed during the outage stay safely queued in PostgreSQL `outbox_events` (`PENDING`/`FAILED`). Once RabbitMQ recovers, `DispatchOutboxPublisher` resumes delivery with exponential backoff.
- **DLQ replay:** Alert on `tomato.dispatch.order-ready.dlq` depth > `0`. Inspect headers (`x-dispatch-attempt`, `x-last-error`, `X-Trace-Id`), fix root cause, then shovel/re-publish messages back to `tomato.dispatch.exchange` with routing key `order.ready`.

---

## 7. Data Retention Strategy

- **`rider_location_history`:** High-volume table — schedule periodic archival/deletion of rows older than 30–90 days (or convert to monthly PostgreSQL range partitions when volume grows).
- **`payment_webhook_events` & `audit_logs`:** Retain per legal/financial compliance policy (typically 1–7 years).
- **`refresh_tokens` & `idempotency_keys`:** Periodically prune expired rows past their TTL.

---

## 8. Service Outage Response Checklist

1. Check `/actuator/health/readiness` on API/worker (`:9090`) and `/health` on AI service (`:8001`).
2. Identify failing dependency (`db`, `redis`, `rabbit`, or OpenAI).
3. Inspect structured JSON logs filtered by `traceId`.
4. Check `hikaricp_connections_active`, RabbitMQ DLQ depth, and `outbox_events` rows in `FAILED`/`DEAD_LETTER`.
5. Restart affected stateless process (`api` / `worker` / `ai-support`) gracefully with `SIGTERM` (`30s` drain window).
6. Verify health returns `UP`, error rate stabilizes, and DLQ/outbox drain to `0`.
