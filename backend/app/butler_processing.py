"""Orchestrate Natural Interaction from durable acceptance through a truthful reply."""

import asyncio
import logging
import time
from collections.abc import Awaitable, Sequence
from datetime import date, datetime, timedelta
from typing import Literal, NotRequired, TypedDict, cast
from uuid import UUID, uuid5
from zoneinfo import ZoneInfo

from langgraph.graph import END, START, StateGraph  # pyright: ignore[reportMissingTypeStubs]
from sqlalchemy import select, tuple_, update
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import load_only

from app.auth import now
from app.config import Settings
from app.context_builder import (
    ButlerContext,
    HistoryMessage,
    InteractionInput,
    PreparedAIContext,
    build_interaction_context,
)
from app.daily_events import (
    CreateEvent,
    EventOperation,
    EventResult,
    UpdateEvent,
    apply_event_operation,
    events_snapshot,
    schedule_is_valid,
)
from app.database import Database
from app.interactions import append_message, message_from
from app.logging_config import (
    bind_correlation,
    diagnostic_fields,
    exception_location,
    reset_correlation,
)
from app.models import Account, ConversationEntry, DailyEvent, InteractionRequest, RefreshSession
from app.openai_provider import (
    ButlerDecision,
    DecideInteraction,
    InteractionCapacityError,
    InvalidProviderOutput,
    ProviderFailure,
)
from app.personal_context import (
    ContextMutationResult,
    ContextRecord,
    apply_context_mutation,
    load_context,
    lock_account,
    resolve_applicable_context,
)

logger = logging.getLogger(__name__)


class PhaseFailure(Exception):
    """Mark the workflow phase that raised so the worker can report it with its original cause."""

    def __init__(self, phase: str) -> None:
        super().__init__(phase)
        self.phase = phase


async def in_phase[T](phase: str, work: Awaitable[T]) -> T:
    """Run one workflow phase and attach its name to any unexpected failure."""
    try:
        return await work
    except Exception as exc:
        raise PhaseFailure(phase) from exc


class ButlerProcessingState(TypedDict):
    """Carry one leased attempt through context preparation, decision and commit."""

    account_id: UUID
    request_id: UUID
    attempt: int
    prepared: NotRequired[PreparedAIContext]
    audio: NotRequired[bytes | None]
    observed_context: NotRequired[dict[UUID, ContextRecord]]
    observed_events: NotRequired[dict[UUID, int]]
    decision: NotRequired[ButlerDecision]
    outcome: NotRequired[str]


async def next_attempt(database: Database) -> ButlerProcessingState | None:
    """Claim an accepted request and make interrupted leases explicitly retryable."""
    recovered = 0
    async with database.sessions() as session:
        instant = now()
        recovered_result = await session.execute(
            update(InteractionRequest)
            .where(
                InteractionRequest.status == "processing",
                InteractionRequest.lease_until <= instant,
            )
            .values(
                status="failed",
                lease_until=None,
                audio=None,
                result={"error": "Processing was interrupted. Retry when ready."},
            )
        )
        recovered = recovered_result.rowcount or 0
        if recovered:
            logger.warning(
                "%s",
                diagnostic_fields(
                    component="worker",
                    phase="lease_recovery",
                    outcome="failed",
                    reason="lease_expired",
                    count=recovered,
                    recovery="user_retry",
                ),
            )
        row = await session.scalar(
            select(InteractionRequest)
            .where(
                InteractionRequest.status == "accepted",
            )
            .order_by(InteractionRequest.created_at, InteractionRequest.id)
            .with_for_update(skip_locked=True)
            .limit(1)
        )
        if row is None:
            await session.commit()
            return None
        queue_wait_ms = round((instant - row.created_at).total_seconds() * 1000, 1)
        row.status = "processing"
        row.attempt += 1
        row.lease_until = instant + timedelta(seconds=150)
        state: ButlerProcessingState = {
            "account_id": row.account_id,
            "request_id": row.id,
            "attempt": row.attempt,
        }
        await session.commit()
        logger.info(
            "%s",
            diagnostic_fields(
                component="worker",
                phase="queue_claim",
                interaction_id=row.id,
                attempt=row.attempt,
                previous_state="accepted",
                new_state="processing",
                reason="lease_claimed",
                queue_wait_ms=queue_wait_ms,
            ),
        )
        return state


