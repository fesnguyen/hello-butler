from __future__ import annotations

import asyncio
import logging
import uuid
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import cast

from pydantic import BaseModel, Field
from sqlalchemy import or_, select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.application.butler.contracts import (
    ButlerResult,
    ChangedEntity,
    InteractionMode,
)
from app.application.butler.idempotency import ButlerRequestCancelled
from app.application.butler.service import ButlerService
from app.application.push.service import PushService
from app.application.speech import SpeechService
from app.core.config import Settings
from app.infrastructure.db.models import ButlerActionReceiptModel, ButlerRequestModel

logger = logging.getLogger(__name__)


class ButlerRequestAccepted(BaseModel):
    request_id: uuid.UUID
    status: str = "accepted"


class ButlerRequestResult(BaseModel):
    request_id: uuid.UUID
    status: str
    input_source: str
    interaction_mode: str
    user_message_text: str | None = None
    response_text: str | None = None
    audio_status: str = "unavailable"
    response_audio_url: str | None = None
    response_audio_mime_type: str | None = None
    response_audio_duration_ms: int | None = None
    changed_entities: list[ChangedEntity] = Field(default_factory=lambda: list[ChangedEntity]())
    requires_follow_up: bool = False
    created_at: datetime
    completed_at: datetime | None = None
    failure_reason: str | None = None
    warnings: list[str] = Field(default_factory=list)


class ButlerRequestConflict(RuntimeError):
    pass


