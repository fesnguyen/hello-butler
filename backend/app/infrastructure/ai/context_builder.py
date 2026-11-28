"""Build trusted instructions and runtime data for each Butler AI operation."""

from app.application.butler import ButlerContext, ButlerInteractionProposal
from app.application.planning.contracts import DayPlanningInput, GoodNightSummaryInput

from .instructions.daily_planning import DAY_PLANNING_INSTRUCTIONS
from .instructions.good_night_summary import GOOD_NIGHT_SUMMARY_INSTRUCTIONS
from .instructions.interaction import BUTLER_INTERACTION_INSTRUCTIONS
from .instructions.morning_brief import MORNING_BRIEF_INSTRUCTIONS
from .instructions.temporal import TEMPORAL_CONTEXT_INSTRUCTIONS


def interaction(
    *,
    message: str | None,
    interaction_mode: str,
    now: str,
    timezone: str,
    context: ButlerContext,
) -> tuple[str, dict[str, object]]:
    """Prepare the current interaction and conversation data for the structured tool call."""
    return (
        f"{BUTLER_INTERACTION_INSTRUCTIONS}\n\n{TEMPORAL_CONTEXT_INSTRUCTIONS}",
        {
            "message": message,
            "interaction_mode": interaction_mode,
            "now": now,
            "timezone": timezone,
            "context": context.model_dump(mode="json"),
            "output_schema": ButlerInteractionProposal.model_json_schema(),
        },
    )


def daily_plan(planning_input: DayPlanningInput) -> tuple[str, dict[str, object]]:
    """Prepare rules and planning inputs with both generation time and target date."""
    return (
        f"{DAY_PLANNING_INSTRUCTIONS}\n\n{TEMPORAL_CONTEXT_INSTRUCTIONS}",
        planning_input.model_dump(mode="json"),
    )


def morning_brief(
    planning_input: DayPlanningInput, final_events: list[dict[str, object]]
) -> tuple[str, dict[str, object]]:
    """Prepare the final schedule from the perspective of the brief's delivery date."""
    target_date = planning_input.target_date.isoformat()
    return (
        MORNING_BRIEF_INSTRUCTIONS,
        {
            "target_date": target_date,
            "narration_reference_date": target_date,
            "timezone": planning_input.timezone,
            "final_events": final_events,
        },
    )


def good_night_summary(summary_input: GoodNightSummaryInput) -> tuple[str, dict[str, object]]:
    """Prepare actual event outcomes as seen from the evening of the summary date."""
    return GOOD_NIGHT_SUMMARY_INSTRUCTIONS, summary_input.model_dump(mode="json")
