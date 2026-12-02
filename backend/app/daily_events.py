"""Validate and apply Daily Event operations shared by direct edits and Butler proposals.

Owns the event operation contracts, timing and reminder rules, revision and lifecycle checks,
fixed-commitment conflicts, tombstones and event projections. Callers own transactions and
ordering; this module never invokes AI or decides what the user intended.
"""

import hashlib
import logging
import time
from datetime import UTC, date, datetime
from datetime import time as clock
from typing import Annotated, Literal
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, ConfigDict, Field, StringConstraints
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import AuthSession, resolve_bearer_account
from app.logging_config import diagnostic_fields
from app.models import Account, ContextMutationReceipt, DailyEvent, PersonalContext
from app.personal_context import ContextValue, lock_account

logger = logging.getLogger(__name__)

Precision = Literal["exact", "approximate", "unspecified"]
Flexibility = Literal["fixed", "flexible"]
Classification = Literal["achievable", "assistance"]
Achievement = Literal["unknown", "completed", "not_completed"]
Title = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=120)]
Description = Annotated[str, StringConstraints(strip_whitespace=True, max_length=2000)]
MIN_REMINDER_LEAD = 5
DEFAULT_REMINDER_LEAD = 5
DAY_MINUTES = 24 * 60


class _Dependencies(BaseModel):
    """Name earlier operations that must be accepted before this one may apply."""

    model_config = ConfigDict(extra="forbid")
    depends_on: list[int] = Field(default_factory=list)
    depends_on_context: list[int] = Field(default_factory=list)
    coordination_group: Annotated[str, StringConstraints(min_length=1, max_length=64)] | None = None


class EventFields(BaseModel):
    """Describe a new Daily Event; the backend assigns its identity and revision."""

    model_config = ConfigDict(extra="forbid")
    title: Title
    description: Description | None = None
    local_date: date
    start_time: clock | None = None
    end_time: clock | None = None
    duration_minutes: int | None = Field(default=None, ge=1, le=DAY_MINUTES)
    precision: Precision | None = None
    flexibility: Flexibility = "flexible"
    classification: Classification = "achievable"
    reminder_enabled: bool = False
    reminder_lead_minutes: int | None = Field(default=None, ge=0)
    source_context_id: UUID | None = None
    source_occurrence_key: (
        Annotated[str, StringConstraints(min_length=1, max_length=160)] | None
    ) = None
    allow_overlap: bool = False


class CreateEvent(_Dependencies, EventFields):
    """Create one occurrence on a local date."""

    operation: Literal["create"]


class EventChanges(BaseModel):
    """Carry only the fields the user or Butler intends to change; omitted means unchanged."""

    model_config = ConfigDict(extra="forbid")
    title: Title | None = None
    description: Description | None = None
    local_date: date | None = None
    start_time: clock | None = None
    end_time: clock | None = None
    duration_minutes: int | None = Field(default=None, ge=1, le=DAY_MINUTES)
    precision: Precision | None = None
    flexibility: Flexibility | None = None
    reminder_enabled: bool | None = None
    reminder_lead_minutes: int | None = Field(default=None, ge=0)
    allow_overlap: bool | None = None


class UpdateEvent(_Dependencies):
    """Change allowed fields of one known occurrence at its observed revision."""

    operation: Literal["update"]
    event_id: UUID
    expected_revision: int = Field(ge=1)
    changes: EventChanges
    authorize_fixed_change: bool = False


class RemoveEvent(_Dependencies):
    """Cancel an occurrence while retaining its lifecycle, or delete it to a tombstone."""

    operation: Literal["cancel", "delete"]
    event_id: UUID
    expected_revision: int = Field(ge=1)


class CorrectAchievement(_Dependencies):
    """Record the user's achievement correction for an achievable occurrence."""

    operation: Literal["correct_achievement"]
    event_id: UUID
    expected_revision: int = Field(ge=1)
    achievement: Achievement


EventOperation = Annotated[
    CreateEvent | UpdateEvent | RemoveEvent | CorrectAchievement,
    Field(discriminator="operation"),
]


