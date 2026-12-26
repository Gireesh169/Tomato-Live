# Tomato Live AI Support Tool Contracts

The AI support architecture enforces a strict security boundary:

```text
Customer
  -> Spring Boot Authentication (JWT)
  -> SupportOrchestratorService (authorizes order ownership)
  -> AuthorizedSupportTools (6 read-only, ownership-verified backend tools)
  -> Python FastAPI AI Service (POST /v1/support/compose; zero DB access)
  -> ResponseGroundingValidator (blocks fabricated claims)
  -> Customer response + SupportInteraction audit record
```

The FastAPI AI service receives **only** the pre-fetched, authorized evidence JSON for the single order owned by the authenticated customer. It holds no PostgreSQL, Redis, or RabbitMQ credentials.

## Tool Contracts

Every tool requires `(orderId: UUID, principal: AuthenticatedUser)` and verifies `order.customer.user.id == principal.id` (or `ROLE_ADMIN`) before reading business data.

| Tool | Output Fields | Notes |
| --- | --- | --- |
| `getOrderStatus(orderId)` | `orderId`, `orderNumber`, `status`, `placedAt`, `confirmedAt`, `readyAt`, `deliveredAt`, `cancelledAt` | Reads authoritative order state from PostgreSQL. |
| `getLatestRiderLocation(orderId)` | `available`, `riderId`, `latitude`, `longitude`, `recordedAt`, `ageSeconds`, `signalLost`, `reason` | Returns `available=false` explicitly when unassigned or missing. Never leaks another rider's GPS. |
| `getCurrentETA(orderId)` | `status` (`AVAILABLE` \| `UNAVAILABLE`), `estimatedArrivalAt`, `earliestArrivalAt`, `latestArrivalAt`, `durationSeconds`, `distanceMeters`, `provider`, `reason` | Backed by `EtaService` + `RoutingProvider`. Never invents an ETA when routing data or location is missing. |
| `getOrderTimeline(orderId)` | `List<{ eventType, fromStatus, toStatus, occurredAt, reason }>` | Reads immutable `order_events` audit trail ordered chronologically. |
| `getRestaurantPreparationStatus(orderId)` | `restaurantId`, `restaurantName`, `expectedPrepMinutes`, `confirmedAt`, `readyAt`, `elapsedMinutes`, `prepExceeded` | Compares actual elapsed prep time against `restaurants.prep_time_minutes`. |
| `getDelayEvidence(orderId)` | `cause`, `confidence`, `evidence[] { source, observation, timestamp }`, `evaluatedAt` | Deterministic classification from `DelayClassifier`. |

## Delay Classification Rules

1. **`RESTAURANT_PREPARATION_DELAY`** — `elapsedMinutes > expectedPrepMinutes` (confirmed-to-ready or confirmed-to-now).
2. **`RIDER_ASSIGNMENT_DELAY`** — Wait from `readyAt` to assignment (or now) meets/exceeds `SUPPORT_ASSIGNMENT_DELAY_MIN` (default `5m`).
3. **`LOCATION_SIGNAL_LOSS`** — Active rider assignment exists, but live location is missing or heartbeat age exceeds `SUPPORT_LOCATION_STALE_SECONDS` (default `60s`).
4. **`ROUTE_CONGESTION`** — Real routing ETA is available and average speed (`distanceMeters / durationSeconds`) is below `SUPPORT_CONGESTION_SPEED_MPS` (default `4.0 m/s`).
5. **`RIDER_MOVEMENT_DELAY`** — Elapsed transit time exceeds routing duration plus `SUPPORT_TRANSIT_DELAY_BUFFER_MIN` (default `10m`).
6. **`UNKNOWN`** — Insufficient evidence or no delay threshold breached. Never fabricates a reason.

## FastAPI AI Service Endpoint

`POST /v1/support/compose`

Request:
```json
{
  "question": "Why is my order late?",
  "intent": "WHY_IS_MY_ORDER_LATE",
  "evidence": { "...SupportToolSnapshot..." },
  "traceId": "..."
}
```

Response:
```json
{
  "available": true,
  "answer": "...",
  "provider": "openai-compatible:gpt-4o-mini",
  "grounded": true,
  "reasons": []
}
```

If the LLM provider is unconfigured (`LLM_PROVIDER=unavailable` or missing `LLM_API_KEY`), unreachable, or fails grounding verification, Spring Boot falls back safely to a deterministic evidence-only summary (`aiProviderAvailable=false` or `provider="evidence-fallback-guard"`).
