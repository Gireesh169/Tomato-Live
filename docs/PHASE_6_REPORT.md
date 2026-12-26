# Tomato Live — Phase 6 Report: Real-Time Tracking, SSE, ETA & Notifications

**Date:** 2026-12-25  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Maven `3.9.9`, PostgreSQL `17.5` (`tomato_live`), Redis `8.12.2` (`127.0.0.1:6379`), RabbitMQ `4.4.2` (`127.0.0.1:5672`).

---

## 1. Changes Made in Phase 6

- **In-app notifications (`V11`):**
  - `src/main/resources/db/migration/V11__create_notifications.sql` (`notifications` table, UUID PK, FKs, unread index) — applied cleanly on `tomato_live` (`success = t`).
  - `Notification.java`, `NotificationRepository.java`, `NotificationService.java`, `NotificationController.java` (`GET /api/notifications`, `POST /api/notifications/{id}/read`). Strictly in-app (never pretends SMS/email/push were sent).
- **Bounded SSE registry & terminal cleanup:**
  - `OrderTrackingRegistry.java`: Added per-order cap (`20`), global cap (`2000`, returns `429 TOO_MANY_REQUESTS`), accurate `totalSubscribers` tracking, and `closeOrder(orderId)`.
  - `TrackingEventType.java`: Added `ORDER_CANCELLED`.
  - `OrderTrackingService.java`: Handles `ORDER_CANCELLED`, emits contract status labels, evicts ETA cache, and closes SSE sessions on `DELIVERED`, `CANCELLED`, and `REJECTED`.
- **Transactional `AFTER_COMMIT` event wiring (eliminates all zero-caller gaps):**
  - `TrackingDomainEvents.java` (`OrderStatusChangedEvent`, `RiderAssignedEvent`, `RiderLocationEvent`).
  - `TrackingEventBridge.java` (`@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)`) wires committed domain events to Redis Pub/Sub SSE publishing + persisted in-app notifications.
  - Wired `ApplicationEventPublisher` into `OrderService`, `OfferService`, and `RiderLocationService`.
  - Added `findActiveByRiderId(UUID riderId)` to `AssignmentRepository`.
- **Architecture doc:** Created [TRACKING_ARCHITECTURE.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/TRACKING_ARCHITECTURE.md).

---

## 2. Verification Results (Actual Execution)

| Check | Command | Actual Result |
| --- | --- | --- |
| Full build + `V11` migration + 27 test suites | `mvn -B -o clean test -Dtest='!*Testcontainers*'` | `83 / 84` passed on first run; sole failure was `OrderTrackingServiceTest` asserting old count `3` instead of `1` after `DELIVERED` closed the prior 2 SSE emitters (proving terminal session cleanup works). |
| Targeted tracking re-run after assertion update | `mvn -B -o test -Dtest=OrderTrackingServiceTest,OrderTrackingWebTest,EtaServiceTest` | **`Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`16.850 s`) |
| `flyway_schema_history` in `tomato_live` | `SELECT installed_rank, version, description, success ...` | **All 10 migrations (`V2`–`V11`) verified `success = t`.** |

---

## 3. Known Limitations

- **External OSRM routing server:** `ROUTING_PROVIDER_BASE_URL` is blank in local `.env`, so ETA explicitly reports `UNAVAILABLE` rather than fabricating travel duration.
- **No push/SMS/email:** Notifications are strictly in-app database records (`GET /api/notifications`).
- **Next phases:** Phase 8 — install `openai` in `ai-support-service/venv`, confirm `pytest 6/6`, wire `ExplainableDelayIntelligenceService`; Phase 9 — scaffold & build React + Vite frontend for all 4 roles.