class EventRecord(BaseModel):
    """Project an accepted event for devices, timelines and Butler context."""

    id: UUID
    revision: int
    lifecycle: Literal["active", "cancelled", "deleted"]
    title: str | None
    description: str | None
    local_date: date
    start_time: clock | None
    end_time: clock | None
    precision: Precision | None
    flexibility: Flexibility | None
    classification: Classification | None
    achievement: Achievement | None
    reminder_lead_minutes: int | None
    source_context_id: UUID | None
    source_occurrence_key: str | None = None
    overlap_authorized: bool = False
    updated_at: datetime


class EventResult(BaseModel):
    """Report what one event operation achieved, with the current record when known."""

    outcome: Literal["accepted", "conflict", "invalid"]
    operation_id: UUID | None = None
    event: EventRecord | None = None
    reason: str | None = None


class EventRejected(Exception):
    """Stop one operation with a stable reason code without changing any record."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


def event_record(row: DailyEvent) -> EventRecord:
    """Project a stored row; deleted rows expose identity and revision but no content."""
    return EventRecord(
        id=row.id,
        revision=row.revision,
        lifecycle=row.lifecycle,  # pyright: ignore[reportArgumentType]
        title=row.title,
        description=row.description,
        local_date=row.local_date,
        start_time=row.start_time,
        end_time=row.end_time,
        precision=row.precision,  # pyright: ignore[reportArgumentType]
        flexibility=row.flexibility,  # pyright: ignore[reportArgumentType]
        classification=row.classification,  # pyright: ignore[reportArgumentType]
        achievement=row.achievement,  # pyright: ignore[reportArgumentType]
        reminder_lead_minutes=row.reminder_lead_minutes,
        source_context_id=row.source_context_id,
        source_occurrence_key=row.source_occurrence_key,
        overlap_authorized=row.overlap_authorized,
        updated_at=row.updated_at,
    )


def _minutes(value: clock) -> int:
    """Convert a local time of day to minutes for interval arithmetic."""
    return value.hour * 60 + value.minute


def _overlaps(
    first_start: clock,
    first_end: clock | None,
    second_start: clock,
    second_end: clock | None,
) -> bool:
    """Treat an unknown-duration activity as a known start point, not an invented interval."""
    if first_end is None:
        if second_end is None:
            return first_start == second_start
        return second_start <= first_start < second_end
    if second_end is None:
        return first_start <= second_start < first_end
    return first_start < second_end and second_start < first_end


def resolve_end(start: clock | None, end: clock | None, duration: int | None) -> clock | None:
    """Derive an end from a duration without inventing one; reject ambiguous or overnight input."""
    if end is not None and duration is not None:
        raise EventRejected("end_and_duration_conflict")
    if start is None:
        if end is not None or duration is not None:
            raise EventRejected("start_required")
        return None
    if duration is not None:
        total = _minutes(start) + duration
        if total >= DAY_MINUTES:
            raise EventRejected("cross_midnight_not_supported")
        return clock(total // 60, total % 60)
    if end is not None and _minutes(end) <= _minutes(start):
        raise EventRejected("end_not_after_start")
    return end


def normalize_timing(
    start: clock | None,
    end: clock | None,
    precision: Precision | None,
    explicit_precision: bool,
    reminder: int | None,
) -> Precision | None:
    """Check precision, reminder and timing consistency; return the precision to persist."""
    if start is None:
        if explicit_precision and precision in ("exact", "approximate"):
            raise EventRejected("start_required")
        if reminder is not None:
            raise EventRejected("reminder_requires_start")
        return precision if explicit_precision else "unspecified"
    if reminder is not None and reminder < MIN_REMINDER_LEAD:
        raise EventRejected("reminder_lead_out_of_range")
    if precision in ("exact", "approximate", "unspecified"):
        resolved_precision = precision
    elif explicit_precision:
        resolved_precision = None
    else:
        resolved_precision = "exact"
    if reminder is not None and resolved_precision != "exact":
        raise EventRejected("reminder_requires_exact_start")
    return resolved_precision


async def _overlapping_timed_event(
    session: AsyncSession,
    account_id: UUID,
    event_id: UUID | None,
    local_date: date,
    start: clock,
    end: clock | None,
    overlap_authorized: bool,
) -> bool:
    """Reject provable schedule conflicts without guessing an unknown activity's end."""
    rows = await session.scalars(
        select(DailyEvent).where(
            DailyEvent.account_id == account_id,
            DailyEvent.local_date == local_date,
            DailyEvent.lifecycle == "active",
            DailyEvent.start_time.is_not(None),
        )
    )
    for other in rows:
        if other.id == event_id or other.start_time is None:
            continue
        overlaps = _overlaps(start, end, other.start_time, other.end_time)
        if not overlaps:
            continue
        if not (overlap_authorized or other.overlap_authorized):
            return True
    return False