class ButlerRequestService:
    """Owns durable Butler request transitions and cancellable local processing."""

    def __init__(
        self,
        *,
        settings: Settings,
        session_factory: async_sessionmaker[AsyncSession],
        butler: ButlerService,
        push: PushService,
        speech: SpeechService,
    ) -> None:
        self._settings = settings
        self._sessions = session_factory
        self._butler = butler
        self._push = push
        self._speech = speech
        self._processing: dict[uuid.UUID, asyncio.Task[None]] = {}

    async def accept_text(
        self, *, request_id: uuid.UUID, user_id: uuid.UUID, message: str
    ) -> ButlerRequestAccepted:
        if not message.strip():
            raise ValueError("message must not be blank")
        status = await self._accept(
            ButlerRequestModel(
                id=request_id,
                user_id=user_id,
                input_source="text",
                interaction_mode="talk",
                submitted_text=message,
            )
        )
        return ButlerRequestAccepted(request_id=request_id, status=status)

    async def accept_audio(
        self,
        *,
        request_id: uuid.UUID,
        user_id: uuid.UUID,
        interaction_mode: InteractionMode,
        path: Path,
        mime_type: str,
    ) -> ButlerRequestAccepted:
        status = await self._accept(
            ButlerRequestModel(
                id=request_id,
                user_id=user_id,
                input_source="audio",
                interaction_mode=interaction_mode,
                input_audio_path=str(path),
                input_audio_mime_type=mime_type,
            )
        )
        return ButlerRequestAccepted(request_id=request_id, status=status)

    async def _accept(self, incoming: ButlerRequestModel) -> str:
        superseded: str | None = None
        async with self._sessions() as session, session.begin():
            # An insert racing a cancellation tombstone resolves against the same primary key.
            inserted = await session.scalar(
                insert(ButlerRequestModel)
                .values(
                    id=incoming.id,
                    user_id=incoming.user_id,
                    input_source=incoming.input_source,
                    interaction_mode=incoming.interaction_mode,
                    submitted_text=incoming.submitted_text,
                    input_audio_path=incoming.input_audio_path,
                    input_audio_mime_type=incoming.input_audio_mime_type,
                )
                .on_conflict_do_nothing(index_elements=["id"])
                .returning(ButlerRequestModel.id)
            )
            if inserted is not None:
                return "accepted"
            current = await session.get_one(ButlerRequestModel, incoming.id, with_for_update=True)
            if current.user_id != incoming.user_id:
                raise ButlerRequestConflict("request_id belongs to different request content")
            if current.status == "cancelled":
                return "cancelled"
            same = (
                current.input_source == incoming.input_source
                and current.interaction_mode == incoming.interaction_mode
                and current.submitted_text == incoming.submitted_text
            )
            if not same:
                raise ButlerRequestConflict("request_id belongs to different request content")
            if current.status == "failed":
                current.status = "accepted"
                current.failure_reason = None
                status = "accepted"
            else:
                status = current.status
            if status == "accepted" and incoming.input_audio_path:
                superseded = current.input_audio_path
                current.input_audio_path = incoming.input_audio_path
                current.input_audio_mime_type = incoming.input_audio_mime_type
        if superseded and superseded != incoming.input_audio_path:
            await self._delete_file(superseded)
        return status

    async def cancel(self, user_id: uuid.UUID, request_id: uuid.UUID) -> ButlerRequestResult | None:
        """Persist a cancellation or return the actual outcome if completion won the race."""
        async with self._sessions() as session, session.begin():
            await session.execute(
                insert(ButlerRequestModel)
                .values(
                    id=request_id,
                    user_id=user_id,
                    input_source="text",
                    interaction_mode="talk",
                    status="cancelled",
                    audio_status="unavailable",
                )
                .on_conflict_do_nothing(index_elements=["id"])
            )
            request = await session.get_one(ButlerRequestModel, request_id, with_for_update=True)
            if request.user_id != user_id:
                return None
            was_processing = request.status == "processing"
            changed = request.status not in ("cancelled", "completed")
            if changed:
                receipt = await session.get(ButlerActionReceiptModel, request_id)
                if receipt is not None:
                    outcome = ButlerResult.model_validate(receipt.result)
                    request.changed_entities = [
                        entity.model_dump(mode="json") for entity in outcome.changed_entities
                    ]
                if request.input_audio_path:
                    # A decoder in another process may still hold the file. Its worker cleans
                    # up on exit; maintenance handles interrupted processes after the grace period.
                    request.input_audio_delete_after = datetime.now(UTC) + timedelta(
                        minutes=self._settings.butler_processing_stale_minutes
                        if was_processing
                        else 0
                    )
                request.status = "cancelled"
                request.audio_status = "unavailable"
                request.failure_reason = None

            cancelled = request.status == "cancelled"

        if cancelled:
            task = self._processing.get(request_id)
            if task is not None:
                # A retry can deliver a signal missed after the durable write.
                if not task.done() and not task.cancelling():
                    task.cancel()
            elif changed and not was_processing:
                await self._cleanup_cancelled_input(request_id)
        return await self.result(user_id, request_id)

    async def process(self, request_id: uuid.UUID) -> None:
        """Run one cancellable job per request without cancelling the HTTP response task."""
        if request_id in self._processing:
            return
        task = asyncio.create_task(self._process(request_id))
        self._processing[request_id] = task
        try:
            await task
        except asyncio.CancelledError:
            # Propagate shutdown/caller cancellation, while allowing an explicit request
            # cancellation to finish the surrounding FastAPI background call normally.
            parent = asyncio.current_task()
            if parent is not None and parent.cancelling():
                raise
        finally:
            self._processing.pop(request_id, None)
            await self._cleanup_cancelled_input(request_id)

    async def _process(self, request_id: uuid.UUID) -> None:
        """Claim, reason, and publish only if this request completes successfully."""
        try:
            request = await self._claim(request_id)
            if request is None:
                return
            logger.info(
                "Processing Butler request request_id=%s mode=%s source=%s audio_type=%s",
                request.id,
                request.interaction_mode,
                request.input_source,
                request.input_audio_mime_type,
            )
            await self._push.butler_request_state(
                request.user_id, "butler_request_handling", request.id
            )
            audio_path = Path(request.input_audio_path) if request.input_audio_path else None
            if request.input_source == "audio" and audio_path is None:
                raise RuntimeError("Accepted audio request has no input asset")
            result = await self._butler.handle(
                request_id=request.id,
                user_id=request.user_id,
                interaction_mode=cast(InteractionMode, request.interaction_mode),
                message=request.submitted_text,
                audio_path=audio_path,
                audio_mime_type=request.input_audio_mime_type,
            )
            if not await self._complete(request.id, result):
                return
            try:
                await self._delete_file(request.input_audio_path)
                await self._clear_input_path(request.id)
                if request.input_audio_path:
                    logger.info(
                        "Temporary input audio deleted request_id=%s path=%s",
                        request.id,
                        request.input_audio_path,
                    )
            except Exception:
                logger.exception(
                    "Temporary input audio cleanup failed request_id=%s; "
                    "maintenance cleanup retained",
                    request.id,
                )
            try:
                await self._push.butler_request_state(
                    request.user_id, "butler_request_completed", request.id
                )
            finally:
                asyncio.create_task(self._speech.generate("request", request.id))
        except asyncio.CancelledError:
            raise
        except ButlerRequestCancelled:
            return
        except Exception as exc:
            logger.exception("Butler request %s failed", request_id)
            await self._fail(request_id, exc)

    async def _cleanup_cancelled_input(self, request_id: uuid.UUID) -> None:
        """Delete cancelled input after its local processing task releases the recording."""
        try:
            async with self._sessions() as session, session.begin():
                request = await session.get(ButlerRequestModel, request_id, with_for_update=True)
                if (
                    request is not None
                    and request.status == "cancelled"
                    and request.input_audio_path
                ):
                    await self._delete_file(request.input_audio_path)
                    request.input_audio_path = None
                    request.input_audio_delete_after = None
        except Exception:
            logger.exception("Cancelled Butler input cleanup deferred request_id=%s", request_id)

    async def _claim(self, request_id: uuid.UUID) -> ButlerRequestModel | None:
        stale = datetime.now(UTC) - timedelta(
            minutes=self._settings.butler_processing_stale_minutes
        )
        async with self._sessions() as session, session.begin():
            request = await session.get(ButlerRequestModel, request_id, with_for_update=True)
            if request is None or request.status not in ("accepted", "processing", "failed"):
                return None
            if request.status == "processing" and request.updated_at >= stale:
                return None
            request.status = "processing"
            request.failure_reason = None
            await session.flush()
            session.expunge(request)
            return request

    async def _complete(
        self,
        request_id: uuid.UUID,
        result: ButlerResult,
    ) -> bool:
        now = datetime.now(UTC)
        async with self._sessions() as session, session.begin():
            request = await session.get(ButlerRequestModel, request_id, with_for_update=True)
            if request is None or request.status != "processing":
                return False
            request.user_message_text = result.user_message_text
            request.response_text = result.response
            request.audio_status = (
                "pending" if self._settings.butler_voice_enabled else "unavailable"
            )
            if request.input_audio_path:
                request.input_audio_delete_after = now
            request.changed_entities = [
                item.model_dump(mode="json") for item in result.changed_entities
            ]
            request.requires_follow_up = result.requires_follow_up
            request.status = "completed"
            request.completed_at = now
            request.failure_reason = None
            return True

    async def _fail(self, request_id: uuid.UUID, error: Exception) -> None:
        async with self._sessions() as session, session.begin():
            request = await session.get(ButlerRequestModel, request_id, with_for_update=True)
            if request is None or request.status != "processing":
                return
            request.status = "failed"
            request.failure_reason = type(error).__name__
            if request.input_audio_path:
                request.input_audio_delete_after = datetime.now(UTC) + timedelta(
                    hours=self._settings.butler_input_audio_failure_retention_hours
                )

    async def result(self, user_id: uuid.UUID, request_id: uuid.UUID) -> ButlerRequestResult | None:
        async with self._sessions() as session:
            request = await session.scalar(
                select(ButlerRequestModel).where(
                    ButlerRequestModel.id == request_id,
                    ButlerRequestModel.user_id == user_id,
                )
            )
        if request is None:
            return None
        if request.status == "completed":
            logger.info(
                "Butler result exposed request_id=%s response_audio_available=%s mime=%s",
                request.id,
                bool(request.response_audio_path),
                request.response_audio_mime_type,
            )
        return ButlerRequestResult(
            request_id=request.id,
            status=request.status,
            input_source=request.input_source,
            interaction_mode=request.interaction_mode,
            user_message_text=request.user_message_text,
            response_text=request.response_text,
            audio_status=request.audio_status,
            response_audio_url=f"/api/butler/requests/{request.id}/audio"
            if request.audio_status == "ready" and request.response_audio_path
            else None,
            response_audio_mime_type=request.response_audio_mime_type,
            response_audio_duration_ms=request.response_audio_duration_ms,
            changed_entities=[
                ChangedEntity.model_validate(item) for item in request.changed_entities
            ],
            requires_follow_up=request.requires_follow_up,
            created_at=request.created_at,
            completed_at=request.completed_at,
            failure_reason=request.failure_reason,
            warnings=(
                ["Response audio is unavailable; the text response is still complete."]
                if request.status == "completed"
                and request.response_text
                and request.audio_status == "unavailable"
                and self._settings.butler_voice_enabled
                else []
            ),
        )

    async def recent_results(
        self, user_id: uuid.UUID, limit: int = 50
    ) -> list[ButlerRequestResult]:
        async with self._sessions() as session:
            ids = list(
                (
                    await session.scalars(
                        select(ButlerRequestModel.id)
                        .where(
                            ButlerRequestModel.user_id == user_id,
                            ButlerRequestModel.status == "completed",
                        )
                        .order_by(ButlerRequestModel.completed_at.desc())
                        .limit(limit)
                    )
                ).all()
            )
        results = [await self.result(user_id, item) for item in reversed(ids)]
        return [item for item in results if item is not None]

    async def audio_path(self, user_id: uuid.UUID, request_id: uuid.UUID) -> Path | None:
        async with self._sessions() as session:
            request = await session.scalar(
                select(ButlerRequestModel).where(
                    ButlerRequestModel.id == request_id,
                    ButlerRequestModel.user_id == user_id,
                    ButlerRequestModel.status == "completed",
                )
            )
        path = (
            Path(request.response_audio_path) if request and request.response_audio_path else None
        )
        return path if path and path.is_file() else None

    async def recover(self) -> list[uuid.UUID]:
        stale = datetime.now(UTC) - timedelta(
            minutes=self._settings.butler_processing_stale_minutes
        )
        async with self._sessions() as session:
            return list(
                (
                    await session.scalars(
                        select(ButlerRequestModel.id).where(
                            or_(
                                ButlerRequestModel.status == "accepted",
                                (ButlerRequestModel.status == "processing")
                                & (ButlerRequestModel.updated_at < stale),
                            )
                        )
                    )
                ).all()
            )

    async def cleanup_audio(self) -> None:
        now = datetime.now(UTC)
        async with self._sessions() as session, session.begin():
            requests = list(
                (
                    await session.scalars(
                        select(ButlerRequestModel).where(
                            or_(
                                ButlerRequestModel.input_audio_delete_after <= now,
                                ButlerRequestModel.response_audio_delete_after <= now,
                            )
                        )
                    )
                ).all()
            )
            for request in requests:
                if request.input_audio_delete_after and request.input_audio_delete_after <= now:
                    try:
                        await self._delete_file(request.input_audio_path)
                    except OSError:
                        logger.warning(
                            "Expired retained input audio cleanup failed request_id=%s path=%s",
                            request.id,
                            request.input_audio_path,
                            exc_info=True,
                        )
                    else:
                        logger.info(
                            "Expired retained input audio deleted request_id=%s path=%s",
                            request.id,
                            request.input_audio_path,
                        )
                        request.input_audio_path = None
                        request.input_audio_delete_after = None
                if (
                    request.response_audio_delete_after
                    and request.response_audio_delete_after <= now
                ):
                    try:
                        await self._delete_file(request.response_audio_path)
                    except OSError:
                        logger.warning(
                            "Expired response audio cleanup failed request_id=%s path=%s",
                            request.id,
                            request.response_audio_path,
                            exc_info=True,
                        )
                    else:
                        logger.info(
                            "Expired response audio deleted request_id=%s path=%s",
                            request.id,
                            request.response_audio_path,
                        )
                        request.response_audio_path = None
                        request.response_audio_delete_after = None
                        request.audio_status = "unavailable"

    @staticmethod
    async def _delete_file(path: str | None) -> None:
        if path:
            await asyncio.to_thread(Path(path).unlink, missing_ok=True)

    async def _clear_input_path(self, request_id: uuid.UUID) -> None:
        async with self._sessions() as session, session.begin():
            request = await session.get(ButlerRequestModel, request_id)
            if request is not None:
                request.input_audio_path = None
                request.input_audio_delete_after = None
