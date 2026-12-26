# Tomato Live — Hackathon & Production Readiness Audit

**Audit date:** 2026-12-27  
**Target branch:** `feature/hackathon-production-hardening`  
**Audit basis:** Current `main` source files and project reports. Findings below distinguish source-verified gaps from items that still require live execution.

## Executive summary

Tomato Live has a substantial foundation: Spring Boot API and worker profiles, PostgreSQL persistence, Redis GEO/heartbeat storage, RabbitMQ dispatch, transactional outbox, rider offers and assignments, SSE tracking, a React frontend, FastAPI support, payment-provider abstraction, and CI workflows.

It is **not yet demonstrated production-ready**. The Phase 10 report explicitly records that cloud deployment and remote CI execution are pending. Local test reports do not replace an end-to-end test of the complete order-to-delivery journey.

## Verified findings

| ID | Priority | Finding | Evidence / impact | Recommended action |
|---|---|---|---|---|
| SEC-01 | High | No HTTP rate limiting is configured in the API source reviewed. | The security checklist itself lists auth, rider location, support, and payment webhook rate limiting as open. Public endpoints can be abused or saturated. | Add shared Redis-backed limits or enforce limits at a trusted API gateway/WAF. Cover login/register, refresh, location, support, and webhook separately. |
| SEC-02 | High | FastAPI internal-token enforcement was optional. | Fixed in this branch: FastAPI now returns 503 when `APP_ENV` is staging/production and the token is missing, and rejects invalid tokens; Spring Boot startup validation requires a non-placeholder token of at least 32 characters. Automated tests were added but still need to be executed locally/CI. | Set the same strong `AI_SUPPORT_INTERNAL_TOKEN` on both services and set FastAPI `APP_ENV=staging` or `production`. |
| AI-01 | High | AI provider availability and Spring Boot ↔ FastAPI live integration are not verified. | Phase 10 records the provider as unavailable and the local Python test suite as 5/6 because the OpenAI SDK was missing. | Install from the pinned requirements, configure secrets outside Git, test health/provider status, then run an authenticated end-to-end support request. |
| DSP-01 | High | Dispatch scoring and batching need source-level integration verification. | Scoring and batching services exist, but older audit notes say they were not wired. The current `DispatchService` excerpt uses `RiderEligibilityService.filterAndScore`; confirm actual callers before claiming intelligent scoring or batching is active. | Either wire the advanced scoring behind a feature flag with deterministic fallback and tests, or accurately describe the current eligibility score as the active algorithm. |
| ETA-01 | Medium | Road ETA is configuration-dependent. | `ROUTING_PROVIDER_BASE_URL` defaults to blank; ETA must remain explicitly unavailable when no routing provider is configured. | Configure a real routing provider for demos that require road ETAs. Never display a fabricated ETA. |
| OBS-01 | High | Full live workflow verification is pending. | Phase 10 records remote CI as pending and Docker builds as not executed locally; the known-issues report records dispatch worker/browser E2E and load simulation as pending. | Run customer order → payment → restaurant READY → outbox → RabbitMQ worker → rider offer → accept → pickup → delivery → SSE, then record measured results. |
| OPS-01 | High | Cloud deployment is not complete. | Phase 10 explicitly states there is no live cloud deployment yet; managed services, TLS, and secret-manager credentials remain to be provisioned. | Deploy staging first with private data services, TLS ingress, secrets manager, health checks, backup/restore, and rollback procedure. |
| DOC-01 | Medium | Documentation contradicted the current source tree. | Fixed in this branch: API contract inventory now includes the current order/payment/rider/notification endpoints; README no longer requires PostGIS and reflects migrations V2–V11 and implemented order endpoints. Deployment guide and actual Flyway history still need a final live verification. | Keep docs synchronized with future controller, migration, and deployment changes. |
| PAY-01 | Medium | Mock payment is simulation-only. | `MockPaymentProviderAdapter` returns PENDING and does not claim a payment succeeded; completion must use the signed webhook flow. | Keep mock mode for demos only. Do not accept real money without a vetted live provider, webhook configuration, refund path, and reconciliation. |

## Controls already present in source

- JWT authentication, BCrypt password hashing, refresh-token rotation/revocation, and role/ownership guards.
- Explicit CORS allowlist and HTTP security headers.
- Production configuration validation for JWT, database password, webhook secret, CORS, and disabled development bootstrap/simulation.
- Signed payment webhook verification and replay protection.
- Order creation endpoint and idempotency service.
- Rider location ingestion with Redis GEO and heartbeat handling.
- RabbitMQ dispatch worker, transactional outbox, offer expiry, and assignment capacity protections.
- SSE tracking infrastructure and frontend rider dashboard.
- CI workflow definitions for backend, frontend, Python, Testcontainers, and security scanning.

These controls are **source observations**, not a claim that every deployment path or integration has passed a live test.

## Recommended implementation order

1. Close AI service authentication configuration gap.
2. Add rate limiting and tests for abuse-sensitive endpoints.
3. Verify/fix dispatch scoring and tracking event wiring.
4. Run and fix the full local end-to-end workflow.
5. Reconcile stale documentation and API contracts.
6. Execute CI on GitHub and resolve every failing job.
7. Deploy a staging environment and verify TLS, private networking, secrets, health, backups, and rollback.
8. Run controlled load tests and publish only measured throughput/latency numbers.

## Acceptance gate

Do not label the project production-ready until all critical/high items have an implementation, automated test evidence, and a reproducible deployment or end-to-end verification record. A hackathon demo can use mock payments and a local routing fallback, but must clearly label simulated capabilities and unavailable live data.