async def _validate_source_occurrence(
    session: AsyncSession, account_id: UUID, op: CreateEvent
) -> str | None:
    """Verify an event's optional source and stable per-date occurrence identity."""
    if op.source_context_id is None:
        if op.source_occurrence_key is not None:
            raise EventRejected("source_context_required")
        return None
    context = await session.get(PersonalContext, (account_id, op.source_context_id))
    if context is None or context.deleted:
        raise EventRejected("source_context_not_found")
    value = context.value
    if value.get("category") not in {"routine", "commitment", "temporary"}:
        raise EventRejected("source_context_not_activity")
    if not ContextValue.model_validate(value).applies_on(op.local_date):
        raise EventRejected("source_context_not_applicable")
    key = op.source_occurrence_key or op.local_date.isoformat()
    existing = await session.scalar(
        select(DailyEvent.id).where(
            DailyEvent.account_id == account_id,
            DailyEvent.source_context_id == op.source_context_id,
            DailyEvent.source_occurrence_key == key,
        )
    )
    if existing is not None:
        raise EventRejected("source_occurrence_exists")
    return key


async def _owned_row(session: AsyncSession, account_id: UUID, event_id: UUID) -> DailyEvent | None:
    """Load one event within the account that owns it; other accounts see absence."""
    return await session.get(DailyEvent, (account_id, event_id))


async def _create(
    session: AsyncSession,
    account_id: UUID,
    op: CreateEvent,
    *,
    check_conflicts: bool = True,
) -> EventResult:
    """Validate and insert a new occurrence with a server-assigned identity."""
    end = resolve_end(op.start_time, op.end_time, op.duration_minutes)
    if "reminder_enabled" in op.model_fields_set and not op.reminder_enabled:
        if op.reminder_lead_minutes is not None:
            raise EventRejected("reminder_disabled_has_lead")
        lead = None
    else:
        enabled = op.reminder_enabled or op.reminder_lead_minutes is not None
        lead = (
            op.reminder_lead_minutes
            if op.reminder_lead_minutes is not None
            else (DEFAULT_REMINDER_LEAD if enabled else None)
        )
    source_key = await _validate_source_occurrence(session, account_id, op)
    precision = normalize_timing(
        op.start_time,
        end,
        op.precision,
        "precision" in op.model_fields_set,
        lead,
    )
    if (
        check_conflicts
        and op.start_time is not None
        and await _overlapping_timed_event(
            session, account_id, None, op.local_date, op.start_time, end, op.allow_overlap
        )
    ):
        raise EventRejected("schedule_conflict")
    row = DailyEvent(
        account_id=account_id,
        id=uuid4(),
        revision=1,
        lifecycle="active",
        title=op.title,
        description=op.description,
        local_date=op.local_date,
        start_time=op.start_time,
        end_time=end,
        precision=precision,
        flexibility=op.flexibility,
        classification=op.classification,
        achievement="unknown" if op.classification == "achievable" else None,
        reminder_lead_minutes=lead,
        source_context_id=op.source_context_id,
        source_occurrence_key=source_key,
        overlap_authorized=op.allow_overlap,
        updated_at=datetime.now(UTC),
    )
    session.add(row)
    await session.flush()
    return EventResult(outcome="accepted", event=event_record(row))


