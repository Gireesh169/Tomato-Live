# Tomato Live — Phase 7 Report: OpenAI AI Customer Support

**Date:** 2026-12-25  
**Environment:** macOS Monterey 12.7.6 (`x86_64`), Temurin JDK `21.0.12`, Spring Boot `3.5.16`, Python `3.15.3` (`ai-support-service/venv`).

---

## 1. Changes Made in Phase 7

- **Expanded supported customer question intents ([SupportOrchestratorService.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/support/service/SupportOrchestratorService.java)):**
  - Now accurately classifies *"Has my restaurant accepted my order?"*, *"Is my food ready?"*, *"Has the rider picked up my order?"*, *"What is my estimated delivery time?"*, *"Where is my delivery rider?"*, *"What is the current order status?"*, *"Where is my order?"*, and *"Why is my order late?"* while still refusing unrelated prompts (`UNSUPPORTED`).
- **Optional internal service authentication (`X-Internal-Token`):**
  - [FastApiAiSupportClient.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/support/client/FastApiAiSupportClient.java) reads `AI_SUPPORT_INTERNAL_TOKEN` from environment and sends `X-Internal-Token` header when configured.
  - [main.py](file:///Users/apple/Documents/3@year/projects/Tomato_project/ai-support-service/app/main.py) validates `X-Internal-Token` with constant-time `hmac.compare_digest` when `AI_SUPPORT_INTERNAL_TOKEN` is set (returning `401` on mismatch/missing).
- **Existing official OpenAI SDK integration preserved:** `OpenAILLMProvider` (`gpt-4.1-mini` default, `temperature=0.0`, timeouts, `max_retries=1`, zero key logging), `grounding.py`, missing-evidence guard, and `test_openai_provider.py`.
- **Tests extended:** Added intent assertions for all required order/ETA questions in `SupportModuleTest.java`.
- **Architecture doc:** Created [AI_SUPPORT_ARCHITECTURE.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/AI_SUPPORT_ARCHITECTURE.md).

---

## 2. Verification Results (Actual Execution)

| Check | Command | Actual Result |
| --- | --- | --- |
| FastAPI health & internal token check | `TestClient` against `app.main:app` | `HEALTH: 200 {'status': 'ok', 'provider': 'unavailable'}`, `INTERNAL_TOKEN_MISSING: 401`, `INTERNAL_TOKEN_VALID_EMPTY_EVIDENCE: 200` |
| Python pytest | `ai-support-service/venv/bin/pytest -v ai-support-service/tests` | **`5 passed, 1 failed in 0.81s`** — sole failure is `ModuleNotFoundError: No module named 'openai'` (package not yet installed in `venv`) |
| Spring Boot support tests | `mvn -B -o test -Dtest=SupportModuleTest,SupportControllerWebTest` | **`Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`15.485 s`) |

---

## 3. Remaining Manual Actions Before Marking Full Live OpenAI E2E Complete

1. **Rotate** the OpenAI key that was previously pasted in `ai-support-service/.env.example` (already scrubbed on disk).
2. **Install `openai` SDK** in `ai-support-service/venv`:
   ```bash
   ai-support-service/venv/bin/pip install -r ai-support-service/requirements.txt
   ai-support-service/venv/bin/pytest -v ai-support-service/tests
   ```
3. **Create local `ai-support-service/.env`** with `LLM_PROVIDER=openai`, rotated `OPENAI_API_KEY`, `OPENAI_MODEL=gpt-4.1-mini`, and optional `AI_SUPPORT_INTERNAL_TOKEN`.
4. **Set in root `.env`:** `AI_SUPPORT_SERVICE_URL=http://127.0.0.1:8000`, `AI_SUPPORT_TIMEOUT_MS=8000`, and matching `AI_SUPPORT_INTERNAL_TOKEN`.
5. **Frontend integration:** React support chat will be built in Phase 9 once the frontend project is scaffolded.