async def current_attempt(database: Database, state: ButlerProcessingState) -> str:
    """Return "owned" while this attempt may write, otherwise the durable reason it may not."""
    async with database.sessions() as session:
        row = await session.get(
            InteractionRequest,
            (state["account_id"], state["request_id"]),
            options=(
                load_only(
                    InteractionRequest.status,
                    InteractionRequest.attempt,
                    InteractionRequest.session_family_id,
                ),
            ),
        )
        if row is None:
            return "missing"
        if row.status != "processing" or row.attempt != state["attempt"]:
            return row.status if row.status != "processing" else "obsolete_attempt"
        if await family_active(session, row):
            return "owned"
        revoked = await session.execute(
            update(InteractionRequest)
            .where(
                InteractionRequest.account_id == row.account_id,
                InteractionRequest.id == row.id,
                InteractionRequest.status == "processing",
                InteractionRequest.attempt == state["attempt"],
            )
            .values(status="cancelled", lease_until=None, audio=None)
        )
        await session.commit()
        if revoked.rowcount:
            logger.info(
                "%s",
                diagnostic_fields(
                    component="worker",
                    phase="ownership",
                    interaction_id=row.id,
                    attempt=state["attempt"],
                    previous_state="processing",
                    new_state="cancelled",
                    reason="session_revoked",
                ),
            )
        return "session_revoked"


async def family_active(
    session: AsyncSession, row: InteractionRequest, *, lock: bool = False
) -> bool:
    """Share the logout lock at commit and check whether this sign-in is still active."""
    if lock:
        await session.scalar(
            select(RefreshSession.id)
            .where(
                RefreshSession.id == row.session_family_id,
            )
            .with_for_update()
        )
    live = await session.scalar(
        select(RefreshSession.id)
        .where(
            RefreshSession.account_id == row.account_id,
            RefreshSession.family_id == row.session_family_id,
            RefreshSession.revoked_at.is_(None),
            RefreshSession.expires_at > now(),
        )
        .limit(1)
    )
    return live is not None


def select_context(
    records: list[ContextRecord], day: datetime
) -> tuple[list[ContextRecord], list[ContextRecord]]:
    """Provide a stable account snapshot, separating applicability from editability."""
    current = sorted((record for record in records if not record.deleted), key=lambda r: r.id)
    applicable = resolve_applicable_context(current, day.date())
    active_ids = {record.id for record in applicable}
    return applicable, [record for record in current if record.id not in active_ids]


async def prepare(
    database: Database, settings: Settings, state: ButlerProcessingState
) -> dict[str, object]:
    """Gather account data and have the builder format the current interaction."""
    ownership = await current_attempt(database, state)
    if ownership != "owned":
        return {"outcome": ownership}
    started = time.perf_counter()
    async with database.sessions() as session:
        row = await session.get(InteractionRequest, (state["account_id"], state["request_id"]))
        account = await session.get(Account, state["account_id"])
        if row is None or account is None:
            return {"outcome": "missing"}
        instant = now()
        cutoff = instant - timedelta(minutes=settings.butler_history_window_minutes)
        rows = await session.scalars(
            select(ConversationEntry)
            .where(
                ConversationEntry.account_id == account.id,
                ConversationEntry.request_id != row.id,
                ConversationEntry.created_at >= cutoff,
                ConversationEntry.created_at <= instant,
            )
            .order_by(ConversationEntry.created_at.desc(), ConversationEntry.id.desc())
            .limit(settings.butler_history_limit)
        )
        history: tuple[HistoryMessage, ...] = tuple(
            {
                "author": message_from(entry).author,
                "text": entry.text,
                "timestamp": entry.created_at.isoformat(),
            }
            for entry in reversed(rows.all())
        )
        timezone = ZoneInfo(row.timezone)
        local_now = instant.astimezone(timezone)
        records = await load_context(session, account.id)
        applicable, additional = select_context(records, local_now)
        clarification = await latest_clarification(session, row, cutoff)
        events = await events_snapshot(session, account.id)
        context = ButlerContext(
            local_now,
            row.timezone,
            account.display_name,
            tuple(applicable),
            tuple(additional),
            history,
            clarification,
            events=tuple(events),
            about_me=account.about_me,
        )
        prepared = build_interaction_context(
            context,
            InteractionInput(
                cast(Literal["text", "audio"], row.medium),
                row.input_text,
                row.input_at.astimezone(timezone),
            ),
        )
        logger.info(
            "%s",
            diagnostic_fields(
                component="context_builder",
                phase="context_preparation",
                outcome="succeeded",
                duration_ms=round((time.perf_counter() - started) * 1000, 1),
                applicable_context_count=len(applicable),
                additional_context_count=len(additional),
                history_count=len(history),
                payload_chars=len(str(prepared.payload)),
                clarification_present=clarification is not None,
            ),
        )
        return {
            "prepared": prepared,
            "audio": row.audio,
            "observed_context": {record.id: record for record in (*applicable, *additional)},
            "observed_events": {event.id: event.revision for event in events},
        }


