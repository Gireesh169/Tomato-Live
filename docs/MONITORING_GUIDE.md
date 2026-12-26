# Tomato Live — Monitoring & Observability Guide

**Date:** 2026-12-26

---

## 1. Endpoints & Scrape Targets

| Service | Health Endpoint | Readiness / Liveness | Metrics Endpoint | Network Scope |
| --- | --- | --- | --- | --- |
| Spring Boot API (`prod,api`) | `:9090/actuator/health` | `/actuator/health/readiness`, `/actuator/health/liveness` | `:9090/actuator/prometheus` | Private only |
| Dispatch Worker (`prod,worker`) | `:9090/actuator/health` | `/actuator/health/readiness`, `/actuator/health/liveness` | `:9090/actuator/prometheus` | Private only |
| FastAPI AI Support | `:8001/health` | `:8001/health` | `:8001/metrics` | Private only |
| Frontend Nginx | `:8080/healthz` | `:8080/healthz` | Reverse proxy logs | Internal / LB |
| PostgreSQL 17 | Exporter / managed metrics | `db` health check | `postgres-exporter:9187` | Private only |
| Redis 7 | Exporter / managed metrics | `redis` health check | `redis-exporter:9121` | Private only |
| RabbitMQ 4 | Management API | `rabbit` health check | `rabbitmq:15692/metrics` | Private only |

Prometheus scrape config: [monitoring/prometheus.yml](file:///Users/apple/Documents/3@year/projects/Tomato_project/monitoring/prometheus.yml) (includes `ai-support-service` scrape job added in Phase 10).  
Grafana dashboard: [tomato-live-overview.json](file:///Users/apple/Documents/3@year/projects/Tomato_project/monitoring/grafana/dashboards/tomato-live-overview.json).

---

## 2. Key Metrics to Track

| Domain | Metric / Signal | Source | Recommended Alert Threshold |
| --- | --- | --- | --- |
| **API Latency & Errors** | `http_server_requests_seconds` (rate, P95, P99, `5xx`) | Spring Boot Micrometer | `5xx` rate > `1%` for 5m; P95 > `500 ms` |
| **Database Pool** | `hikaricp_connections_active`, `hikaricp_connections_pending`, `hikaricp_connections_timeout_total` | HikariCP / Micrometer | Active > `80%` of `max-pool-size` or pending > `0` for 2m |
| **Redis Availability** | `health_check` (`redis`), `redis_up`, memory usage | Actuator / `redis-exporter` | `redis_up == 0` for 1m; memory > `85%` |
| **RabbitMQ Queues & DLQ** | `rabbitmq_queue_messages` (`tomato.dispatch.order-ready.queue`, `...dlq`) | RabbitMQ Prometheus plugin | **DLQ depth > `0`** (immediate alert); main queue depth rising > 5m |
| **Dispatch Health** | Publish confirms/returns counters, offer acceptance vs expiry, outbox `DEAD_LETTER` count | `RabbitMqConfig` + PostgreSQL | Any `outbox_events.status = 'DEAD_LETTER'` |
| **Rider Location Freshness** | Ingestion rate & latency, buffer drops, offline cleanup count | `RiderLocationService` / writer metrics | Buffer drop rate > `0`; sustained ingestion P95 > `100 ms` |
| **SSE Connections** | Active SSE emitter count (capped at `20`/order, `2000` global) | `OrderTrackingRegistry` | Active > `80%` of global cap (`1600`) |
| **AI Support Service** | `ai_support_requests_total`, `ai_support_request_errors_total`, `ai_support_provider_failures_total`, `ai_support_request_duration_seconds_*` | FastAPI `/metrics` | Provider failure ratio > `10%` over 5m |

---

## 3. Structured Logging & Correlation IDs

- **Spring Boot (`staging`, `prod`):** Uses built-in Logstash JSON console format (`logging.structured.format.console: logstash`).
- **Correlation ID (`traceId`):** `TraceIdFilter` attaches/propagates `X-Trace-Id` in MDC and responses. All `ApiErrorResponse` bodies include `traceId`.
- **FastAPI AI Support:** HTTP middleware logs JSON lines (`service`, `event`, `traceId`, `method`, `path`, `status`, `durationMs`) and echoes `X-Trace-Id`. Health/metrics probes are excluded from noisy request logs.
- **OpenTelemetry:** Configured via `OTEL_EXPORTER_OTLP_ENDPOINT` and `OTEL_TRACING_SAMPLE_RATE` (`0.1` default in `prod`).
- **Redaction Rule:** Never log passwords, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, `OPENAI_API_KEY`, full `Authorization` headers, or `X-Internal-Token` values.

---

## 4. Local Monitoring Overlay (Docker Host)

```bash
export GRAFANA_ADMIN_USER=ops_admin
export GRAFANA_ADMIN_PASSWORD='<strong-random-password>'
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d
```
- Prometheus: `http://127.0.0.1:9091`
- Grafana: `http://127.0.0.1:3000`
