# Tomato Live — AI Customer Support Architecture

## 1. Grounded Tool-Based Flow

```mermaid
flowchart LR
    Customer["Customer (JWT)"] -->|POST /api/support/ask| SB["Spring Boot SupportController"]
    SB --> Auth["AuthorizedSupportTools (ownership verified from JWT)"]
    Auth -->|6 backend tools| Data[("PostgreSQL + Redis + EtaService + DelayClassifier")]
    SB -->|POST /v1/support/compose + X-Internal-Token| AI["Python FastAPI ai-support-service"]
    AI --> Guard["grounding.py (SYSTEM_PROMPT + verify_grounding)"]
    AI -->|Official OpenAI SDK| OpenAI["OpenAI API (gpt-4.1-mini default)"]
    SB -->|ResponseGroundingValidator| Out["Grounded answer or verified evidence fallback"]
```

- **Zero direct DB access for the LLM:** FastAPI receives only the authorized JSON evidence snapshot retrieved by Spring Boot after validating JWT ownership of `orderId`.
- **Dual grounding guardrails:** Python `grounding.py` verifies the LLM output before returning; Spring Boot `ResponseGroundingValidator` re-verifies before returning to the customer and falls back to deterministic evidence summaries if rejected or unavailable.

## 2. Authorized Backend Tools (`AuthorizedSupportTools`)

1. `getOrderStatus(orderId, principal)`
2. `getLatestRiderLocation(orderId, principal)`
3. `getCurrentETA(orderId, principal)`
4. `getOrderTimeline(orderId, principal)`
5. `getRestaurantPreparationStatus(orderId, principal)`
6. `getDelayEvidence(orderId, principal)`

## 3. Delay Classification (`DelayClassifier`)

Classifies using real timestamps, heartbeat freshness, and routing evidence:
- `RESTAURANT_PREPARATION_DELAY`
- `RIDER_ASSIGNMENT_DELAY`
- `RIDER_MOVEMENT_DELAY`
- `ROUTE_CONGESTION` *(never claimed without routing distance/duration evidence)*
- `LOCATION_SIGNAL_LOSS` *(never confused with stationary rider)*
- `UNKNOWN`

## 4. Environment Variables

**Spring Boot (root `.env`):**
- `AI_SUPPORT_SERVICE_URL` (e.g. `http://127.0.0.1:8000`)
- `AI_SUPPORT_TIMEOUT_MS` (recommended `8000` when Python timeout is `5.0s`)
- `AI_SUPPORT_INTERNAL_TOKEN` (optional shared secret sent as `X-Internal-Token`)

**FastAPI (`ai-support-service/.env`):**
- `LLM_PROVIDER=openai`
- `OPENAI_API_KEY` (secret — never commit or log)
- `OPENAI_MODEL=gpt-4.1-mini`
- `OPENAI_TIMEOUT_SECONDS=5.0`
- `AI_SUPPORT_INTERNAL_TOKEN` (optional; enforced constant-time via `hmac.compare_digest` when set)
