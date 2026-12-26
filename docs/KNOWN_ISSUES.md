# Known Issues & Remaining Action Items (Phase 9)

**Last Updated:** 2026-12-26

Issues are ordered by severity and reflect only verified findings from Phases 1–9.

---

## Critical

| ID | Issue | Impact | Recommended Action |
| --- | --- | --- | --- |
| **SEC-1** | An OpenAI API key was previously exposed in `ai-support-service/.env.example` (already scrubbed on disk). | Compromised credential risk if not revoked. | **Revoke and rotate** that key immediately in the OpenAI dashboard and store any new key only in gitignored local `.env`. |

---

## High

| ID | Issue | Impact | Recommended Action |
| --- | --- | --- | --- |
| **AI-1** | `openai` Python SDK is not installed in `ai-support-service/venv` (`ModuleNotFoundError: No module named 'openai'`). | Causes `1/6` `pytest` failure (`test_factory_configures_openai_provider_with_default_model`) and prevents OpenAI provider initialization. | Run `ai-support-service/venv/bin/pip install -r ai-support-service/requirements.txt`, configure `OPENAI_API_KEY` and `LLM_PROVIDER=openai` in `ai-support-service/.env`, and re-run `pytest`. |
| **AI-2** | `AI_SUPPORT_SERVICE_URL` is unset in backend `.env`; FastAPI `/health` reports `{"status":"ok","provider":"unavailable"}`. | Spring Boot cannot route live `/api/support/ask` calls to an LLM-backed FastAPI instance. | Set `AI_SUPPORT_SERVICE_URL=http://127.0.0.1:8000` (and optional matching `AI_SUPPORT_INTERNAL_TOKEN`) in root `.env`, restart API and FastAPI. |
| **OPS-1** | Dispatch Worker (`8081`) and Vite frontend dev server (`5173`) were stopped during Phase 9 probing. | Prevented live HTTP 100-rider/300-order load test and live 19-step browser E2E verification. | Start worker (`mvn spring-boot:run -Dspring-boot.run.profiles=worker`) and frontend (`npm --prefix frontend run dev`), then run E2E and `scripts/load_test_simulator.py`. |
| **DB-1** | PostGIS extension is not installed in local PostgreSQL `17.5` (`/Library/PostgreSQL/17`). | `V1__enable_postgis.sql` and `PostgisHealthIndicator` were removed; coordinates stored as `DOUBLE PRECISION` with range `CHECK` constraints, spatial queries served via Redis GEO. | Keep Redis GEO for local dev; install PostGIS or use a PostGIS-managed PostgreSQL instance if database-side spatial indexing is later required. |
| **SEC-2** | No HTTP rate limiting is configured on auth, location, support, or webhook endpoints. | Exposed to brute-force or excessive traffic bursts in production. | Add rate limiting (e.g., API gateway/nginx or Bucket4j + Redis) before public deployment. |

---

## Medium

| ID | Issue | Impact | Recommended Action |
| --- | --- | --- | --- |
| **DSP-1** | `IntelligentRiderScoringService` and `OrderBatchingService` exist and pass unit tests, but are **not wired** into `DispatchService`. | Live dispatch does not yet use the multi-factor scoring weights or batching proposals. | Wire `IntelligentRiderScoringService` (and optionally `OrderBatchingService` behind a feature flag) into `DispatchService` and re-run dispatch tests. |
| **ETA-1** | `ROUTING_PROVIDER_BASE_URL` is unset in `.env`. | Live ETA calculations intentionally return explicit `UNAVAILABLE` instead of road travel times. | Configure a reachable OSRM or equivalent routing provider URL and verify road ETA + confidence intervals. |
| **PAY-1** | No live payment gateway adapter is configured (`POST /api/orders/{id}/payment/initiate` returns `503`); local `.env` `PAYMENT_WEBHOOK_SECRET` is a generated 64-char value rather than `whsec_aiopen_r2_test`. | Only signed webhook verification works out of the box; evaluation webhook callers must match the active `PAYMENT_WEBHOOK_SECRET`. | Integrate a real payment provider adapter for production charging, and align `PAYMENT_WEBHOOK_SECRET` when running external evaluation harnesses. |
| **VCS-1** | No `.git/` directory is initialized in the workspace. | No commit history, branching, or CI/CD PR tracking active locally (`.gitignore` is already configured). | Run `git init`, double-check `git status` excludes `.env*`, and commit baseline. |

---

## Low

| ID | Issue | Impact | Recommended Action |
| --- | --- | --- | --- |
| **TST-1** | Testcontainers integration tests (`PostgresSchemaTestcontainersTest`, `DispatchEngineTestcontainersIT`) cannot execute without Docker. | Real multi-container PostgreSQL/RabbitMQ/Redis ITs are unexecuted locally. | Run these ITs in CI (Linux runner with Docker) or on a host with Docker installed. |
| **TST-2** | Previously noted `-Xlint:unchecked` warning in `RiderLocationServiceTest.java` (not emitted in `-o` cached test run without clean recompile). | Minor compiler cleanliness issue only. | Clean up generic typing in `RiderLocationServiceTest.java` during next refactor. |
| **TST-3** | Full 19-step browser E2E workflow and live HTTP load test (`scripts/load_test_simulator.py`) are pending execution. | `50,000` orders/day throughput and live browser SSE UX are not yet benchmarked end-to-end. | Execute after resolving `OPS-1`, `AI-1`, and `AI-2`. |
