"""Verify the output contract and deterministic replies without a live model."""

from uuid import uuid4

from app.butler_processing import interaction_reply
from app.openai_provider import ButlerDecision
from app.personal_context import ContextMutationResult, ContextRecord, ContextValue


def test_all_accepted_changes_keep_the_natural_acknowledgment_and_clarification():
    """Show the model acknowledgment once the corresponding change is confirmed."""
    value = ContextValue(category="preference", content="I prefer tea.")
    result = ContextMutationResult(
        outcome="accepted",
        record=ContextRecord(id=uuid4(), revision=1, deleted=False, value=value),
    )
    decision = ButlerDecision.model_validate(
        {
            "proposals": [{"change": {"action": "add", "value": value.model_dump()}}],
            "response": "I saved your tea preference.",
            "clarification": "Which coffee did you mean?",
        }
    )
    assert interaction_reply(decision, [result], {}) == (
        "I saved your tea preference. Which coffee did you mean?"
    )


def test_all_rejected_changes_preserve_answers_unrelated_to_the_outcomes():
    """Drop unconfirmed claims and report the saved record's specific conflict."""
    record_id = uuid4()
    value = ContextValue(category="preference", content="I prefer tea.")
    observed = ContextRecord(id=record_id, revision=1, deleted=False, value=value)
    decision = ButlerDecision.model_validate(
        {
            "proposals": [
                {"change": {"action": "remove", "record_id": record_id, "expected_revision": 1}}
            ],
            "independent_response": "Yes, the meeting is Monday.",
            "response": "I removed the preference.",
        }
    )
    results = [ContextMutationResult(outcome="conflict", reason="The record changed")]
    assert interaction_reply(decision, results, {record_id: observed}) == (
        "Yes, the meeting is Monday. I couldn't remove “I prefer tea.” because "
        "the saved information changed while I was working."
    )
