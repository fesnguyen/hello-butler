"""Exercise the provider-independent representation of a dated preference exception."""

from datetime import date, datetime
from uuid import uuid4
from zoneinfo import ZoneInfo

from app.context_builder import ButlerContext, InteractionInput, build_interaction_context
from app.personal_context import ContextRecord, ContextValue, resolve_applicable_context


def test_context_preserves_baseline_and_distinguishes_future_exception():
    """Give the model the baseline and the future record without conflating applicability."""
    current = datetime(2026, 12, 1, 22, tzinfo=ZoneInfo("Asia/Bangkok"))
    tomorrow = date(2026, 12, 2)
    baseline = ContextRecord(
        id=uuid4(),
        revision=3,
        deleted=False,
        value=ContextValue(category="preference", content="I usually wake up at 06:00."),
    )
    exception = ContextRecord(
        id=uuid4(),
        revision=1,
        deleted=False,
        value=ContextValue(
            category="temporary",
            content="I want to wake up at 07:00.",
            start_date=tomorrow,
            end_date=tomorrow,
            exception_to=baseline.id,
        ),
    )
    records = [baseline, exception]
    prepared = build_interaction_context(
        ButlerContext(current, "Asia/Bangkok", "Ex", (baseline,), (exception,), ()),
        InteractionInput("text", "Tomorrow I want to wake up at seven.", current),
    )
    assert prepared.instructions.index("Butler") < prepared.instructions.index(
        "Resolve relative dates"
    )
    assert prepared.payload["current_circumstances"] == {
        "local_date": "2026-12-01",
        "local_time": "22:00:00",
        "timezone": "Asia/Bangkok",
    }
    assert prepared.payload["applicable_context"] == [baseline.model_dump(mode="json")]
    assert prepared.payload["additional_context"] == [exception.model_dump(mode="json")]
    assert "schema" not in prepared.payload
    assert resolve_applicable_context(records, current.date()) == [baseline]
    assert resolve_applicable_context(records, tomorrow) == [exception]
    assert resolve_applicable_context(records, date(2026, 12, 3)) == [baseline]
