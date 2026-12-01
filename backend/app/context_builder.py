"""Prepare provider-independent Butler instructions and structured runtime information."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime
from typing import TYPE_CHECKING, Literal, TypedDict

from app.instructions.core import BUTLER_CORE
from app.instructions.daily_events import DAILY_EVENTS
from app.instructions.natural_interaction import NATURAL_INTERACTION
from app.instructions.temporal import TEMPORAL_CONTEXT

if TYPE_CHECKING:
    from app.daily_events import EventRecord
    from app.personal_context import ContextRecord


class HistoryMessage(TypedDict):
    """Represent the relevant text and timestamp of a previous conversation turn."""

    author: Literal["user", "butler"]
    text: str
    timestamp: str


@dataclass(frozen=True)
class ButlerContext:
    """Carry the account context already selected by processing."""

    local_now: datetime
    timezone: str
    display_name: str | None
    applicable_context: tuple[ContextRecord, ...]
    additional_context: tuple[ContextRecord, ...]
    history: tuple[HistoryMessage, ...]
    clarification: str | None = None
    events: tuple[EventRecord, ...] = ()
    event_window: tuple[date, date] | None = None


@dataclass(frozen=True)
class InteractionInput:
    """Describe the current input; the provider receives voice bytes separately."""

    medium: Literal["text", "audio"]
    text: str | None
    local_input_at: datetime | None = None


@dataclass(frozen=True)
class PreparedAIContext:
    """Keep the stable prefix separate from the payload of an individual request."""

    instructions: str
    payload: dict[str, object]


# Capabilities the backend can execute now; unavailable ones must never be promised to the user.
AVAILABLE_CAPABILITIES: dict[str, str] = {
    "personal_context": "available",
    "daily_events": "available",
    "reminder_delivery": "unavailable",
    "scheduled_planning": "unavailable",
    "briefings": "unavailable",
    "automatic_achievement": "unavailable",
}


def build_interaction_context(
    context: ButlerContext, interaction: InteractionInput
) -> PreparedAIContext:
    """Assemble Natural Interaction input without database reads or provider concerns."""
    return PreparedAIContext(
        instructions="\n\n".join(
            (BUTLER_CORE, TEMPORAL_CONTEXT, NATURAL_INTERACTION, DAILY_EVENTS)
        ),
        payload={
            "current_circumstances": {
                "local_date": context.local_now.date().isoformat(),
                "local_time": context.local_now.time().isoformat(),
                "timezone": context.timezone,
            },
            "user_profile": {"display_name": context.display_name},
            "applicable_context": [
                record.model_dump(mode="json") for record in context.applicable_context
            ],
            "additional_context": [
                record.model_dump(mode="json") for record in context.additional_context
            ],
            "daily_events": {
                "window": {
                    "first_date": context.event_window[0].isoformat(),
                    "last_date": context.event_window[1].isoformat(),
                }
                if context.event_window
                else None,
                "items": [event.model_dump(mode="json") for event in context.events],
            },
            "capabilities": AVAILABLE_CAPABILITIES,
            "recent_conversation": list(context.history),
            "applicable_clarification": context.clarification,
            "current_input": {
                "medium": interaction.medium,
                "text": interaction.text,
                "local_input_at": interaction.local_input_at.isoformat()
                if interaction.local_input_at
                else None,
            },
        },
    )