async def latest_clarification(
    session: AsyncSession, row: InteractionRequest, cutoff: datetime
) -> str | None:
    """Carry forward an immediately preceding question within the same sign-in and time window."""
    previous = await session.scalar(
        select(InteractionRequest)
        .where(
            InteractionRequest.account_id == row.account_id,
            InteractionRequest.session_family_id == row.session_family_id,
            InteractionRequest.fingerprint != "",
            InteractionRequest.created_at >= cutoff,
            tuple_(InteractionRequest.created_at, InteractionRequest.id) < (row.created_at, row.id),
        )
        .order_by(InteractionRequest.created_at.desc(), InteractionRequest.id.desc())
        .limit(1)
    )
    if not previous or (previous.result or {}).get("awaiting_clarification") is not True:
        return None
    return await session.scalar(
        select(ConversationEntry.text).where(
            ConversationEntry.account_id == row.account_id,
            ConversationEntry.request_id == previous.id,
            ConversationEntry.author == "butler",
        )
    )


async def apply_event_operations(
    session: AsyncSession,
    account_id: UUID,
    operations: Sequence[EventOperation | None],
    context_results: Sequence[ContextMutationResult],
    observed_event_revisions: dict[UUID, int],
    observed_context_revisions: dict[UUID, int],
) -> list[EventResult]:
    """Apply independent operations individually and coordinated groups atomically."""
    results: list[EventResult | None] = [None] * len(operations)
    groups: dict[str, list[int]] = {}
    for index, operation in enumerate(operations):
        if operation is not None and operation.coordination_group is not None:
            groups.setdefault(operation.coordination_group, []).append(index)
    handled_groups: set[str] = set()

    def prerequisites(index: int, operation: EventOperation) -> bool:
        def event_accepted(dependency: int) -> bool:
            if dependency < 0 or dependency >= index:
                return False
            result = results[dependency]
            return result is not None and result.outcome == "accepted"

        return not any(
            not event_accepted(dependency) for dependency in operation.depends_on
        ) and not any(
            dependency < 0
            or dependency >= len(context_results)
            or context_results[dependency].outcome != "accepted"
            for dependency in operation.depends_on_context
        )

    for index, operation in enumerate(operations):
        if operation is None:
            results[index] = EventResult(outcome="invalid", reason="invalid_operation")
            continue
        group = operation.coordination_group
        if group is not None:
            if group in handled_groups:
                continue
            handled_groups.add(group)
            indexes = groups[group]
            if indexes != list(range(indexes[0], indexes[-1] + 1)):
                for member in indexes:
                    results[member] = EventResult(
                        outcome="invalid", reason="coordination_group_not_contiguous"
                    )
                continue

            savepoint = await session.begin_nested()
            failed_index: int | None = None
            failed_result: EventResult | None = None
            for member in indexes:
                member_operation = operations[member]
                if member_operation is None or not prerequisites(member, member_operation):
                    failed_index = member
                    failed_result = EventResult(
                        outcome="invalid", reason="prerequisite_not_accepted"
                    )
                    break
                member_result = await apply_event_operation(
                    session,
                    account_id,
                    member_operation,
                    source="butler",
                    defer_conflicts=True,
                    observed_event_revisions=observed_event_revisions,
                    observed_context_revisions=observed_context_revisions,
                )
                results[member] = member_result
                if member_result.outcome != "accepted":
                    failed_index, failed_result = member, member_result
                    break

            affected_dates: set[date] = set()
            if failed_index is None:
                await session.flush()
                for member in indexes:
                    member_operation = operations[member]
                    if isinstance(member_operation, CreateEvent):
                        affected_dates.add(member_operation.local_date)
                    elif member_operation is not None and hasattr(member_operation, "event_id"):
                        row = await session.get(DailyEvent, (account_id, member_operation.event_id))
                        if row is not None:
                            affected_dates.add(row.local_date)
                        if isinstance(member_operation, UpdateEvent):
                            if member_operation.changes.local_date is not None:
                                affected_dates.add(member_operation.changes.local_date)
                if not await schedule_is_valid(session, account_id, affected_dates):
                    failed_index = indexes[0]
                    failed_result = EventResult(outcome="invalid", reason="schedule_conflict")

            if failed_index is not None:
                await savepoint.rollback()
                for member in indexes:
                    results[member] = (
                        failed_result
                        if member == failed_index and failed_result is not None
                        else EventResult(outcome="conflict", reason="coordinated_group_rejected")
                    )
            else:
                await savepoint.commit()
            logger.info(
                "%s",
                diagnostic_fields(
                    component="daily_events",
                    phase="coordinated_mutation",
                    coordination_group=group,
                    operation_count=len(indexes),
                    outcome="accepted" if failed_index is None else "rejected",
                    reason=failed_result.reason if failed_result else None,
                ),
            )
            continue

        if not prerequisites(index, operation):
            results[index] = EventResult(outcome="invalid", reason="prerequisite_not_accepted")
            continue
        results[index] = await apply_event_operation(
            session,
            account_id,
            operation,
            source="butler",
            observed_event_revisions=observed_event_revisions,
            observed_context_revisions=observed_context_revisions,
        )
    return [
        result or EventResult(outcome="invalid", reason="invalid_operation") for result in results
    ]


