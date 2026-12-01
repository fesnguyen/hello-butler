"""Translate prepared context into one OpenAI tool call, classify provider outcomes and validate it.

Transport success and decision validity are logged separately: a completed HTTP call with a
malformed tool result is never reported as a validated Butler decision.
"""

import base64
import json
import logging
import time
from collections.abc import Awaitable, Callable
from typing import Annotated, Any, cast

from openai import (
    APIConnectionError,
    APIStatusError,
    APITimeoutError,
    AsyncOpenAI,
    AuthenticationError,
    BadRequestError,
    NotFoundError,
    PermissionDeniedError,
    RateLimitError,
)
from openai.types.chat import ChatCompletion, ChatCompletionMessageParam
from pydantic import BaseModel, ConfigDict, Field, StringConstraints, TypeAdapter, ValidationError

from app.config import Settings
from app.context_builder import PreparedAIContext
from app.daily_events import EventOperation
from app.logging_config import diagnostic_fields, provider_code
from app.personal_context import ContextMutation

logger = logging.getLogger(__name__)

Reply = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=10000)]


class ContextProposal(BaseModel):
    """Describe a mutation and any preceding proposals that must succeed first."""

    model_config = ConfigDict(extra="forbid")
    change: ContextMutation
    depends_on: list[int] = Field(default_factory=list, max_length=12)


class InteractionCapacityError(RuntimeError):
    """Report provider input capacity without exposing provider error details."""


class ProviderFailure(RuntimeError):
    """Carry a stable provider failure reason code without provider error text."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


class InvalidProviderOutput(ValueError):
    """Report a completed provider call whose tool result cannot become a Butler decision."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


class ButlerDecision(BaseModel):
    """Validate one provider result before processing can apply its proposals."""

    model_config = ConfigDict(extra="forbid")
    transcript: Reply | None = None
    proposals: list[ContextProposal | None] = Field(max_length=12)
    event_operations: list[EventOperation | None] = Field(default_factory=list, max_length=12)
    response: Reply = Field(description="Reply used when every proposed change succeeds.")
    independent_response: Reply | None = Field(
        default=None,
        description="Answer that remains true even if every proposed change fails.",
    )
    clarification: Reply | None = None


DecideInteraction = Callable[[PreparedAIContext, bytes | None], Awaitable[ButlerDecision]]


EVENT_OPERATION: TypeAdapter[Any] = TypeAdapter(EventOperation)  # pyright: ignore[reportArgumentType]


def parse_decision(arguments: str) -> ButlerDecision:
    """Record malformed individual operations without rejecting independent valid ones."""
    decoded: object = json.loads(arguments)
    if not isinstance(decoded, dict):
        raise ValueError("Invalid Butler decision")
    payload = cast(dict[str, object], decoded)
    raw = payload.get("proposals")
    if isinstance(raw, list):
        proposals = cast(list[object], raw)
        if len(proposals) <= 12:
            validated: list[ContextProposal | None] = []
            for value in proposals:
                try:
                    validated.append(ContextProposal.model_validate(value))
                except ValueError:
                    validated.append(None)
            payload["proposals"] = validated
    raw_events = payload.get("event_operations")
    if isinstance(raw_events, list):
        operations = cast(list[object], raw_events)
        if len(operations) <= 12:
            parsed: list[object] = []
            for value in operations:
                try:
                    parsed.append(EVENT_OPERATION.validate_python(value))
                except ValidationError:
                    parsed.append(None)
            payload["event_operations"] = parsed
    return ButlerDecision.model_validate(payload)


def classify_status_error(exc: APIStatusError) -> str:
    """Map provider HTTP status and code to a stable reason without copying the error body."""
    if provider_code(exc.code) == "context_length_exceeded" or exc.status_code == 413:
        return "capacity_limit"
    if isinstance(exc, AuthenticationError | PermissionDeniedError):
        return "authentication" if isinstance(exc, AuthenticationError) else "permission_denied"
    if isinstance(exc, NotFoundError):
        return "unavailable_model"
    if isinstance(exc, RateLimitError):
        return "rate_limit_or_quota"
    if isinstance(exc, BadRequestError):
        return "invalid_request"
    if exc.status_code >= 500:
        return "provider_service_failure"
    return "provider_error"


def validate_decision(result: ChatCompletion, audio: bytes | None) -> ButlerDecision:
    """Confirm the single forced tool call and its structure before any mutation is applied."""
    calls = result.choices[0].message.tool_calls if result.choices else None
    if not calls or len(calls) != 1:
        raise InvalidProviderOutput("tool_call_count")
    call = calls[0]
    if call.type != "function" or call.function.name != "butler_decision":
        raise InvalidProviderOutput("unexpected_tool")
    try:
        decision = parse_decision(call.function.arguments)
    except ValueError as exc:
        raise InvalidProviderOutput("invalid_arguments") from exc
    if audio is not None and decision.transcript is None:
        raise InvalidProviderOutput("missing_transcript")
    return decision