def _merged_end(row: DailyEvent, changes: EventChanges, start: clock | None) -> clock | None:
    """Keep duration on reschedule, honor explicit end or duration, and never invent one."""
    fields = changes.model_fields_set
    if "end_time" in fields:
        if "duration_minutes" in fields:
            raise EventRejected("end_and_duration_conflict")
        return resolve_end(start, changes.end_time, None)
    if "duration_minutes" in fields:
        return resolve_end(start, None, changes.duration_minutes)
    if "start_time" in fields and row.start_time is not None and row.end_time is not None:
        duration = _minutes(row.end_time) - _minutes(row.start_time)
        return resolve_end(start, None, duration) if start is not None else None
    if start is None:
        return None
    return row.end_time


async def _update(
    session: AsyncSession,
    row: DailyEvent,
    op: UpdateEvent,
    *,
    check_conflicts: bool = True,
) -> EventResult:
    """Apply a revision-checked change, preserving identity, achievement and unchanged fields."""
    changes = op.changes
    fields = changes.model_fields_set
    if "title" in fields and changes.title is None:
        raise EventRejected("title_required")
    if "local_date" in fields and changes.local_date is None:
        raise EventRejected("date_required")
    if "flexibility" in fields and changes.flexibility is None:
        raise EventRejected("flexibility_required")
    if "allow_overlap" in fields and changes.allow_overlap is None:
        raise EventRejected("invalid_allow_overlap")
    start = changes.start_time if "start_time" in fields else row.start_time
    end = _merged_end(row, changes, start)
    if "reminder_enabled" in fields and changes.reminder_enabled is None:
        raise EventRejected("invalid_reminder_enabled")
    if (
        "reminder_enabled" in fields
        and changes.reminder_enabled is False
        and "reminder_lead_minutes" in fields
        and changes.reminder_lead_minutes is not None
    ):
        raise EventRejected("reminder_disabled_has_lead")
    lead = row.reminder_lead_minutes
    if "reminder_enabled" in fields:
        if changes.reminder_enabled:
            lead = row.reminder_lead_minutes or DEFAULT_REMINDER_LEAD
        else:
            lead = None
    if "reminder_lead_minutes" in fields:
        lead = changes.reminder_lead_minutes
        if lead is None and "reminder_enabled" in fields and changes.reminder_enabled:
            lead = DEFAULT_REMINDER_LEAD
    explicit = "precision" in fields
    precision = normalize_timing(
        start,
        end,
        changes.precision if explicit else row.precision,  # pyright: ignore[reportArgumentType]
        explicit,
        lead,
    )
    if lead is not None and lead < MIN_REMINDER_LEAD:
        raise EventRejected("reminder_lead_out_of_range")
    # Cleared required fields were rejected above, so a set value is never None here.
    local_date = changes.local_date if changes.local_date is not None else row.local_date
    flexibility = changes.flexibility or row.flexibility
    overlap_authorized = (
        changes.allow_overlap
        if "allow_overlap" in fields and changes.allow_overlap is not None
        else row.overlap_authorized
    )
    timing_changed = any(
        name in fields
        for name in ("start_time", "end_time", "duration_minutes", "local_date", "flexibility")
    )
    if timing_changed and row.flexibility == "fixed" and not op.authorize_fixed_change:
        raise EventRejected("fixed_commitment_protected")
    if (
        check_conflicts
        and timing_changed
        and start is not None
        and await _overlapping_timed_event(
            session,
            row.account_id,
            row.id,
            local_date,
            start,
            end,
            overlap_authorized,
        )
    ):
        raise EventRejected("schedule_conflict")
    if "title" in fields:
        row.title = changes.title
    if "description" in fields:
        row.description = changes.description
    row.local_date = local_date
    row.start_time = start
    row.end_time = end
    row.precision = precision
    row.flexibility = flexibility
    row.reminder_lead_minutes = lead
    row.overlap_authorized = overlap_authorized
    return EventResult(outcome="accepted", event=event_record(row))