async def apply_outcomes(
    database: Database, state: ButlerProcessingState, decision: ButlerDecision
) -> str:
    """Commit changes and canonical messages only while this attempt can still write."""
    # 1. Recheck ownership in the transaction that can change the account.
    async with database.sessions() as session:
        account = state["account_id"]
        await lock_account(session, account)
        row = await session.get(
            InteractionRequest, (account, state["request_id"]), with_for_update=True
        )
        if row is None or row.status != "processing" or row.attempt != state["attempt"]:
            return "obsolete_attempt" if row is None else row.status
        if not await family_active(session, row, lock=True):
            row.status, row.audio, row.lease_until = "cancelled", None, None
            await session.commit()
            logger.info(
                "%s",
                diagnostic_fields(
                    component="worker",
                    phase="result_persistence",
                    previous_state="processing",
                    new_state="cancelled",
                    reason="session_revoked",
                ),
            )
            return "session_revoked"
        if row.medium == "audio" and not decision.transcript:
            raise InvalidProviderOutput("missing_transcript")

        # 2. Apply independent proposals and keep rejected changes out of the accepted state.
        mutation_started = time.perf_counter()
        observed = state.get("observed_context", {})
        revisions = {key: record.revision for key, record in observed.items()}
        results: list[ContextMutationResult] = []
        for index, proposal in enumerate(decision.proposals):
            if proposal is None:
                result = ContextMutationResult(outcome="invalid", reason="Invalid proposal")
            elif any(
                dep < 0 or dep >= index or results[dep].outcome != "accepted"
                for dep in proposal.depends_on
            ):
                result = ContextMutationResult(
                    outcome="invalid", reason="Prerequisite was not accepted"
                )
            else:
                result = await apply_context_mutation(
                    session, account, proposal.change, observed_revisions=revisions
                )
            results.append(result)
        logger.info(
            "%s",
            diagnostic_fields(
                component="mutation",
                phase="application",
                interaction_id=state["request_id"],
                attempt=state["attempt"],
                outcome="succeeded",
                proposal_count=len(results),
                accepted_count=sum(result.outcome == "accepted" for result in results),
                rejected_count=sum(result.outcome != "accepted" for result in results),
                duration_ms=round((time.perf_counter() - mutation_started) * 1000, 1),
            ),
        )

        # 3. Apply Daily Event operations, honoring cross-type prerequisites and independence.
        event_results = await apply_event_operations(
            session,
            account,
            decision.event_operations,
            results,
            state.get("observed_events", {}),
            revisions,
        )
        for kind, mutations in (("context", results), ("event", event_results)):
            for index, result in enumerate(mutations):
                result.operation_id = uuid5(
                    state["request_id"],
                    f"attempt:{state['attempt']}:{kind}:{index}",
                )

        # 4. Report actual outcomes and remove raw voice bytes from the completed request.
        persistence_started = time.perf_counter()
        response = interaction_reply(decision, results, observed, event_results)
        if row.medium == "audio" and decision.transcript is not None:
            await append_message(session, row, "user", decision.transcript, row.input_at)
        await append_message(session, row, "butler", response, now())
        row.status, row.audio, row.lease_until = "resolved", None, None
        row.result = {
            "outcomes": [
                {"kind": "context", "operation_index": index, **result.model_dump(mode="json")}
                for index, result in enumerate(results)
            ]
            + [
                {"kind": "event", "operation_index": index, **result.model_dump(mode="json")}
                for index, result in enumerate(event_results)
            ],
            "awaiting_clarification": decision.clarification is not None,
        }
        await session.commit()
        logger.info(
            "%s",
            diagnostic_fields(
                component="worker",
                phase="result_persistence",
                interaction_id=state["request_id"],
                attempt=state["attempt"],
                outcome="succeeded",
                previous_state="processing",
                new_state="resolved",
                duration_ms=round((time.perf_counter() - persistence_started) * 1000, 1),
            ),
        )
        return "resolved"


