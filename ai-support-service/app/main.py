import hmac
import json
import logging
import os
import threading
import time
import uuid
from pathlib import Path

from fastapi import FastAPI, Header, HTTPException, Request, Response
from fastapi.responses import PlainTextResponse

from .grounding import SYSTEM_PROMPT, build_user_prompt, verify_grounding
from .llm_provider import LLMProvider, build_llm_provider_from_env
from .schemas import ComposeRequest, ComposeResponse

try:
    from dotenv import load_dotenv

    load_dotenv(dotenv_path=Path(__file__).resolve().parents[1] / ".env", override=False)
except ImportError:
    pass

logger = logging.getLogger("tomato.ai_support")
if not logger.handlers:
    handler = logging.StreamHandler()
    handler.setFormatter(logging.Formatter("%(message)s"))
    logger.addHandler(handler)
logger.setLevel(os.getenv("LOG_LEVEL", "INFO").upper())

app = FastAPI(title="Tomato Live AI Support Service", version="0.1.0")
_provider: LLMProvider = build_llm_provider_from_env()

_metrics_lock = threading.Lock()
_metrics = {
    "requests_total": 0,
    "errors_total": 0,
    "provider_failures_total": 0,
    "duration_seconds_sum": 0.0,
    "duration_seconds_count": 0,
}


def _record_metric(duration_seconds: float, is_error: bool) -> None:
    with _metrics_lock:
        _metrics["requests_total"] += 1
        _metrics["duration_seconds_sum"] += duration_seconds
        _metrics["duration_seconds_count"] += 1
        if is_error:
            _metrics["errors_total"] += 1


def _inc_provider_failure() -> None:
    with _metrics_lock:
        _metrics["provider_failures_total"] += 1


def _log_json(level: int, event: str, **fields: object) -> None:
    payload = {"service": "ai-support-service", "event": event, **fields}
    logger.log(level, json.dumps(payload, default=str))


@app.middleware("http")
async def observe_requests(request: Request, call_next) -> Response:
    trace_id = request.headers.get("X-Trace-Id") or str(uuid.uuid4())
    start = time.perf_counter()
    status_code = 500
    try:
        response = await call_next(request)
        status_code = response.status_code
        response.headers["X-Trace-Id"] = trace_id
        return response
    except Exception as exc:
        _log_json(
            logging.ERROR,
            "unhandled_exception",
            traceId=trace_id,
            method=request.method,
            path=request.url.path,
            errorType=type(exc).__name__,
        )
        raise
    finally:
        elapsed = time.perf_counter() - start
        if request.url.path not in ("/health", "/metrics"):
            _record_metric(elapsed, is_error=status_code >= 400)
            _log_json(
                logging.INFO if status_code < 400 else logging.WARNING,
                "http_request",
                traceId=trace_id,
                method=request.method,
                path=request.url.path,
                status=status_code,
                durationMs=round(elapsed * 1000.0, 2),
            )


@app.get("/health")
def health() -> dict:
    return {"status": "ok", "provider": _provider.name}


@app.get("/metrics", response_class=PlainTextResponse)
def metrics() -> str:
    with _metrics_lock:
        snapshot = dict(_metrics)
    lines = [
        "# HELP ai_support_requests_total Total non-probe HTTP requests handled.",
        "# TYPE ai_support_requests_total counter",
        f"ai_support_requests_total {snapshot['requests_total']}",
        "# HELP ai_support_request_errors_total Total HTTP requests returning status >= 400.",
        "# TYPE ai_support_request_errors_total counter",
        f"ai_support_request_errors_total {snapshot['errors_total']}",
        "# HELP ai_support_provider_failures_total Total unavailable/failed LLM compose attempts.",
        "# TYPE ai_support_provider_failures_total counter",
        f"ai_support_provider_failures_total {snapshot['provider_failures_total']}",
        "# HELP ai_support_request_duration_seconds Total request latency summary.",
        "# TYPE ai_support_request_duration_seconds summary",
        f"ai_support_request_duration_seconds_sum {snapshot['duration_seconds_sum']:.6f}",
        f"ai_support_request_duration_seconds_count {snapshot['duration_seconds_count']}",
    ]
    return "\n".join(lines) + "\n"


@app.post("/v1/support/compose", response_model=ComposeResponse)
def compose(
    request: ComposeRequest,
    x_internal_token: str | None = Header(default=None, alias="X-Internal-Token"),
) -> ComposeResponse:
    expected_token = os.getenv("AI_SUPPORT_INTERNAL_TOKEN", "").strip()
    app_environment = os.getenv("APP_ENV", "development").strip().lower()
    token_required = app_environment in {"staging", "prod", "production"}
    if token_required and not expected_token:
        raise HTTPException(status_code=503, detail="Internal service authentication is not configured")
    if expected_token and not hmac.compare_digest(x_internal_token or "", expected_token):
        raise HTTPException(status_code=401, detail="Invalid internal service token")
    if request.intent == "UNSUPPORTED":
        return ComposeResponse(
            available=True,
            answer="I can only help with 'Where is my order?' and 'Why is my order late?'.",
            provider="policy",
            grounded=True,
        )

    order_status = (request.evidence or {}).get("orderStatus")
    if not request.evidence or not isinstance(order_status, dict) or not order_status.get("status"):
        return ComposeResponse(
            available=False,
            answer="Order status information is currently unavailable from the backend.",
            provider=_provider.name,
            grounded=True,
            reasons=["missing_backend_evidence"],
        )

    user_prompt = build_user_prompt(request.question, request.intent, request.evidence)
    generated = _provider.generate(SYSTEM_PROMPT, user_prompt)
    if not generated:
        _inc_provider_failure()
        return ComposeResponse(
            available=False,
            answer=None,
            provider=_provider.name,
            grounded=True,
            reasons=["llm_provider_unavailable"],
        )

    grounded, reasons = verify_grounding(generated, request.evidence)
    if not grounded:
        _inc_provider_failure()
        return ComposeResponse(
            available=False,
            answer=None,
            provider=_provider.name,
            grounded=False,
            reasons=reasons,
        )

    return ComposeResponse(
        available=True,
        answer=generated,
        provider=_provider.name,
        grounded=True,
    )
