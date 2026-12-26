# Tomato Live Enterprise Edition — Delivery Roadmap

## Working agreement

- All implementation happens on feature/enterprise-edition; never push directly to main.
- Preserve the existing Java 21 / Spring Boot, PostgreSQL, Redis, RabbitMQ, React and FastAPI architecture.
- Keep native macOS development as the default; Docker is optional for local work, while CI may use containers for integration tests.
- Each phase must include implementation, automated tests, API/UI verification notes, and a reviewable commit.
- Do not mark a phase complete until its tests have actually run. Do not describe mock payment or stubbed external providers as production integrations.
- Secrets stay outside Git. Rotate any credentials that were ever committed.

## Phase 0 — Baseline and repository safety

- Verify branch ancestry and open pull requests.
- Verify CI workflow covers backend, frontend, Python, security scanning and integration tests.
- Verify .gitignore, example environment files, secret scanning and dependency lockfiles.
- Run all locally available non-container tests and record unavailable tests explicitly.
- Confirm the API, worker, frontend and AI service have independent health checks.

Acceptance: clean branch state, reproducible setup instructions, green available CI checks, and a baseline report with any environment-dependent checks clearly identified.

## Phase 1 — Core commerce and admin operations

- Admin order search/list/detail with pagination, filters and audit-safe actions.
- Customer order history and order detail consistency.
- Restaurant menu and availability validation.
- Admin-created orders must select an existing customer and go through the same server-side pricing, idempotency, payment and order lifecycle rules as customer orders.
- Payment status and webhook lifecycle visibility.
- Add API contract and authorization tests for every admin endpoint.

Acceptance: customer checkout and authorized admin order workflows persist correctly and cannot bypass pricing, payment verification, ownership or order-state rules.

## Phase 2 — Identity, roles and onboarding

- Admin-managed rider and restaurant onboarding.
- Secure temporary credentials, password rotation and account activation/deactivation.
- Customer profile and address management.
- Role and ownership enforcement at service and HTTP layers.
- Audit events for sensitive administrative actions.

Acceptance: no public self-assignment of privileged roles; onboarding, login, authorization and revocation tested.

## Phase 3 — Dispatch and live tracking

- Verify order-ready transactional outbox and worker delivery.
- Wire multi-factor rider scoring into the active dispatch path only after confirming its inputs and behavior.
- Feature-flag batching until correctness is established.
- Verify offer expiry, retries, capacity reservation, duplicate delivery and reassignment.
- Configure a real routing provider for road ETA; keep ETA explicitly unavailable when not configured.
- Verify GPS ingestion, Redis GEO, heartbeat expiry, SSE replay and reconnect behavior.

Acceptance: repeatable end-to-end order-to-rider assignment and tracking tests, including concurrency and failure/retry cases.

## Phase 4 — AI service

- Make AI service startup/configuration deterministic and health-aware.
- Verify Spring Boot to FastAPI authentication, timeouts, bounded retries and trace propagation.
- Keep all customer/order evidence retrieval and authorization in Spring Boot; AI receives only authorized, minimal evidence.
- Verify grounding, unsupported intents, provider unavailable behavior and prompt-injection resistance.
- Add AI service tests for each provider mode and API contract.

Acceptance: AI cannot access the database directly or invent order facts; degraded provider behavior is explicit and safe.

## Phase 5 — Enterprise frontend

- Unified navigation and role-specific customer, restaurant, rider and admin workspaces.
- Admin operations: orders, restaurants, menus, riders, users, payments and platform metrics.
- Customer: browse, cart, checkout, orders, tracking and support.
- Restaurant: incoming orders, preparation lifecycle and menu management.
- Rider: availability, offers, assignments, navigation handoff and delivery lifecycle.
- Responsive layout, accessible forms, loading/empty/error states and session-expiry handling.
- Component and API integration tests.

Acceptance: each role can complete its authorized workflow in the UI against the real API.

## Phase 6 — Reliability, security and observability

- Rate limiting for authentication, location, support and webhook endpoints.
- Request validation, secure CORS, security headers, secret validation and least privilege.
- Structured logs, trace IDs, metrics, dashboards and actionable health probes.
- Database migration checks, backup/restore drill, queue DLQ operations and documented recovery.
- Dependency and container scanning in CI.

Acceptance: security and operational checklist passes; failures are diagnosable and recoverable.

## Phase 7 — Release and deployment

- CI gates for Java tests, React tests/build, Python tests, integration tests and security scans.
- Staging deployment with secrets management, TLS, private service networking and health checks.
- Smoke tests, rollback procedure and database migration compatibility checks.
- Production provider credentials and real payment/routing integrations only after separate configuration and verification.

Acceptance: release candidate passes CI and staging smoke tests; production readiness is explicitly assessed rather than assumed.

## Known gaps to verify from the current repository audit

- AI provider package/configuration and Spring-to-FastAPI URL/token setup may be incomplete locally.
- HTTP rate limiting is not yet configured.
- Road routing provider URL is unset, so road ETA may be unavailable.
- Intelligent rider scoring and batching may exist without being wired into active dispatch.
- Docker-based Testcontainers suites cannot run on the user's current no-Docker local setup; CI should run them.
- Mock payment simulation is for development only and is not a real payment gateway.
- Historical secret exposure must be assessed; rotate credentials and clean Git history before making the repository public.

## Status

- [x] Created isolated enterprise feature branch from feature/hackathon-production-hardening.
- [ ] Baseline CI and local test results recorded.
- [ ] Phase 1 implementation and tests.
- [ ] Phase 2 implementation and tests.
- [ ] Phase 3 implementation and tests.
- [ ] Phase 4 implementation and tests.
- [ ] Phase 5 implementation and tests.
- [ ] Phase 6 implementation and tests.
- [ ] Phase 7 staging verification.