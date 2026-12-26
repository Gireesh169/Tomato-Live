# Tomato Live — Production Architecture

**Date:** 2026-12-26  
**Target Workload (Design Goal):** ~50,000 orders/day in a single city  
**Current Topology Status:** Single-node local native dev verified; HA cloud deployment is **reference architecture (not yet deployed)**.

---

## 1. Logical Architecture

```mermaid
flowchart LR
    Client["Web / Mobile Client\n(React SPA via HTTPS)"] --> Ingress["TLS Reverse Proxy /\nLoad Balancer (TLS 1.2/1.3)"]
    Ingress -->|"REST + SSE\n(/api/**)"| API["Spring Boot API\n(prod,api — :8080\nmgmt :9090 internal)"]
    Ingress -->|"Static SPA"| FE["Frontend Nginx\n(unprivileged :8080)"]

    API -->|"JDBC / HikariCP\n(ddl-auto: validate)"| PG[("PostgreSQL 17\n(+ PostGIS in cloud)")]
    API -->|"Redis GEO, heartbeats,\nreplay cache"| Redis[("Redis 7\n(Auth + AOF)")]
    API -->|"Outbox publish\n(via worker)"| MQ[("RabbitMQ 4\n(Durable + DLQ)")]
    API -->|"Internal HTTP\nX-Internal-Token"| AI["FastAPI AI Support\n(:8001 /metrics)"]

    Worker["Dispatch Worker\n(prod,worker — :8081\nmgmt :9090 internal)"] -->|"ORDER_READY\nconsume / retry / DLQ"| MQ
    Worker -->|"Row locks, offers,\noutbox claim"| PG
    Worker -->|"GEO radius search"| Redis

    AI -->|"HTTPS API"| OpenAI["OpenAI API\n(gpt-4.1-mini)"]
    Prom["Prometheus"] -->|"Private :9090/:8001"| API
    Prom --> Worker
    Prom --> AI
    Prom --> MQ
    Grafana["Grafana"] --> Prom
```

---

## 2. Service & Execution-Profile Separation

| Component | Artifact / Image | Profile / Runtime | Public Port | Internal Port | Horizontal Scaling |
| --- | --- | --- | --- | --- | --- |
| React Frontend | `frontend/Dockerfile` (`nginx-unprivileged`) | Static SPA + nginx | `443` (via LB) | `8080` | Stateless, N replicas / CDN |
| Spring Boot API | `Dockerfile` (`eclipse-temurin:21-jre-alpine`) | `SPRING_PROFILES_ACTIVE=prod,api` | `443` (via LB) | `8080` (API), `9090` (mgmt) | Stateless HTTP + SSE (Redis replay supports N replicas) |
| Dispatch Worker | `Dockerfile` (same image) | `SPRING_PROFILES_ACTIVE=prod,worker` | **None** | `8081` (or `9090` mgmt) | N replicas safe via PostgreSQL row locks + partial unique indexes |
| AI Support Service | `ai-support-service/Dockerfile` (`python:3.12-slim`) | Uvicorn / FastAPI | **None** | `8001` (`/health`, `/metrics`, `/v1/support/compose`) | Stateless, N replicas |
| PostgreSQL `17` | Managed RDS / Cloud SQL / Flexible Server | Persistent, Multi-AZ in HA | **None** | `5432` | Primary + standby + PITR |
| Redis `7` | Managed ElastiCache / Memorystore / Upstash | Replication + AOF | **None** | `6379` | Primary + replica |
| RabbitMQ `4` | Managed Amazon MQ / CloudAMQP / K8s cluster | Quorum queues (≥3 nodes for HA) | **None** | `5672` (AMQP), `15692` (metrics) | 3-node cluster |

> **Local development without Docker** remains fully supported: API on `8080` (`api`), Worker on `8081` (`worker`), FastAPI on `8000`/`8001`, Vite dev server on `5173`, native PostgreSQL (`5432`), Redis (`6379`), and RabbitMQ (`5672`).

---

## 3. Managed-Service & Compatibility Requirements

Not all PaaS hosts support persistent PostgreSQL, Redis, and RabbitMQ natively. Verify before choosing a vendor:

- **PostgreSQL 17:** Must support transactional DDL, partial unique indexes, triggers, and `pg_dump`/PITR. PostGIS is **optional** locally (repo uses `DOUBLE PRECISION` + range `CHECK` constraints and Redis GEO), recommended if DB-side spatial indexing is required later.
- **Redis 7:** Must support `GEOADD` / `GEOSEARCH` / `GEODIST` commands and password/TLS authentication.
- **RabbitMQ 4:** Must support AMQP `0-9-1`, durable exchanges/queues, publisher confirms, mandatory returns, dead-letter exchanges (`x-dead-letter-exchange`), and message TTL (`x-message-ttl`). *Many serverless platforms do not offer RabbitMQ — use CloudAMQP, Amazon MQ, or a VM/container host.*

---

## 4. Network Isolation & Service-to-Service Security

- Terminate **TLS 1.2/1.3** at the load balancer/ingress; forward `X-Forwarded-*` headers (`server.forward-headers-strategy: framework`).
- **Private subnet / VPC only:** PostgreSQL (`5432`), Redis (`6379`), RabbitMQ (`5672`/`15672`/`15692`), Spring Boot management port (`9090`), and FastAPI AI service (`8001`).
- Authenticate internal Spring Boot → FastAPI calls with `X-Internal-Token` (`AI_SUPPORT_INTERNAL_TOKEN`).
- Allow browser CORS **only** from explicit HTTPS frontend origins via `CORS_ALLOWED_ORIGINS` (validated non-wildcard by `ProductionConfigValidator`).

---

## 5. Performance & Cost-Conscious Deployment Options

| Tier | Stack | Estimated Profile | Trade-offs & Paid Services |
| --- | --- | --- | --- |
| **Low-Cost / MVP Staging** | Single VPS (4 vCPU / 8 GB RAM) running Docker Compose + Caddy/Nginx TLS + automated offsite `pg_dump` backups | Low fixed monthly cost; **single point of failure (not HA)** | Paid VPS + domain + OpenAI API usage. Suitable for demos/staging. |
| **Managed Single-Region Prod** | CDN/Pages for React SPA + 2× API + 1–2× Worker + 1× FastAPI containers + Managed PG 17 + Managed Redis 7 + Managed RabbitMQ (e.g., CloudAMQP) | Moderate monthly cost; separates compute from stateful services | Paid managed PG, Redis, RabbitMQ, container runtime, OpenAI API, optional OSRM routing host. |
| **HA Production (50k+ orders/day)** | Multi-AZ Managed PG 17 + PITR + Replicated Redis 7 + 3-node RabbitMQ quorum cluster + autoscaled API/Worker/AI + OTel/Prometheus/Grafana | Highest reliability; no single node failure | Highest cost; requires real load test verification before SLA commitment. |

### Cost-Saving Engineering Controls Already in Place
- **Redis GEO** avoids expensive synchronous PostgreSQL writes on every 5-second rider GPS ping; `RiderLocationHistoryWriter` batches writes asynchronously.
- **Data retention:** `rider_location_history` should be pruned/partitioned on a rolling window (e.g., 30–90 days) rather than grown indefinitely.
- **LLM cost protection:** `SupportOrchestratorService` rejects unsupported intents locally and returns unavailable when backend evidence is missing — **zero wasted OpenAI tokens**.
- **Configurable OTel sampling:** `OTEL_TRACING_SAMPLE_RATE=0.1` in production keeps telemetry costs bounded.
