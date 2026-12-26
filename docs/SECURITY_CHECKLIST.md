# Tomato Live — Security Checklist

**Date:** 2026-12-26

---

## 1. Implemented & Verified Controls

| Area | Control | Status | Reference |
| --- | --- | --- | --- |
| **JWT Verification** | JJWT `0.13.0`, signature & expiration enforced, stateless filter chain | **PASS** | `JwtServiceTest` (`6/6`) |
| **Refresh Tokens** | Stored hashed (`CHAR(64)` SHA-256), rotated on refresh, revocable on logout | **PASS** | `AuthServiceTest` (`9/9`) |
| **Password Hashing** | BCrypt (configurable strength `12` in prod/dev) | **PASS** | `SecurityConfig.java` |
| **Role-Based Access Control** | `CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`; cross-user ownership guards; server ignores client-supplied roles | **PASS** | `AuthSecurityWebTest` (`10/10`), `AuthorizationGuards.java` |
| **CORS** | Explicit `CORS_ALLOWED_ORIGINS` allowlist; wildcard `*` stripped in `SecurityConfig` and rejected in `ProductionConfigValidator` | **PASS** | `SecurityConfig.java`, `ProductionConfigValidator.java` |
| **CSRF** | Disabled intentionally because API is stateless Bearer JWT (no session cookies) | **PASS (By Design)** | `SecurityConfig.java` |
| **HTTP Security Headers** | `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, HSTS (1 year + includeSubDomains), `Permissions-Policy` (API); CSP + headers in `frontend/nginx.conf` | **PASS (Added in Phase 10)** | `SecurityConfig.java`, `frontend/nginx.conf` |
| **SQL Injection Protection** | Parameterized Spring Data JPA / JDBC queries throughout; Flyway DDL only | **PASS** | Repository layer |
| **Request Validation** | Jakarta Bean Validation (`@Valid`) + standardized 6-field `ApiErrorResponse` | **PASS** | `ApiValidationWebTest` |
| **Error Exposure** | `server.error.include-message/stacktrace/binding-errors: never` in staging & prod; no internal traces returned | **PASS** | `application-prod.yml`, `application-staging.yml` |
| **Payment Webhook** | Raw request bytes preserved, HMAC-SHA256, constant-time compare, timestamp tolerance (`PT5M`), unique event ID replay prevention | **PASS** | `WebhookSignatureVerifierTest` (`6/6`), `PaymentWebhookServiceTest` (`6/6`), `PaymentWebhookWebTest` (`3/3`) |
| **AI Service Isolation** | Customer ownership enforced in Spring Boot; constant-time `X-Internal-Token`; token is mandatory in `APP_ENV=staging` or `production` and missing configuration fails closed | **PASS (Code + Test Added)** | `ProductionConfigValidator.java`, `ai-support-service/app/main.py` |
| **Eval Endpoint Guard** | `EVAL_ACTORS_ENABLED=false` default; hardcoded `false` in `application-prod.yml`; enforced by `ProductionConfigValidator` and `.denyAll()` in `SecurityConfig` | **PASS** | `EvalActorsDisabledWebTest` |
| **Swagger / Docs Lockdown** | Disabled by default in `application-prod.yml` (`OPENAPI_ENABLED=false`, `SWAGGER_UI_ENABLED=false`) | **PASS** | `application-prod.yml` |
| **Non-Root Containers** | Dedicated `appuser` in backend & AI Dockerfiles; `nginx-unprivileged` in frontend Dockerfile | **PASS** | `Dockerfile`, `ai-support-service/Dockerfile`, `frontend/Dockerfile` |
| **Secret Hygiene** | `.env*` gitignored; `ai-support-service/.env.example` scrubbed; automated regex scan returned `CLEAN` | **PASS (Rotate prior key!)** | `.gitignore`, `.env.example` |
| **Least-Privilege CI** | Top-level `contents: read`; write scopes limited per job | **PASS** | `.github/workflows/ci-cd.yml` |

---

## 2. Open Security Action Items (Must Resolve Before Public Launch)

- [ ] **CRITICAL — Rotate previously exposed OpenAI key:** An `OPENAI_API_KEY` value was previously present in `ai-support-service/.env.example` (now scrubbed on disk). Revoke and regenerate it in the OpenAI dashboard immediately.
- [ ] **HIGH — HTTP Rate Limiting:** Not yet configured on `/api/auth/**`, `/api/riders/{id}/location`, `/api/support/ask`, or `/api/payments/webhook`. Implement via reverse proxy/WAF or Redis-backed Bucket4j before exposing publicly.
- [ ] **HIGH — TLS Enforcement:** Configure TLS 1.2/1.3 certificates at the load balancer/reverse proxy (not terminated inside Spring Boot).
- [ ] **HIGH — Internal Network Enforcement:** Ensure `5432`, `6379`, `5672`, `15672`, `9090`, and `8001` are inaccessible from the public internet.
- [ ] **MEDIUM — Secrets Manager:** Move `.env` values to AWS Secrets Manager / GCP Secret Manager / Vault for staging and production.
- [x] **AI internal authentication:** Spring Boot now rejects staging/production startup without a strong `AI_SUPPORT_INTERNAL_TOKEN`; FastAPI returns `503` when `APP_ENV` is staging/production and the token is missing. Configure the same token on both services.
- [ ] **MEDIUM — Live Payment Provider:** Implement real payment provider adapter before accepting real money; keep `PAYMENT_WEBHOOK_SECRET` aligned with the provider webhook config.
- [ ] **LOW — Git History Scan:** Once `git init` is run, keep Gitleaks enabled in CI to block accidental secret commits.
