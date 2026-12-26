import os
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.llm_provider import (
    DEFAULT_OPENAI_MODEL,
    OpenAILLMProvider,
    UnavailableLLMProvider,
    build_llm_provider_from_env,
)
from app.schemas import ComposeRequest


def _mock_completion(content: str) -> SimpleNamespace:
    return SimpleNamespace(choices=[SimpleNamespace(message=SimpleNamespace(content=content))])


class OpenAIProviderTests(unittest.TestCase):
    def test_factory_returns_unavailable_without_key_or_provider(self):
        with patch.dict(os.environ, {}, clear=True):
            provider = build_llm_provider_from_env()
            self.assertIsInstance(provider, UnavailableLLMProvider)
            self.assertEqual(provider.name, "unavailable")

        with patch.dict(os.environ, {"LLM_PROVIDER": "openai"}, clear=True):
            provider = build_llm_provider_from_env()
            self.assertIsInstance(provider, UnavailableLLMProvider)

    def test_factory_configures_openai_provider_with_default_model(self):
        fake_client = MagicMock()
        with patch.dict(
            os.environ,
            {"LLM_PROVIDER": "openai", "OPENAI_API_KEY": "sk-test-fake-key"},
            clear=True,
        ), patch("openai.OpenAI", return_value=fake_client) as openai_ctor:
            provider = build_llm_provider_from_env()
            self.assertIsInstance(provider, OpenAILLMProvider)
            self.assertEqual(provider.name, f"openai:{DEFAULT_OPENAI_MODEL}")
            openai_ctor.assert_called_once()
            self.assertEqual(openai_ctor.call_args.kwargs["api_key"], "sk-test-fake-key")
            self.assertEqual(openai_ctor.call_args.kwargs["timeout"], 5.0)

    def test_generate_uses_mocked_openai_sdk_and_handles_errors_without_leaking_key(self):
        fake_client = MagicMock()
        fake_client.chat.completions.create.return_value = _mock_completion(
            "  Your order is PREPARING. ETA is currently unavailable.  "
        )
        secret_key = "sk-test-do-not-leak-12345"
        provider = OpenAILLMProvider(
            api_key=secret_key,
            model="gpt-4.1-mini",
            timeout_seconds=4.0,
            client=fake_client,
        )
        answer = provider.generate("system instructions", "where is my order?")
        self.assertEqual(answer, "Your order is PREPARING. ETA is currently unavailable.")
        fake_client.chat.completions.create.assert_called_once()
        call_kwargs = fake_client.chat.completions.create.call_args.kwargs
        self.assertEqual(call_kwargs["model"], "gpt-4.1-mini")
        self.assertEqual(call_kwargs["temperature"], 0.0)
        self.assertEqual(call_kwargs["timeout"], 4.0)

        # Simulate timeout / API error and confirm API key is never logged
        err = TimeoutError("request timed out")
        fake_client.chat.completions.create.side_effect = err
        with self.assertLogs("app.llm_provider", level="WARNING") as cm:
            self.assertIsNone(provider.generate("system", "user"))
        joined_logs = "\n".join(cm.output)
        self.assertNotIn(secret_key, joined_logs)
        self.assertIn("TimeoutError", joined_logs)

    def test_internal_token_is_required_and_fail_closed_in_staging(self):
        try:
            from fastapi import HTTPException
            from app import main as app_main
        except ImportError:
            self.skipTest("fastapi/pydantic not installed in this Python interpreter")

        request = ComposeRequest(question="Tell me a joke", intent="UNSUPPORTED", evidence={})
        with patch.dict(os.environ, {"APP_ENV": "staging"}, clear=True):
            with self.assertRaises(HTTPException) as missing:
                app_main.compose(request)
            self.assertEqual(missing.exception.status_code, 503)

        with patch.dict(
            os.environ,
            {"APP_ENV": "production", "AI_SUPPORT_INTERNAL_TOKEN": "a" * 40},
            clear=True,
        ):
            with self.assertRaises(HTTPException) as invalid:
                app_main.compose(request, x_internal_token="wrong")
            self.assertEqual(invalid.exception.status_code, 401)

            response = app_main.compose(request, x_internal_token="a" * 40)
            self.assertTrue(response.available)
            self.assertEqual(response.provider, "policy")

    def test_compose_endpoints_with_mocked_provider_and_grounding(self):
        try:
            from app import main as app_main
        except ImportError:
            self.skipTest("fastapi/pydantic not installed in this Python interpreter")

        mock_provider = MagicMock()
        mock_provider.name = "openai:gpt-4.1-mini"

        with patch.object(app_main, "_provider", mock_provider):
            # Health endpoint
            self.assertEqual(app_main.health(), {"status": "ok", "provider": "openai:gpt-4.1-mini"})

            # Unsupported intent bypasses LLM
            res_unsupported = app_main.compose(
                ComposeRequest(question="Tell me a joke", intent="UNSUPPORTED", evidence={})
            )
            self.assertTrue(res_unsupported.available)
            self.assertEqual(res_unsupported.provider, "policy")
            mock_provider.generate.assert_not_called()

            # Missing backend evidence returns explicit unavailable without calling LLM
            res_missing = app_main.compose(
                ComposeRequest(question="Where is my order?", intent="WHERE_IS_MY_ORDER", evidence={})
            )
            self.assertFalse(res_missing.available)
            self.assertIn("missing_backend_evidence", res_missing.reasons)
            mock_provider.generate.assert_not_called()

            # WHERE_IS_MY_ORDER grounded answer
            evidence = {
                "orderStatus": {"status": "READY_FOR_PICKUP"},
                "eta": {"status": "UNAVAILABLE"},
                "riderLocation": {"available": False},
                "delayEvidence": {"cause": "RIDER_ASSIGNMENT_DELAY"},
            }
            mock_provider.generate.return_value = (
                "Your order is READY_FOR_PICKUP. Live rider location and ETA are currently unavailable."
            )
            res_where = app_main.compose(
                ComposeRequest(question="Where is my order?", intent="WHERE_IS_MY_ORDER", evidence=evidence)
            )
            self.assertTrue(res_where.available)
            self.assertTrue(res_where.grounded)
            self.assertEqual(res_where.provider, "openai:gpt-4.1-mini")

            # WHY_IS_MY_ORDER_LATE grounded answer
            mock_provider.generate.return_value = (
                "The delay is classified as RIDER_ASSIGNMENT_DELAY. ETA is currently unavailable."
            )
            res_late = app_main.compose(
                ComposeRequest(question="Why is my order late?", intent="WHY_IS_MY_ORDER_LATE", evidence=evidence)
            )
            self.assertTrue(res_late.available)
            self.assertTrue(res_late.grounded)

            # Fabricated OpenAI claim rejected by grounding.py
            mock_provider.generate.return_value = (
                "Your order has been delivered and there was heavy traffic; ETA is 5 minutes."
            )
            res_fab = app_main.compose(
                ComposeRequest(question="Why is my order late?", intent="WHY_IS_MY_ORDER_LATE", evidence=evidence)
            )
            self.assertFalse(res_fab.available)
            self.assertFalse(res_fab.grounded)
            self.assertIn("fabricated_delivered_claim", res_fab.reasons)
            self.assertIn("fabricated_traffic_delay", res_fab.reasons)
            self.assertIn("fabricated_eta_minutes", res_fab.reasons)

            # Provider returns None (timeout / outage)
            mock_provider.generate.return_value = None
            res_down = app_main.compose(
                ComposeRequest(question="Where is my order?", intent="WHERE_IS_MY_ORDER", evidence=evidence)
            )
            self.assertFalse(res_down.available)
            self.assertIn("llm_provider_unavailable", res_down.reasons)


if __name__ == "__main__":
    unittest.main()
