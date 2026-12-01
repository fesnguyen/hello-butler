"""Accept, reconcile and cancel durable Natural Interaction requests."""

import hashlib
import io
import logging
import sys
import wave
from array import array
from datetime import UTC, datetime
from typing import Annotated, Literal, cast
from uuid import UUID, uuid4
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import APIRouter, Form, HTTPException, Query, Request, UploadFile
from pydantic import BaseModel
from sqlalchemy import select, tuple_, update
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.concurrency import run_in_threadpool

from app.auth import AuthSession, now
from app.logging_config import diagnostic_fields
from app.models import ConversationEntry, InteractionRequest
from app.personal_context import CurrentAccount, lock_account

router = APIRouter(prefix="/account", tags=["natural-interaction"])
Medium = Literal["text", "audio"]
Status = Literal["accepted", "processing", "resolved", "failed", "superseded", "cancelled"]
UNFINISHED = ("accepted", "processing")
MAX_AUDIO = 4 * 1024 * 1024
logger = logging.getLogger(__name__)


class Message(BaseModel):
    """Expose canonical account conversation text with its stable identity."""

    id: UUID
    request_id: UUID
    author: Literal["user", "butler"]
    text: str
    created_at: datetime


class InteractionResult(BaseModel):
    """Reconcile current status, attempt, messages and accepted outcomes."""

    id: UUID
    medium: Medium
    status: Status
    attempt: int
    messages: list[Message]
    outcomes: list[dict[str, object]] | None = None
    error: str | None = None


def message_from(row: ConversationEntry) -> Message:
    """Project saved text for a device or the processing input."""
    return Message(
        id=row.id,
        request_id=row.request_id,
        author=cast(Literal["user", "butler"], row.author),
        text=row.text,
        created_at=row.created_at,
    )


async def append_message(
    session: AsyncSession, row: InteractionRequest, author: str, text: str, created_at: datetime
) -> None:
    """Write one message in the same transaction as its request update."""
    session.add(
        ConversationEntry(
            account_id=row.account_id,
            id=uuid4(),
            request_id=row.id,
            author=author,
            text=text,
            created_at=created_at,
        )
    )
    await session.flush()


async def interaction_result(session: AsyncSession, row: InteractionRequest) -> InteractionResult:
    """Return the durable request result, including an already committed reply."""
    rows = await session.scalars(
        select(ConversationEntry)
        .where(
            ConversationEntry.account_id == row.account_id,
            ConversationEntry.request_id == row.id,
        )
        .order_by(ConversationEntry.created_at, ConversationEntry.id)
    )
    data = row.result or {}
    return InteractionResult(
        id=row.id,
        medium=cast(Medium, row.medium),
        status=cast(Status, row.status),
        attempt=row.attempt,
        messages=[message_from(entry) for entry in rows],
        outcomes=cast(list[dict[str, object]] | None, data.get("outcomes")),
        error=cast(str | None, data.get("error")),
    )


def validate_audio(data: bytes) -> None:
    """Reject malformed, truncated and silent WAV data before supersession."""
    try:
        with wave.open(io.BytesIO(data)) as wav:
            frames = wav.getnframes()
            if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) != (1, 2, 16000):
                raise ValueError
            if not 4800 <= frames <= 16000 * 120:
                raise ValueError
            pcm = wav.readframes(frames)
            if len(pcm) != frames * 2:
                raise ValueError
            samples = array("h", pcm)
            if sys.byteorder != "little":
                samples.byteswap()
            if sum(abs(sample) >= 300 for sample in samples[4000:]) < 800:
                raise ValueError
    except (EOFError, ValueError, wave.Error, OverflowError):
        raise HTTPException(422, "Invalid voice capture") from None


async def read_audio(upload: UploadFile | None) -> bytes | None:
    """Read only a bounded WAV and verify it off the event loop."""
    if upload is None:
        return None
    data = await upload.read(MAX_AUDIO + 1)
    if len(data) > MAX_AUDIO:
        raise HTTPException(413, "Voice capture is too large")
    await run_in_threadpool(validate_audio, data)
    return data


