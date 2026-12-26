import logging
import os
from abc import ABC, abstractmethod
from typing import Any, Optional

import httpx

logger = logging.getLogger(__name__)

DEFAULT_OPENAI_MODEL = "gpt-4.1-mini"
DEFAULT_TIMEOUT_SECONDS = 5.0


class LLMProvider(ABC):
    @property
    @abstractmethod
    def name(self) -> str:
        raise NotImplementedError

    @abstractmethod
    def generate(self, system_prompt: str, user_prompt: str) -> Optional[str]:
        raise NotImplementedError


class UnavailableLLMProvider(LLMProvider):
    @property
    def name(self) -> str:
        return "unavailable"

    def generate(self, system_prompt: str, user_prompt: str) -> Optional[str]:
        return None


class OpenAILLMProvider(LLMProvider):
    """Official OpenAI Python SDK provider with strict timeouts and safe error logging."""

    def __init__(
        self,
        api_key: str,
        model: str = DEFAULT_OPENAI_MODEL,
        timeout_seconds: float = DEFAULT_TIMEOUT_SECONDS,
        base_url: Optional[str] = None,
        client: Any = None,
    ) -> None:
        if not api_key or not api_key.strip():
            raise ValueError("OPENAI_API_KEY must be configured for OpenAILLMProvider")

        self._model = model.strip() or DEFAULT_OPENAI_MODEL
        self._timeout = timeout_seconds

        if client is not None:
            self._client = client
        else:
            from openai import OpenAI

            kwargs: dict[str, Any] = {
                "api_key": api_key.strip(),
                "timeout": timeout_seconds,
                "max_retries": 1,
            }
            if base_url and base_url.strip():
                kwargs["base_url"] = base_url.strip()
            self._client = OpenAI(**kwargs)

    @property
    def name(self) -> str:
        return f"openai:{self._model}"

    def generate(self, system_prompt: str, user_prompt: str) -> Optional[str]:
        try:
            completion = self._client.chat.completions.create(
                model=self._model,
                temperature=0.0,
                messages=[
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": user_prompt},
                ],
                timeout=self._timeout,
            )
            choices = getattr(completion, "choices", None) or []
            if not choices:
                logger.warning("openai_empty_choices model=%s", self._model)
                return None
            content = getattr(choices[0].message, "content", None)
            if not content or not content.strip():
                logger.warning("openai_empty_content model=%s", self._model)
                return None
            return content.strip()
        except Exception as exc:
            # Never log API keys, headers, or request payloads.
            status_code = getattr(exc, "status_code", None)
            if status_code is not None:
                logger.warning(
                    "openai_request_failed model=%s error_type=%s status_code=%s",
                    self._model,
                    type(exc).__name__,
                    status_code,
                )
            else:
                logger.warning(
                    "openai_request_failed model=%s error_type=%s",
                    self._model,
                    type(exc).__name__,
                )
            return None


class OpenAICompatibleLLMProvider(LLMProvider):
    """Legacy HTTP provider retained for custom OpenAI-compatible endpoints."""

    def __init__(self, api_key: str, base_url: str, model: str, timeout_seconds: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        self._api_key = api_key
        self._base_url = base_url.rstrip("/")
        self._model = model
        self._timeout = timeout_seconds

    @property
    def name(self) -> str:
        return f"openai-compatible:{self._model}"

    def generate(self, system_prompt: str, user_prompt: str) -> Optional[str]:
        headers = {
            "Authorization": f"Bearer {self._api_key}",
            "Content-Type": "application/json",
        }
        payload = {
            "model": self._model,
            "temperature": 0.0,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
        }
        try:
            with httpx.Client(timeout=self._timeout) as client:
                response = client.post(f"{self._base_url}/chat/completions", headers=headers, json=payload)
                response.raise_for_status()
                data = response.json()
                return data["choices"][0]["message"]["content"].strip()
        except Exception as exc:
            logger.warning("openai_compatible_request_failed model=%s error_type=%s", self._model, type(exc).__name__)
            return None


def _parse_timeout(raw: str) -> float:
    try:
        value = float(raw)
        return value if value > 0 else DEFAULT_TIMEOUT_SECONDS
    except (TypeError, ValueError):
        return DEFAULT_TIMEOUT_SECONDS


def build_llm_provider_from_env() -> LLMProvider:
    provider_name = os.getenv("LLM_PROVIDER", "unavailable").strip().lower()
    api_key = (os.getenv("OPENAI_API_KEY") or os.getenv("LLM_API_KEY") or "").strip()
    if provider_name == "openai" and api_key:
        model = (os.getenv("OPENAI_MODEL") or os.getenv("LLM_MODEL") or DEFAULT_OPENAI_MODEL).strip()
        base_url = (os.getenv("OPENAI_BASE_URL") or os.getenv("LLM_BASE_URL") or "").strip() or None
        timeout_seconds = _parse_timeout(
            os.getenv("OPENAI_TIMEOUT_SECONDS") or os.getenv("LLM_TIMEOUT_SECONDS") or str(DEFAULT_TIMEOUT_SECONDS)
        )
        return OpenAILLMProvider(
            api_key=api_key,
            model=model,
            timeout_seconds=timeout_seconds,
            base_url=base_url,
        )
    return UnavailableLLMProvider()
