"""Orchestrate Natural Interaction from durable acceptance through a truthful reply."""

import asyncio
import logging
import re
from datetime import datetime, timedelta
from typing import Literal, NotRequired, TypedDict, cast
from uuid import UUID
from zoneinfo import ZoneInfo

from langgraph.graph import END, START, StateGraph  # pyright: ignore[reportMissingTypeStubs]
from sqlalchemy import select, tuple_, update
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
from app.database import Database
from app.interactions import append_message, message_from
from app.models import Account, ConversationEntry, InteractionRequest, RefreshSession
from app.openai_provider import ButlerDecision, DecideInteraction
from app.personal_context import (
    ContextMutationResult,
    ContextRecord,
    apply_context_mutation,
    load_context,
    lock_account,
    resolve_applicable_context,
)

logger = logging.getLogger(__name__)


class ButlerProcessingState(TypedDict):
    """Carry one leased attempt through context preparation, decision and commit."""

    account_id: UUID
    request_id: UUID
    attempt: int
    prepared: NotRequired[PreparedAIContext]
    audio: NotRequired[bytes | None]
    revisions: NotRequired[dict[UUID, int]]
    decision: NotRequired[ButlerDecision]


async def next_attempt(database: Database) -> ButlerProcessingState | None:
    """Claim an accepted request and make interrupted leases explicitly retryable."""
    async with database.sessions() as session:
        instant = now()
        await session.execute(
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
        row.status = "processing"
        row.attempt += 1
        row.lease_until = instant + timedelta(seconds=150)
        state: ButlerProcessingState = {
            "account_id": row.account_id,
            "request_id": row.id,
            "attempt": row.attempt,
        }
        await session.commit()
        return state


async def current_attempt(database: Database, state: ButlerProcessingState) -> bool:
    """Check durable ownership and stop work when its sign-in was revoked."""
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
        if row is None or row.status != "processing" or row.attempt != state["attempt"]:
            return False
        if await family_active(session, row):
            return True
        await session.execute(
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
        return False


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
    records: list[ContextRecord],
    day: datetime,
    text: str | None,
    history: tuple[HistoryMessage, ...],
) -> tuple[list[ContextRecord], list[ContextRecord]]:
    """Prioritize matching records and keep references separate from active context."""
    terms = {
        word
        for word in re.findall(
            r"\w+", " ".join((text or "", *(item["text"] for item in history))).casefold()
        )
        if len(word) >= 3
    }

    def relevance(record: ContextRecord) -> tuple[int, int, UUID]:
        words: set[str] = (
            set(re.findall(r"\w+", record.value.content.casefold())) if record.value else set()
        )
        return len(terms & words), record.revision, record.id

    active_records = resolve_applicable_context(records, day.date())
    applicable = sorted(active_records, key=relevance, reverse=True)[:24]
    active = {item.id for item in active_records}
    baselines = {item.value.exception_to for item in applicable if item.value}
    additional = [
        item
        for item in records
        if item.id not in active
        and (text is None or item.id in baselines or relevance(item)[0] > 0)
    ]
    return applicable, sorted(
        additional,
        key=lambda item: (item.id in baselines, relevance(item)),
        reverse=True,
    )[:16]


async def prepare(
    database: Database, settings: Settings, state: ButlerProcessingState
) -> dict[str, object]:
    """Gather account data and have the builder format the current interaction."""
    if not await current_attempt(database, state):
        return {}
    async with database.sessions() as session:
        row = await session.get(InteractionRequest, (state["account_id"], state["request_id"]))
        account = await session.get(Account, state["account_id"])
        if row is None or account is None:
            return {}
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
        records = [
            record for record in await load_context(session, account.id) if not record.deleted
        ]
        applicable, additional = select_context(records, local_now, row.input_text, history)
        clarification = await latest_clarification(session, row, cutoff)
        context = ButlerContext(
            local_now,
            row.timezone,
            account.display_name,
            tuple(applicable),
            tuple(additional),
            history,
            clarification,
        )
        prepared = build_interaction_context(
            context,
            InteractionInput(
                cast(Literal["text", "audio"], row.medium),
                row.input_text,
                row.input_at.astimezone(timezone),
            ),
        )
        return {
            "prepared": prepared,
            "audio": row.audio,
            "revisions": {record.id: record.revision for record in (*applicable, *additional)},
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


async def apply_outcomes(
    database: Database, state: ButlerProcessingState, decision: ButlerDecision
) -> None:
    """Commit changes and canonical messages only while this attempt can still write."""
    # 1. Recheck ownership in the transaction that can change the account.
    async with database.sessions() as session:
        account = state["account_id"]
        await lock_account(session, account)
        row = await session.get(
            InteractionRequest, (account, state["request_id"]), with_for_update=True
        )
        if row is None or row.status != "processing" or row.attempt != state["attempt"]:
            return
        if not await family_active(session, row, lock=True):
            row.status, row.audio, row.lease_until = "cancelled", None, None
            await session.commit()
            return
        if row.medium == "audio" and not decision.transcript:
            raise ValueError("Missing voice transcript")

        # 2. Apply independent proposals and keep rejected changes out of the accepted state.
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
                    session, account, proposal.change, observed_revisions=state.get("revisions", {})
                )
            results.append(result)

        # 3. Report actual outcomes and remove raw voice bytes from the completed request.
        accepted = sum(item.outcome == "accepted" for item in results)
        response = decision.response
        if 0 < accepted < len(results):
            response = f"I saved {accepted} of {len(results)} requested context changes."
        elif results and not accepted:
            response = (
                "I couldn't apply those context changes. "
                "Please review the current values in Settings."
            )
        if decision.clarification:
            response = f"{response} {decision.clarification}" if results else decision.clarification
        if row.medium == "audio" and decision.transcript is not None:
            await append_message(session, row, "user", decision.transcript, row.input_at)
        await append_message(session, row, "butler", response, now())
        row.status, row.audio, row.lease_until = "resolved", None, None
        row.result = {
            "outcomes": [result.model_dump(mode="json") for result in results],
            "awaiting_clarification": decision.clarification is not None,
        }
        await session.commit()


def interaction_graph(database: Database, settings: Settings, decide: DecideInteraction):
    """Build the single workflow shared by typed and spoken input."""

    async def gather(state: ButlerProcessingState) -> dict[str, object]:
        return await prepare(database, settings, state)

    async def understand(state: ButlerProcessingState) -> dict[str, object]:
        prepared = state.get("prepared")
        if prepared is None or not await current_attempt(database, state):
            return {}
        # Cancel local provider I/O if the database says the request no longer owns its result.
        task = asyncio.ensure_future(decide(prepared, state.get("audio")))
        try:
            while not task.done():
                await asyncio.wait((task,), timeout=0.5)
                if not await current_attempt(database, state):
                    return {}
            return {"decision": await task}
        finally:
            if not task.done():
                task.cancel()
            await asyncio.gather(task, return_exceptions=True)

    async def commit(state: ButlerProcessingState) -> dict[str, object]:
        if decision := state.get("decision"):
            await apply_outcomes(database, state, decision)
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
        try:
            await graph.ainvoke(state)  # pyright: ignore[reportUnknownMemberType]
        except Exception as exc:
            logger.warning("Interaction %s failed (%s)", state["request_id"], type(exc).__name__)
            async with database.sessions() as session:
                await session.execute(
                    update(InteractionRequest)
                    .where(
                        InteractionRequest.account_id == state["account_id"],
                        InteractionRequest.id == state["request_id"],
                        InteractionRequest.status == "processing",
                        InteractionRequest.attempt == state["attempt"],
                    )
                    .values(
                        status="failed",
                        audio=None,
                        lease_until=None,
                        result={"error": "Butler could not complete this interaction. Try again."},
                    )
                )
                await session.commit()

    def completed(task: asyncio.Task[None]) -> None:
        if not task.cancelled() and task.exception() is not None:
            logger.warning("Could not save the interaction outcome")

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
                logger.warning("Interaction queue unavailable (%s)", type(exc).__name__)
                await asyncio.sleep(2)
            await asyncio.sleep(0.5)
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