def fingerprint(medium: str, timezone: str, data: bytes) -> str:
    """Check exact request replay without keeping completed audio."""
    return hashlib.sha256(b"\0".join((medium.encode(), timezone.encode(), data))).hexdigest()


@router.put("/interactions/{request_id}")
async def submit_interaction(
    request_id: UUID,
    request: Request,
    account: CurrentAccount,
    session: AuthSession,
    timezone: Annotated[str, Form(max_length=80)],
    text: Annotated[str | None, Form(max_length=10000)] = None,
    supersedes: Annotated[str | None, Form(max_length=4096)] = None,
    submitted_at: Annotated[datetime | None, Form()] = None,
    audio: UploadFile | None = None,
) -> InteractionResult:
    """Accept one validated request and atomically supersede unfinished work."""
    # 1. Validate the input before changing existing requests.
    try:
        ZoneInfo(timezone)
        predecessors = (
            {UUID(value) for value in supersedes.split(",")} if supersedes else set[UUID]()
        )
    except (ValueError, ZoneInfoNotFoundError):
        raise HTTPException(422, "Invalid timezone or superseded request ID") from None
    if request_id in predecessors or (submitted_at and submitted_at.utcoffset() is None):
        raise HTTPException(422, "Invalid input timestamp or superseded request")
    if (text is None) == (audio is None) or (text is not None and not text.strip()):
        raise HTTPException(422, "Submit one nonblank text or voice capture")
    data = await read_audio(audio)
    medium = "audio" if data is not None else "text"
    digest = fingerprint(medium, timezone, data if data is not None else (text or "").encode())
    family = cast(UUID, request.state.session_family_id)
    instant = now()
    input_at = min(instant, submitted_at.astimezone(UTC)) if submitted_at else instant

    # 2. Reconcile an existing ID, including a late upload already superseded.
    await lock_account(session, account.id)
    existing = await session.get(InteractionRequest, (account.id, request_id))
    if existing:
        if existing.fingerprint and existing.fingerprint != digest:
            logger.warning(
                "%s",
                diagnostic_fields(
                    component="interaction",
                    phase="acceptance",
                    interaction_id=request_id,
                    outcome="rejected",
                    reason="request_id_reused_with_different_input",
                ),
            )
            raise HTTPException(409, "Request ID already used for different input")
        logger.info(
            "%s",
            diagnostic_fields(
                component="interaction",
                phase="acceptance",
                interaction_id=request_id,
                outcome="idempotent_replay",
                current_state=existing.status,
            ),
        )
        return await interaction_result(session, existing)

    # 3. Replace existing work and mark predecessors whose upload has yet to arrive.
    await session.execute(
        update(InteractionRequest)
        .where(
            InteractionRequest.account_id == account.id,
            InteractionRequest.status.in_(UNFINISHED),
        )
        .values(status="superseded", audio=None, lease_until=None)
    )
    for pending in predecessors:
        if await session.get(InteractionRequest, (account.id, pending)) is None:
            session.add(terminal_request(account.id, pending, family, instant, "superseded"))
    row = InteractionRequest(
        account_id=account.id,
        id=request_id,
        session_family_id=family,
        medium=medium,
        status="accepted",
        fingerprint=digest,
        timezone=timezone,
        input_text=text,
        audio=data,
        created_at=instant,
        input_at=input_at,
        attempt=0,
    )
    session.add(row)
    await session.flush()
    if text is not None:
        await append_message(session, row, "user", text, input_at)
    await session.commit()
    logger.info(
        "%s",
        diagnostic_fields(
            component="interaction",
            phase="acceptance",
            interaction_id=request_id,
            outcome="succeeded",
            previous_state=None,
            new_state="accepted",
            medium=medium,
        ),
    )
    return await interaction_result(session, row)


async def owned_request(
    session: AsyncSession, account_id: UUID, request_id: UUID
) -> InteractionRequest:
    """Resolve request identity within the requesting account or report absence."""
    row = await session.get(InteractionRequest, (account_id, request_id))
    if row is None:
        raise HTTPException(404, "Interaction not found")
    return row


