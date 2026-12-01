"""Verify diagnostic correctness, provider classification, correlation isolation and privacy."""

import asyncio
import logging
from typing import Any
from uuid import UUID

import httpx
import pytest
from openai import APIStatusError, APITimeoutError, RateLimitError
from pydantic import SecretStr

from app import openai_provider
from app.config import load_settings
from app.context_builder import PreparedAIContext
from app.logging_config import bind_correlation, diagnostic_fields, reset_correlation
from app.main import app
from app.openai_provider import InvalidProviderOutput, ProviderFailure, openai_decider

SENTINEL = "SENTINEL-PRIVATE-CONTEXT-7f3a"
PROVIDER_BODY_SENTINEL = "SENTINEL-PROVIDER-BODY-91c2"


class FakeRaw:
    """Stand in for the SDK raw-response wrapper with a fixed provider request identifier."""

    headers = {"x-request-id": "req_test_123"}

    def __init__(self, result: Any) -> None:
        self._result = result

    def parse(self) -> Any:
        return self._result


def fake_client(create: Any) -> type:
    """Build an async client whose chat completion call is controlled by the test."""

    class Completions:
        with_raw_response = type("Raw", (), {"create": staticmethod(create)})

    class Chat:
        completions = Completions()

    class Client:
        chat = Chat()

        def __init__(self, **_: object) -> None:
            return None

        async def __aenter__(self) -> "Client":
            return self

        async def __aexit__(self, *_: object) -> None:
            return None

    return Client


def configured_settings():
    """Use the test environment settings with a placeholder provider credential and models."""
    return load_settings().model_copy(
        update={
            "openai_api_key": SecretStr("sk-test-not-real"),
            "openai_model": "text-test-model",
            "butler_audio_model": "audio-test-model",
        }
    )


def prepared() -> PreparedAIContext:
    """Provide minimal prepared input; its content must never appear in diagnostics."""
    return PreparedAIContext(instructions="instructions", payload={"text": SENTINEL})


def provider_status_error(status: int) -> APIStatusError:
    """Create the SDK's typed status error with a sensitive body and a provider request ID."""
    request = httpx.Request("POST", "https://api.openai.test/v1/chat/completions")
    response = httpx.Response(
        status,
        request=request,
        headers={"x-request-id": "req_status_456"},
        json={"error": {"message": PROVIDER_BODY_SENTINEL, "code": "rate_limit_exceeded"}},
    )
    error_type = RateLimitError if status == 429 else APIStatusError
    return error_type(
        "provider message", response=response, body={"message": PROVIDER_BODY_SENTINEL}
    )


@pytest.mark.asyncio
async def test_provider_timeout_is_classified_and_redacted(monkeypatch, caplog):
    """A timeout surfaces as the timeout reason rather than a generic provider failure."""
    caplog.set_level(logging.DEBUG, logger="app")

    async def create(**_: object) -> None:
        raise APITimeoutError(request=httpx.Request("POST", "https://api.openai.test"))

    monkeypatch.setattr(openai_provider, "AsyncOpenAI", fake_client(create))
    with pytest.raises(ProviderFailure) as failure:
        await openai_decider(configured_settings())(prepared(), None)
    assert failure.value.reason == "timeout"
    assert "reason=timeout" in caplog.text
    assert SENTINEL not in caplog.text


@pytest.mark.asyncio
async def test_rate_limit_status_records_provider_request_id_without_body(monkeypatch, caplog):
    """A rate limit records the stable reason and request ID but never the provider body."""
    caplog.set_level(logging.DEBUG, logger="app")

    async def create(**_: object) -> None:
        raise provider_status_error(429)

    monkeypatch.setattr(openai_provider, "AsyncOpenAI", fake_client(create))
    with pytest.raises(ProviderFailure) as failure:
        await openai_decider(configured_settings())(prepared(), None)
    assert failure.value.reason == "rate_limit_or_quota"
    assert "provider_request_id=req_status_456" in caplog.text
    assert PROVIDER_BODY_SENTINEL not in caplog.text
    assert SENTINEL not in caplog.text


@pytest.mark.asyncio
async def test_malformed_tool_result_is_not_reported_as_validated_decision(monkeypatch, caplog):
    """A completed HTTP call without the decision tool call is transport success, not validation."""
    caplog.set_level(logging.DEBUG, logger="app")

    class Result:
        id = "cmpl_test_1"
        usage = None
        choices: list[Any] = []

    async def create(**_: object) -> FakeRaw:
        return FakeRaw(Result())

    monkeypatch.setattr(openai_provider, "AsyncOpenAI", fake_client(create))
    with pytest.raises(InvalidProviderOutput) as failure:
        await openai_decider(configured_settings())(prepared(), None)
    assert failure.value.reason == "tool_call_count"
    assert any(
        "phase=transport" in line and "outcome=succeeded" in line for line in caplog.messages
    )
    assert any(
        "phase=decision_validation" in line
        and "outcome=failed" in line
        and "reason=tool_call_count" in line
        for line in caplog.messages
    )
    assert not any(
        "phase=decision_validation" in line and "outcome=succeeded" in line
        for line in caplog.messages
    )


@pytest.mark.asyncio
async def test_concurrent_tasks_keep_their_own_correlation():
    """Each asyncio task sees only the identifiers it bound itself."""

    async def work(name: str) -> str:
        token = bind_correlation(interaction_id=name, attempt="1")
        try:
            await asyncio.sleep(0)
            return diagnostic_fields(phase="check")
        finally:
            reset_correlation(token)

    first, second = await asyncio.gather(work("interaction-a"), work("interaction-b"))
    assert "interaction_id=interaction-a" in first and "interaction-b" not in first
    assert "interaction_id=interaction-b" in second and "interaction-a" not in second


@pytest.mark.asyncio
async def test_unmatched_route_logs_template_not_raw_path(caplog):
    """Unknown paths are logged as a bounded template and the response carries a correlation ID."""
    caplog.set_level(logging.DEBUG, logger="app")
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        response = await client.get(f"/private/{SENTINEL}", headers={"X-Request-ID": "not-a-uuid"})
    assert response.status_code == 404
    assert "route=unmatched" in caplog.text
    assert SENTINEL not in caplog.text
    assert response.headers["x-request-id"] != "not-a-uuid"


@pytest.mark.asyncio
async def test_failure_after_cancellation_is_not_reported_as_transition(client, caplog):
    """A failed attempt that can no longer be persisted must not log a failed transition."""
    from uuid import uuid4

    from test_auth import bearer, register

    from app.butler_processing import record_failure
    from app.main import database

    caplog.set_level(logging.DEBUG, logger="app")
    headers = bearer(await register(client))
    account_id = (await client.get("/account/profile", headers=headers)).json()["id"]
    request_id = uuid4()
    await client.put(
        f"/account/interactions/{request_id}",
        headers=headers,
        data={"text": "Remember tea", "timezone": "UTC"},
    )
    await client.post(f"/account/interactions/{request_id}/cancel", headers=headers)
    state = {"account_id": UUID(account_id), "request_id": request_id, "attempt": 1}

    await record_failure(database, state, RuntimeError("provider detail"), 1.0)

    assert "outcome=not_persisted" in caplog.text
    assert "new_state=failed" not in caplog.text
    assert "provider detail" not in caplog.text
