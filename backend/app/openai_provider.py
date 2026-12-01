"""Translate prepared context into one OpenAI tool call and validate its result."""

import base64
import json
from collections.abc import Awaitable, Callable
from typing import Annotated, cast

from openai import APIStatusError, AsyncOpenAI
from openai.types.chat import ChatCompletionMessageParam
from pydantic import BaseModel, ConfigDict, Field, StringConstraints

from app.config import Settings
from app.context_builder import PreparedAIContext
from app.personal_context import ContextMutation

Reply = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=10000)]


class ContextProposal(BaseModel):
    """Describe a mutation and any preceding proposals that must succeed first."""

    model_config = ConfigDict(extra="forbid")
    change: ContextMutation
    depends_on: list[int] = Field(default_factory=list, max_length=12)


class InteractionCapacityError(RuntimeError):
    """Report provider input capacity without exposing provider error details."""


class ButlerDecision(BaseModel):
    """Validate one provider result before processing can apply its proposals."""

    model_config = ConfigDict(extra="forbid")
    transcript: Reply | None = None
    proposals: list[ContextProposal | None] = Field(max_length=12)
    response: Reply = Field(description="Reply used when every proposed change succeeds.")
    independent_response: Reply | None = Field(
        default=None,
        description="Answer that remains true even if every proposed change fails.",
    )
    clarification: Reply | None = None


DecideInteraction = Callable[[PreparedAIContext, bytes | None], Awaitable[ButlerDecision]]


def parse_decision(arguments: str) -> ButlerDecision:
    """Record malformed individual proposals without rejecting independent valid ones."""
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
    return ButlerDecision.model_validate(payload)


def openai_decider(settings: Settings) -> DecideInteraction:
    """Use the configured model for text or audio with one common decision contract."""

    async def decide(context: PreparedAIContext, audio: bytes | None) -> ButlerDecision:
        model = settings.butler_audio_model if audio is not None else settings.openai_model
        key = settings.openai_api_key.get_secret_value() if settings.openai_api_key else None
        if not model or not key:
            raise RuntimeError("Butler model is not configured")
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
        try:
            async with AsyncOpenAI(api_key=key, timeout=90, max_retries=0) as client:
                result = await client.chat.completions.create(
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
        except APIStatusError as exc:
            if exc.code == "context_length_exceeded" or exc.status_code == 413:
                raise InteractionCapacityError from exc
            raise
        calls = result.choices[0].message.tool_calls if result.choices else None
        if not calls or len(calls) != 1:
            raise ValueError("Expected one Butler decision")
        call = calls[0]
        if call.type != "function" or call.function.name != "butler_decision":
            raise ValueError("Unexpected provider tool")
        decision = parse_decision(call.function.arguments)
        if audio is not None and decision.transcript is None:
            raise ValueError("The provider did not return a transcript")
        return decision

    return decide