def openai_decider(settings: Settings) -> DecideInteraction:
    """Use the configured model for text or audio with one common decision contract."""

    async def decide(context: PreparedAIContext, audio: bytes | None) -> ButlerDecision:
        # 1. Confirm the configuration for this medium without contacting the provider.
        medium = "audio" if audio is not None else "text"
        model = settings.butler_audio_model if audio is not None else settings.openai_model
        key = settings.openai_api_key.get_secret_value() if settings.openai_api_key else None
        if not model or not key:
            logger.warning(
                "%s",
                diagnostic_fields(
                    component="provider",
                    phase="configuration",
                    medium=medium,
                    outcome="rejected",
                    reason="missing_configuration",
                ),
            )
            raise ProviderFailure("missing_configuration")

        # 2. Build the request with the same single tool-call contract as before.
        payload = json.dumps(context.payload, ensure_ascii=False)
        messages: list[ChatCompletionMessageParam] = [
            {"role": "system", "content": context.instructions}
        ]
        if audio is None:
            messages.append({"role": "user", "content": payload})
        else:
            messages.append(
                {
                    "role": "user",
                    "content": [
                        {"type": "text", "text": payload},
                        {
                            "type": "input_audio",
                            "input_audio": {
                                "format": "wav",
                                "data": base64.b64encode(audio).decode("ascii"),
                            },
                        },
                    ],
                }
            )

        # 3. Invoke the provider once and keep its request identifier for correlation.
        started = time.perf_counter()
        try:
            async with AsyncOpenAI(api_key=key, timeout=90, max_retries=0) as client:
                raw = await client.chat.completions.with_raw_response.create(
                    model=model,
                    messages=messages,
                    modalities=["text"],
                    store=False,
                    tools=[
                        {
                            "type": "function",
                            "function": {
                                "name": "butler_decision",
                                "description": "Return a transcript, proposals and a reply.",
                                "parameters": ButlerDecision.model_json_schema(),
                            },
                        }
                    ],
                    tool_choice={"type": "function", "function": {"name": "butler_decision"}},
                )
            result = raw.parse()
        except APIStatusError as exc:
            reason = classify_status_error(exc)
            logger.warning(
                "%s",
                diagnostic_fields(
                    component="provider",
                    phase="transport",
                    model=model,
                    medium=medium,
                    outcome="failed",
                    reason=reason,
                    duration_ms=_elapsed_ms(started),
                    provider_status=exc.status_code,
                    provider_error_code=provider_code(exc.code),
                    provider_request_id=exc.request_id,
                ),
            )
            if reason == "capacity_limit":
                raise InteractionCapacityError from exc
            raise ProviderFailure(reason) from exc
        except APITimeoutError as exc:
            _log_transport_failure(model, medium, started, "timeout", exc)
            raise ProviderFailure("timeout") from exc
        except APIConnectionError as exc:
            _log_transport_failure(model, medium, started, "connectivity_failure", exc)
            raise ProviderFailure("connectivity_failure") from exc

        # 4. Record provider usage as transport success, then validate the decision separately.
        usage = result.usage
        usage_details = usage.prompt_tokens_details if usage else None
        logger.info(
            "%s",
            diagnostic_fields(
                component="provider",
                phase="transport",
                model=model,
                medium=medium,
                outcome="succeeded",
                duration_ms=_elapsed_ms(started),
                input_tokens=usage.prompt_tokens if usage else None,
                output_tokens=usage.completion_tokens if usage else None,
                cached_input_tokens=usage_details.cached_tokens if usage_details else None,
                audio_input_tokens=getattr(usage_details, "audio_tokens", None)
                if usage_details
                else None,
                provider_request_id=raw.headers.get("x-request-id"),
                provider_completion_id=result.id,
            ),
        )
        try:
            decision = validate_decision(result, audio)
        except InvalidProviderOutput as exc:
            logger.warning(
                "%s",
                diagnostic_fields(
                    component="provider",
                    phase="decision_validation",
                    medium=medium,
                    outcome="failed",
                    reason=exc.reason,
                ),
            )
            raise
        logger.info(
            "%s",
            diagnostic_fields(
                component="provider",
                phase="decision_validation",
                medium=medium,
                outcome="succeeded",
            ),
        )
        return decision

    return decide


def _elapsed_ms(started: float) -> float:
    """Measure provider wall time with a monotonic clock in milliseconds."""
    return round((time.perf_counter() - started) * 1000, 1)


def _log_transport_failure(
    model: str, medium: str, started: float, reason: str, exc: BaseException
) -> None:
    """Record a transport failure by reason and exception type, never by message text."""
    logger.warning(
        "%s",
        diagnostic_fields(
            component="provider",
            phase="transport",
            model=model,
            medium=medium,
            outcome="failed",
            reason=reason,
            duration_ms=_elapsed_ms(started),
            exception_type=type(exc).__name__,
        ),
    )