async def _apply_existing(
    session: AsyncSession,
    account_id: UUID,
    op: UpdateEvent | RemoveEvent | CorrectAchievement,
    *,
    check_conflicts: bool = True,
) -> EventResult:
    """Apply an operation to an existing occurrence after ownership and revision checks."""
    row = await _owned_row(session, account_id, op.event_id)
    if row is None or row.lifecycle == "deleted":
        return EventResult(outcome="invalid", reason="not_found")
    if row.revision != op.expected_revision:
        return EventResult(outcome="conflict", event=event_record(row), reason="revision_mismatch")
    if isinstance(op, RemoveEvent) and op.operation == "delete":
        row.lifecycle, row.title, row.description = "deleted", None, None
        row.start_time = row.end_time = row.precision = row.flexibility = None
        row.classification = row.achievement = row.reminder_lead_minutes = None
        row.revision += 1
        row.updated_at = datetime.now(UTC)
        return EventResult(outcome="accepted", event=event_record(row))
    if isinstance(op, CorrectAchievement):
        if row.classification != "achievable":
            return EventResult(outcome="invalid", event=event_record(row), reason="not_achievable")
        row.achievement = op.achievement
    elif row.lifecycle != "active":
        return EventResult(outcome="invalid", event=event_record(row), reason="event_not_active")
    elif isinstance(op, RemoveEvent):
        row.lifecycle = "cancelled"
    else:
        result = await _update(session, row, op, check_conflicts=check_conflicts)
        if result.outcome != "accepted":
            return result
    row.revision += 1
    row.updated_at = datetime.now(UTC)
    return EventResult(outcome="accepted", event=event_record(row))


async def apply_event_operation(
    session: AsyncSession,
    account_id: UUID,
    op: EventOperation,
    *,
    source: Literal["direct", "butler"],
    defer_conflicts: bool = False,
    observed_event_revisions: dict[UUID, int] | None = None,
    observed_context_revisions: dict[UUID, int] | None = None,
) -> EventResult:
    """Apply one operation within the caller's transaction and report its actual outcome."""
    # 1. Dispatch to the shared rules; rejected input leaves every record unchanged.
    started = time.perf_counter()
    try:
        if isinstance(op, UpdateEvent | RemoveEvent | CorrectAchievement):
            observed_revision = (
                observed_event_revisions.get(op.event_id)
                if observed_event_revisions is not None
                else op.expected_revision
            )
            if observed_revision is None:
                result = EventResult(outcome="invalid", reason="unobserved_target")
            elif observed_revision != op.expected_revision:
                row = await _owned_row(session, account_id, op.event_id)
                result = EventResult(
                    outcome="conflict",
                    event=event_record(row) if row else None,
                    reason="revision_mismatch",
                )
            else:
                result = await _apply_existing(
                    session, account_id, op, check_conflicts=not defer_conflicts
                )
        elif (
            op.source_context_id is not None
            and observed_context_revisions is not None
            and (op.source_context_id not in observed_context_revisions)
        ):
            result = EventResult(outcome="invalid", reason="unobserved_source_context")
        else:
            result = await _create(session, account_id, op, check_conflicts=not defer_conflicts)
    except EventRejected as rejection:
        result = EventResult(outcome="invalid", reason=rejection.reason)
    # 2. Record the outcome by stable codes only; titles and descriptions are never logged.
    event_id = getattr(op, "event_id", None) or (result.event.id if result.event else None)
    if not defer_conflicts:
        logger.info(
            "%s",
            diagnostic_fields(
                component="daily_events",
                phase="mutation",
                operation=op.operation,
                source=source,
                event_id=event_id,
                expected_revision=getattr(op, "expected_revision", None),
                revision=result.event.revision if result.event else None,
                outcome=result.outcome,
                reason=result.reason,
                duration_ms=round((time.perf_counter() - started) * 1000, 1),
            ),
        )
    return result


async def schedule_is_valid(session: AsyncSession, account_id: UUID, dates: set[date]) -> bool:
    """Validate all known intervals on affected dates against the proposed final schedule."""
    for day in dates:
        rows = list(
            await session.scalars(
                select(DailyEvent).where(
                    DailyEvent.account_id == account_id,
                    DailyEvent.local_date == day,
                    DailyEvent.lifecycle == "active",
                    DailyEvent.start_time.is_not(None),
                )
            )
        )
        for index, first in enumerate(rows):
            if first.start_time is None:
                continue
            for second in rows[index + 1 :]:
                if second.start_time is None:
                    continue
                overlaps = _overlaps(
                    first.start_time,
                    first.end_time,
                    second.start_time,
                    second.end_time,
                )
                if overlaps and not (first.overlap_authorized or second.overlap_authorized):
                    return False
    return True