EVENT_VERBS = {
    "create": ("add", "added"),
    "update": ("update", "updated"),
    "cancel": ("cancel", "cancelled"),
    "delete": ("delete", "deleted"),
    "correct_achievement": ("update the achievement for", "updated the achievement for"),
}
EVENT_REASONS = {
    "revision_mismatch": "its details changed while I was working",
    "schedule_conflict": "it overlaps another timed activity",
    "fixed_commitment_protected": "it is a fixed commitment you did not authorize me to change",
    "not_found": "I couldn't find that event",
    "event_not_active": "it is no longer active",
    "not_achievable": "it does not track achievement",
    "start_required": "it needs a start time",
    "end_not_after_start": "its end must be after its start on the same day",
    "cross_midnight_not_supported": "events cannot extend past midnight",
    "end_and_duration_conflict": "it cannot have both an end and a duration",
    "reminder_requires_start": "reminders need a start time",
    "reminder_lead_out_of_range": "a reminder must be at least 5 minutes before its start",
    "reminder_disabled_has_lead": "a disabled reminder cannot have a lead time",
    "reminder_requires_exact_start": "reminders need an exact start time",
    "source_occurrence_exists": "that occurrence already exists",
    "source_context_not_found": "I couldn't find the originating commitment",
    "source_context_not_activity": "the originating information is not an activity",
    "source_context_not_applicable": "the originating commitment does not apply on that date",
    "unobserved_target": "I couldn't verify the event identity",
    "unobserved_source_context": "I couldn't verify the originating commitment",
    "coordinated_group_rejected": "another required schedule change could not be made",
    "prerequisite_not_accepted": "an earlier required change couldn't be made",
    "invalid_operation": "its details were unclear",
}


def event_reply_parts(
    operations: Sequence[EventOperation | None], results: Sequence[EventResult]
) -> list[str]:
    """Describe each event intention by its actual accepted or rejected outcome."""
    parts: list[str] = []
    for operation, result in zip(operations, results, strict=True):
        if operation is None:
            parts.append(
                "I couldn't apply one requested event change because its details were unclear."
            )
            continue
        title = result.event.title if result.event and result.event.title else None
        if title is None and isinstance(operation, CreateEvent):
            title = operation.title
        label = f"“{title}”" if title else "that event"
        active, past = EVENT_VERBS[operation.operation]
        if result.outcome == "accepted":
            parts.append(f"I {past} {label}.")
            continue
        reason = EVENT_REASONS.get(result.reason or "", "I couldn't verify the requested details")
        parts.append(f"I couldn't {active} {label} because {reason}.")
    return parts