@router.get("/interactions/{request_id}")
async def get_interaction(
    request_id: UUID, account: CurrentAccount, session: AuthSession
) -> InteractionResult:
    """Reconcile acceptance or completion after an interrupted connection."""
    return await interaction_result(session, await owned_request(session, account.id, request_id))


def terminal_request(
    account_id: UUID,
    request_id: UUID,
    family: UUID,
    instant: datetime,
    status: Literal["cancelled", "superseded"],
) -> InteractionRequest:
    """Reserve a terminal request ID whose delayed upload must never start processing."""
    return InteractionRequest(
        account_id=account_id,
        id=request_id,
        session_family_id=family,
        medium="text",
        status=status,
        fingerprint="",
        timezone="UTC",
        attempt=0,
        created_at=instant,
        input_at=instant,
    )


@router.post("/interactions/{request_id}/cancel")
async def cancel(
    request_id: UUID, request: Request, account: CurrentAccount, session: AuthSession
) -> InteractionResult:
    """Stop unfinished work, including uploads still in flight, and preserve committed results."""
    await lock_account(session, account.id)
    row = await session.get(InteractionRequest, (account.id, request_id))
    if row is None:
        row = terminal_request(
            account.id, request_id, cast(UUID, request.state.session_family_id), now(), "cancelled"
        )
        session.add(row)
        await session.commit()
    elif row.status in UNFINISHED:
        row.status = "cancelled"
        row.lease_until = None
        row.audio = None
        await session.commit()
    logger.info(
        "%s",
        diagnostic_fields(
            component="interaction",
            phase="cancellation",
            interaction_id=request_id,
            outcome="succeeded",
            current_state=row.status,
        ),
    )
    return await interaction_result(session, row)


@router.post("/interactions/{request_id}/retry")
async def retry(
    request_id: UUID,
    request: Request,
    account: CurrentAccount,
    session: AuthSession,
    expected_attempt: Annotated[int, Form(ge=0)],
    audio: UploadFile | None = None,
) -> InteractionResult:
    """Retry the latest failed attempt with its original input and identity."""
    data = await read_audio(audio)
    await lock_account(session, account.id)
    row = await owned_request(session, account.id, request_id)
    if row.status == "failed" and row.attempt == expected_attempt:
        if row.medium == "audio" and (
            data is None or fingerprint("audio", row.timezone, data) != row.fingerprint
        ):
            raise HTTPException(409, "Retry requires the original voice capture")
        if row.medium == "text" and data is not None:
            raise HTTPException(422, "Text retry does not take audio")
        newer = await session.scalar(
            select(InteractionRequest.id)
            .where(
                InteractionRequest.account_id == account.id,
                tuple_(InteractionRequest.created_at, InteractionRequest.id)
                > (row.created_at, row.id),
                InteractionRequest.fingerprint != "",
            )
            .limit(1)
        )
        if newer is not None:
            raise HTTPException(409, "A newer interaction already exists")
        row.status = "accepted"
        row.result = None
        row.audio = data
        row.session_family_id = cast(UUID, request.state.session_family_id)
        await session.commit()
    logger.info(
        "%s",
        diagnostic_fields(
            component="interaction",
            phase="retry",
            interaction_id=request_id,
            expected_attempt=expected_attempt,
            outcome="succeeded" if row.status == "accepted" else "rejected",
            current_state=row.status,
        ),
    )
    return await interaction_result(session, row)


@router.get("/conversation")
async def conversation(
    account: CurrentAccount,
    session: AuthSession,
    before: UUID | None = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 100,
) -> list[Message]:
    """Page account history independently of the bounded AI input window."""
    stmt = select(ConversationEntry).where(ConversationEntry.account_id == account.id)
    if before is not None:
        cursor = await session.get(ConversationEntry, (account.id, before))
        if not cursor:
            raise HTTPException(404, "Conversation position not found")
        stmt = stmt.where(
            tuple_(ConversationEntry.created_at, ConversationEntry.id)
            < (cursor.created_at, cursor.id)
        )
    rows = await session.scalars(
        stmt.order_by(ConversationEntry.created_at.desc(), ConversationEntry.id.desc()).limit(limit)
    )
    return [message_from(row) for row in reversed(rows.all())]