async def events_on(session: AsyncSession, account_id: UUID, day: date) -> list[EventRecord]:
    """Return one local day's visible events: timed by start, then Anytime by title and ID."""
    rows = list(
        await session.scalars(
            select(DailyEvent).where(
                DailyEvent.account_id == account_id,
                DailyEvent.local_date == day,
                DailyEvent.lifecycle != "deleted",
            )
        )
    )
    timed = sorted(
        (r for r in rows if r.start_time is not None), key=lambda r: (r.start_time, str(r.id))
    )
    anytime = sorted(
        (r for r in rows if r.start_time is None), key=lambda r: (r.title or "", str(r.id))
    )
    return [event_record(row) for row in (*timed, *anytime)]


async def events_window(
    session: AsyncSession, account_id: UUID, first: date, last: date
) -> list[EventRecord]:
    """Return visible and cancelled events in a bounded date window for Butler context."""
    rows = await session.scalars(
        select(DailyEvent)
        .where(
            DailyEvent.account_id == account_id,
            DailyEvent.local_date >= first,
            DailyEvent.local_date <= last,
            DailyEvent.lifecycle != "deleted",
        )
        .order_by(DailyEvent.local_date, DailyEvent.start_time, DailyEvent.id)
    )
    return [event_record(row) for row in rows]


async def events_snapshot(session: AsyncSession, account_id: UUID) -> list[EventRecord]:
    """Return all accepted rows, including tombstones, for current-scale device reconciliation."""
    rows = await session.scalars(
        select(DailyEvent)
        .where(DailyEvent.account_id == account_id)
        .order_by(DailyEvent.local_date, DailyEvent.start_time, DailyEvent.id)
    )
    return [event_record(row) for row in rows]


router = APIRouter(prefix="/account/events", tags=["daily-events"])
CurrentAccount = Annotated[Account, Depends(resolve_bearer_account)]


@router.put("/mutations/{operation_id}")
async def mutate_event(
    operation_id: UUID,
    operation: EventOperation,
    account: CurrentAccount,
    session: AuthSession,
) -> EventResult:
    """Apply one direct event operation once, replaying its stored outcome on retry."""
    # 1. Direct edits have no Butler prerequisites; reject them rather than ignore them.
    if operation.depends_on or operation.depends_on_context or operation.coordination_group:
        raise HTTPException(422, "Direct event edits do not take prerequisites")
    # 2. Replay an identical operation with its original outcome; reject a reused ID.
    await lock_account(session, account.id)
    digest = hashlib.sha256(
        b"event:" + operation.model_dump_json(exclude_unset=True).encode()
    ).hexdigest()
    receipt = await session.get(ContextMutationReceipt, (account.id, operation_id))
    if receipt:
        if receipt.digest != digest:
            raise HTTPException(409, "Operation ID already used for different input")
        return EventResult.model_validate(receipt.result)
    # 3. Apply once and store the actual outcome in the same transaction as the record change.
    result = await apply_event_operation(session, account.id, operation, source="direct")
    result.operation_id = operation_id
    session.add(
        ContextMutationReceipt(
            account_id=account.id,
            id=operation_id,
            digest=digest,
            result=result.model_dump(mode="json"),
        )
    )
    await session.commit()
    return result


@router.get("")
async def list_events(
    day: date, account: CurrentAccount, session: AuthSession
) -> list[EventRecord]:
    """Return one local day's visible events in timeline order."""
    return await events_on(session, account.id, day)


@router.get("/snapshot")
async def list_event_snapshot(account: CurrentAccount, session: AuthSession) -> list[EventRecord]:
    """Return accepted records and deletion markers for durable client reconciliation."""
    return await events_snapshot(session, account.id)