def interaction_reply(
    decision: ButlerDecision,
    results: list[ContextMutationResult],
    observed: dict[UUID, ContextRecord],
    event_results: Sequence[EventResult] = (),
) -> str:
    """Compose a reply that keeps independent answers and describes any partial outcome."""
    parts = [decision.independent_response] if decision.independent_response else []
    if all(r.outcome == "accepted" for r in results) and all(
        r.outcome == "accepted" for r in event_results
    ):
        parts.append(decision.response)
    else:
        for proposal, result in zip(decision.proposals, results, strict=True):
            if proposal is None:
                parts.append(
                    "I couldn't apply one requested change because its details were unclear."
                )
                continue
            change = proposal.change
            original = observed.get(change.record_id) if change.record_id else None
            value = result.record.value if result.outcome == "accepted" and result.record else None
            value = value or change.value or (original.value if original else None)
            text = " ".join(value.content.split()) if value else ""
            label = (
                f"“{text[:159]}{'…' if len(text) > 159 else ''}”" if text else "that information"
            )
            if result.outcome == "accepted":
                verb = {"add": "saved", "update": "updated", "remove": "removed"}[change.action]
                parts.append(f"I {verb} {label}.")
                continue
            verb = {"add": "save", "update": "update", "remove": "remove"}[change.action]
            reason = {
                "The record changed": "the saved information changed while I was working",
                "The baseline changed": "the usual schedule changed while I was working",
                "Unknown context target": "I couldn't find the saved information",
                "Prerequisite was not accepted": "an earlier required change couldn't be made",
                "Invalid occurrence baseline": "there was no matching usual schedule",
                "Baseline is inactive on that date": "the usual schedule doesn't apply that day",
                "This occurrence already has an exception": "that date already has an exception",
            }.get(result.reason or "", "I couldn't verify the requested details")
            parts.append(f"I couldn't {verb} {label} because {reason}.")
        parts.extend(
            event_reply_parts(decision.event_operations[: len(event_results)], event_results)
        )
    if decision.clarification:
        parts.append(decision.clarification)
    return " ".join(parts)


EXPECTED_OUTCOMES = frozenset(
    {"resolved", "cancelled", "superseded", "obsolete_attempt", "session_revoked"}
)


def _elapsed_ms(started: float) -> float:
    """Measure elapsed processing time with a monotonic clock in milliseconds."""
    return round((time.perf_counter() - started) * 1000, 1)


def _queue_reason(exc: Exception) -> str:
    """Name only failures known to be database or OS availability problems."""
    return (
        "database_unavailable" if isinstance(exc, SQLAlchemyError | OSError) else "unexpected_error"
    )


async def record_failure(
    database: Database, state: ButlerProcessingState, exc: Exception, elapsed_ms: float
) -> None:
    """Persist a user-retryable failure for this attempt and report its phase and cause."""
    cause = exc.__cause__ if isinstance(exc, PhaseFailure) and exc.__cause__ else exc
    phase = exc.phase if isinstance(exc, PhaseFailure) else "unknown"
    if isinstance(cause, InvalidProviderOutput):
        phase, reason = "provider_output_validation", cause.reason
    elif isinstance(cause, InteractionCapacityError):
        reason = "capacity_limit"
    elif isinstance(cause, ProviderFailure):
        reason = cause.reason
    elif isinstance(cause, SQLAlchemyError | OSError):
        reason = "database_unavailable"
    else:
        reason = "unexpected_error"
    capacity = isinstance(cause, InteractionCapacityError)
    error = (
        "Your saved context and this message exceed Butler's input capacity."
        if capacity
        else "Butler could not complete this interaction. Try again."
    )
    logger.error(
        "%s",
        diagnostic_fields(
            component="worker",
            phase=phase,
            outcome="failed",
            reason=reason,
            duration_ms=elapsed_ms,
            exception_type=type(cause).__name__,
            location=exception_location(cause),
            recovery="user_retry",
        ),
    )
    try:
        async with database.sessions() as session:
            persisted = await session.execute(
                update(InteractionRequest)
                .where(
                    InteractionRequest.account_id == state["account_id"],
                    InteractionRequest.id == state["request_id"],
                    InteractionRequest.status == "processing",
                    InteractionRequest.attempt == state["attempt"],
                )
                .values(status="failed", audio=None, lease_until=None, result={"error": error})
            )
            await session.commit()
    except (SQLAlchemyError, OSError) as persist_error:
        logger.error(
            "%s",
            diagnostic_fields(
                component="worker",
                phase="outcome_recovery",
                outcome="failed",
                reason="database_unavailable",
                exception_type=type(persist_error).__name__,
                location=exception_location(persist_error),
                recovery="lease_expiry",
            ),
        )
        return
    if persisted.rowcount:
        logger.info(
            "%s",
            diagnostic_fields(
                component="worker",
                phase="interaction",
                previous_state="processing",
                new_state="failed",
                reason=reason,
            ),
        )
    else:
        logger.info(
            "%s",
            diagnostic_fields(
                component="worker",
                phase="interaction",
                outcome="not_persisted",
                reason="attempt_no_longer_current",
            ),
        )


