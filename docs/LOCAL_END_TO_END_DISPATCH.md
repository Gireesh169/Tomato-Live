# Local end-to-end order dispatch

## Prerequisites

Start PostgreSQL, Redis and RabbitMQ locally. Confirm the root `.env` contains valid database, Redis, RabbitMQ, JWT and payment webhook settings. Keep secrets out of Git.

## Start the application

Use one Spring Boot process for local end-to-end testing. The `local` profile serves the API on port 8080 and enables the dispatch outbox publisher, RabbitMQ listener and offer-expiry scheduler.

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

Do not start the `api` profile for this single-process workflow: `application-api.yml` intentionally disables dispatch workers. Do not start a second worker process while using the `local` profile.

For a split-process deployment, use `api` and `worker` profiles in separate processes instead.

## Run the end-to-end flow

1. Sign in as a customer and create an order.
2. Initiate the local mock payment and use the development-only successful webhook simulation.
3. Sign in as the owning restaurant account at `/restaurant`.
4. In **Incoming Paid**, move the order to **PREPARING**, then **READY** when food is ready.
5. Sign in as a rider at `/rider`, click **Go ONLINE**, allow browser location access and keep the page open.
6. Watch the local Spring Boot logs for `OUTBOX_PUBLISHED`, then `OFFER_CREATED`. The rider dashboard should show the offer.
7. Accept the offer as the rider and verify the assignment appears under Active Deliveries.

## Expected dispatch conditions

- The order must be `READY_FOR_PICKUP` and its payment must be `CAPTURED`.
- The rider must have ACTIVE onboarding, ONLINE availability, a fresh heartbeat and free capacity.
- The rider must have a recent GPS location in Redis within the configured dispatch search radius of the restaurant.
- PostgreSQL outbox events must be published to RabbitMQ and consumed by the dispatch worker.

## Diagnose a missing offer

- If `outboxPendingBacklog` does not decrease, check that the app started with the `local` profile and that RabbitMQ credentials/connection are valid.
- If logs show `OUTBOX_PUBLISH_FAILED`, inspect the exception and RabbitMQ connection/topology.
- If logs show `NO_ELIGIBLE_RIDER`, verify rider ACTIVE onboarding, ONLINE availability, heartbeat freshness, Redis GEO membership, distance and capacity.
- If the message reaches the DLQ, inspect the original exception before replaying it. Do not manually edit order, offer or assignment rows.
- The mock payment simulator is local-development-only and must remain disabled in staging/production.

## Verification status

This guide documents the expected local workflow. Run the backend tests and complete the live workflow on the developer's machine before claiming end-to-end verification.