def interaction_graph(database: Database, settings: Settings, decide: DecideInteraction):
    """Build the single workflow shared by typed and spoken input."""

    async def gather(state: ButlerProcessingState) -> dict[str, object]:
        return await in_phase("context_preparation", prepare(database, settings, state))

    async def understand(state: ButlerProcessingState) -> dict[str, object]:
        prepared = state.get("prepared")
        if prepared is None:
            return {}
        ownership = await current_attempt(database, state)
        if ownership != "owned":
            return {"outcome": ownership}
        # Cancel local provider I/O if the database says the request no longer owns its result.
        task = asyncio.ensure_future(
            in_phase("provider_invocation", decide(prepared, state.get("audio")))
        )
        try:
            while not task.done():
                await asyncio.wait((task,), timeout=0.5)
                ownership = await current_attempt(database, state)
                if ownership != "owned":
                    return {"outcome": ownership}
            return {"decision": await task}
        finally:
            if not task.done():
                task.cancel()
            await asyncio.gather(task, return_exceptions=True)

    async def commit(state: ButlerProcessingState) -> dict[str, object]:
        if decision := state.get("decision"):
            return {
                "outcome": await in_phase(
                    "result_persistence", apply_outcomes(database, state, decision)
                )
            }
        return {}

    graph = StateGraph(ButlerProcessingState)
    graph.add_node("prepare_context", gather)  # pyright: ignore[reportUnknownMemberType]
    graph.add_node("understand", understand)  # pyright: ignore[reportUnknownMemberType]
    graph.add_node("commit", commit)  # pyright: ignore[reportUnknownMemberType]
    graph.add_edge(START, "prepare_context")
    graph.add_edge("prepare_context", "understand")
    graph.add_edge("understand", "commit")
    graph.add_edge("commit", END)
    return graph.compile()  # pyright: ignore[reportUnknownMemberType]


async def process_interactions(
    database: Database, settings: Settings, decide: DecideInteraction
) -> None:
    """Drain accepted requests with bounded concurrency and restart recovery."""
    graph = interaction_graph(database, settings, decide)

    async def run(state: ButlerProcessingState) -> None:
        started = time.perf_counter()
        token = bind_correlation(
            interaction_id=str(state["request_id"]), attempt=str(state["attempt"])
        )
        try:
            result = await graph.ainvoke(state)  # pyright: ignore[reportUnknownMemberType]
            outcome = str(cast(dict[str, object], result).get("outcome", "unknown"))
            logger.log(
                logging.INFO if outcome in EXPECTED_OUTCOMES else logging.WARNING,
                "%s",
                diagnostic_fields(
                    component="worker",
                    phase="interaction",
                    outcome=outcome,
                    duration_ms=_elapsed_ms(started),
                ),
            )
        except Exception as exc:
            await record_failure(database, state, exc, _elapsed_ms(started))
        finally:
            reset_correlation(token)

    def completed(task: asyncio.Task[None]) -> None:
        if not task.cancelled() and task.exception() is not None:
            logger.error(
                "%s",
                diagnostic_fields(
                    component="worker",
                    phase="outcome_recovery",
                    outcome="failed",
                    reason="unexpected_error",
                    exception_type=type(task.exception()).__name__,
                ),
            )

    tasks: set[asyncio.Task[None]] = set()
    try:
        while True:
            tasks = {task for task in tasks if not task.done()}
            try:
                if len(tasks) < 4 and (state := await next_attempt(database)) is not None:
                    task = asyncio.create_task(run(state))
                    task.add_done_callback(completed)
                    tasks.add(task)
                    continue
            except Exception as exc:
                logger.warning(
                    "%s",
                    diagnostic_fields(
                        component="worker",
                        phase="queue_claim",
                        outcome="retrying",
                        reason=_queue_reason(exc),
                        retry_in_seconds=2,
                        exception_type=type(exc).__name__,
                        location=exception_location(exc)
                        if not isinstance(exc, SQLAlchemyError | OSError)
                        else None,
                    ),
                )
                await asyncio.sleep(2)
            await asyncio.sleep(0.5)
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
