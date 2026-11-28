import asyncio
import tempfile
import unittest
import uuid
from pathlib import Path
from unittest.mock import AsyncMock, patch

from app.application.butler.contracts import (
    ButlerAIUnavailableError,
    ButlerInteractionProposal,
    ButlerSpeech,
)
from app.application.butler.requests import ButlerRequestConflict, ButlerRequestService
from app.application.butler.service import ButlerService
from app.application.push.changes import DailyPlanChanges
from app.application.push.service import PushService
from app.application.speech import SpeechService
from app.core.config import Settings
from app.infrastructure.db.base import Base
from app.infrastructure.db.models import (
    ButlerRequestModel,
    ConversationMessageModel,
    DailyEventModel,
    UserContextEntryModel,
    UserModel,
)
from sqlalchemy import func, select
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine
from sqlalchemy.ext.compiler import compiles


@compiles(JSONB, "sqlite")
def sqlite_jsonb(type_, compiler, **kwargs):
    return "JSON"


class ButlerRequestTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.engine = create_async_engine(
            f"sqlite+aiosqlite:///{Path(self.directory.name) / 'test.db'}"
        )
        async with self.engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)
        self.sessions = async_sessionmaker(self.engine, expire_on_commit=False)
        self.user_id = uuid.uuid4()
        async with self.sessions() as session, session.begin():
            session.add(UserModel(id=self.user_id))

    async def asyncTearDown(self):
        await self.engine.dispose()
        self.directory.cleanup()

    async def test_duplicate_processing_produces_one_action_and_canonical_pair(self):
        settings = Settings(
            jwt_secret="test-only-secret-32-characters-long",
            butler_audio_root=str(Path(self.directory.name) / "audio"),
        )
        push_provider = AsyncMock()

        async def send_after_commit(tokens, data):
            if data["type"] == "butler_request_completed":
                async with self.sessions() as session:
                    persisted = await session.get(ButlerRequestModel, request_id)
                    self.assertEqual(persisted.status, "completed")
            return set()

        push_provider.send_data.side_effect = send_after_commit
        push = PushService(self.sessions, push_provider)
        await push.register(self.user_id, "phone-token")
        ai = AsyncMock()
        ai.interact.return_value = ButlerInteractionProposal(
            thought="The user asked to add exercise and the response confirms it.",
            user_message_text="  Add exercise.  ",
            response_text="Done. I added Exercise today.",
            decision={
                "intent": "command",
                "requested_action": "create_daily_event",
                "title": "Exercise",
            },
        )
        voice = AsyncMock()
        voice.synthesize.return_value = ButlerSpeech(
            audio=b"RIFF0000WAVEaudio", mime_type="audio/wav"
        )
        butler = ButlerService(
            settings=settings,
            session_factory=self.sessions,
            ai_provider=ai,
            changes=DailyPlanChanges(self.sessions, push),
        )
        service = ButlerRequestService(
            settings=settings,
            session_factory=self.sessions,
            butler=butler,
            push=push,
            speech=SpeechService(settings, self.sessions, voice, voice),
        )
        request_id = uuid.uuid4()
        exact = "  Add exercise.  "
        await service.accept_text(request_id=request_id, user_id=self.user_id, message=exact)
        with patch(
            "app.application.butler.history.ButlerHistoryWriter.save",
            side_effect=RuntimeError("crash after action commit"),
        ):
            await service.process(request_id)
        async with self.sessions() as session:
            failed = await session.get(ButlerRequestModel, request_id)
            self.assertEqual(failed.status, "failed")

        with patch.object(
            service._speech,
            "_store",
            AsyncMock(return_value=Path(self.directory.name) / "response.ogg"),
        ):
            await asyncio.gather(service.process(request_id), service.process(request_id))
            await asyncio.sleep(0.1)

        async with self.sessions() as session:
            request = await session.get(ButlerRequestModel, request_id)
            event_count = await session.scalar(select(func.count()).select_from(DailyEventModel))
            messages = list((await session.scalars(select(ConversationMessageModel))).all())
        self.assertEqual(request.status, "completed")
        self.assertEqual(request.user_message_text, exact)
        self.assertEqual(request.response_text, "Done. I added Exercise today.")
        self.assertEqual(request.audio_status, "ready")
        self.assertEqual(request.response_audio_mime_type, "audio/ogg")
        self.assertEqual(event_count, 1)
        self.assertEqual(len(messages), 2)
        self.assertEqual({item.role for item in messages}, {"user", "butler"})
        self.assertEqual(next(item.content for item in messages if item.role == "user"), exact)
        voice.synthesize.assert_awaited_once_with(
            text="Done. I added Exercise today.", request_id=request_id
        )
        sent_types = [call.args[1]["type"] for call in push_provider.send_data.await_args_list]
        self.assertIn("butler_request_handling", sent_types)
        self.assertIn("butler_request_completed", sent_types)

    async def test_response_audio_failure_keeps_completed_text_result(self):
        settings = Settings(
            jwt_secret="test-only-secret-32-characters-long",
            butler_audio_root=str(Path(self.directory.name) / "audio"),
        )
        push = PushService(self.sessions, AsyncMock())
        ai = AsyncMock()
        ai.interact.return_value = ButlerInteractionProposal(
            thought="The user asked for today's plan and the response answers it.",
            user_message_text="What is planned?",
            response_text="You have no events today.",
            decision={"intent": "query", "requested_action": "none"},
        )
        voice = AsyncMock()
        voice.synthesize.return_value = ButlerSpeech(
            audio=b"RIFF0000WAVEaudio", mime_type="audio/wav"
        )
        service = ButlerRequestService(
            settings=settings,
            session_factory=self.sessions,
            butler=ButlerService(
                settings=settings,
                session_factory=self.sessions,
                ai_provider=ai,
                changes=DailyPlanChanges(self.sessions, push),
            ),
            push=push,
            speech=SpeechService(settings, self.sessions, voice, voice),
        )
        request_id = uuid.uuid4()
        await service.accept_text(
            request_id=request_id, user_id=self.user_id, message="What is planned?"
        )
        with patch.object(
            service._speech,
            "_store",
            AsyncMock(side_effect=ValueError("encoder failed")),
        ):
            await service.process(request_id)
            await asyncio.sleep(0.1)

        result = await service.result(self.user_id, request_id)
        self.assertEqual(result.status, "completed")
        self.assertEqual(result.response_text, "You have no events today.")
        self.assertIsNone(result.response_audio_url)
        self.assertTrue(result.warnings)

    async def test_tts_failure_and_disabled_voice_complete_text_only(self):
        for enabled in (True, False):
            with self.subTest(enabled=enabled):
                settings = Settings(
                    jwt_secret="test-only-secret-32-characters-long",
                    butler_audio_root=str(Path(self.directory.name) / "audio"),
                    butler_voice_enabled=enabled,
                )
                push = PushService(self.sessions, AsyncMock())
                ai = AsyncMock()
                ai.interact.return_value = ButlerInteractionProposal(
                    thought="The user greeted the Butler.",
                    user_message_text="Hello",
                    response_text="Hello. How can I help?",
                    decision={"intent": "query", "requested_action": "none"},
                )
                voice = AsyncMock()
                voice.synthesize.side_effect = RuntimeError("TTS unavailable")
                service = ButlerRequestService(
                    settings=settings,
                    session_factory=self.sessions,
                    butler=ButlerService(
                        settings=settings,
                        session_factory=self.sessions,
                        ai_provider=ai,
                        changes=DailyPlanChanges(self.sessions, push),
                    ),
                    push=push,
                    speech=SpeechService(settings, self.sessions, voice, voice),
                )
                request_id = uuid.uuid4()
                await service.accept_text(
                    request_id=request_id, user_id=self.user_id, message="Hello"
                )
                await service.process(request_id)
                await asyncio.sleep(0.1)

                result = await service.result(self.user_id, request_id)
                self.assertEqual(result.status, "completed")
                self.assertEqual(result.response_text, "Hello. How can I help?")
                self.assertIsNone(result.response_audio_url)
                if enabled:
                    voice.synthesize.assert_awaited_once()
                    self.assertTrue(result.warnings)
                else:
                    voice.synthesize.assert_not_awaited()
                    self.assertFalse(result.warnings)

    async def test_audio_understanding_failure_fails_and_retains_input_for_recovery(self):
        settings = Settings(
            jwt_secret="test-only-secret-32-characters-long",
            butler_audio_root=str(Path(self.directory.name) / "audio"),
        )
        push = PushService(self.sessions, AsyncMock())
        ai = AsyncMock()
        ai.interact.side_effect = ButlerAIUnavailableError("Uploaded audio could not be decoded")
        voice = AsyncMock()
        service = ButlerRequestService(
            settings=settings,
            session_factory=self.sessions,
            butler=ButlerService(
                settings=settings,
                session_factory=self.sessions,
                ai_provider=ai,
                changes=DailyPlanChanges(self.sessions, push),
            ),
            push=push,
            speech=SpeechService(settings, self.sessions, voice, voice),
        )
        input_path = Path(self.directory.name) / "pending.ogg"
        input_path.write_bytes(b"OggS" + b"0" * 24 + b"OpusHead")
        request_id = uuid.uuid4()
        await service.accept_audio(
            request_id=request_id,
            user_id=self.user_id,
            interaction_mode="order",
            path=input_path,
            mime_type="audio/ogg",
        )

        await service.process(request_id)

        result = await service.result(self.user_id, request_id)
        self.assertEqual(result.status, "failed")
        self.assertTrue(input_path.is_file())
        async with self.sessions() as session:
            request = await session.get(ButlerRequestModel, request_id)
        self.assertEqual(request.input_audio_path, str(input_path))
        self.assertIsNotNone(request.input_audio_delete_after)
        voice.synthesize.assert_not_awaited()

    def cancellation_service(self):
        settings = Settings(
            jwt_secret="test-only-secret-32-characters-long",
            butler_reasoning_credit_cost=3,
        )
        ai, push, speech = AsyncMock(), AsyncMock(), AsyncMock()
        ai.interact.return_value = ButlerInteractionProposal(
            thought="Store an explicit user preference.",
            user_message_text="I like tea",
            response_text="I’ll remember that you like tea.",
            decision={
                "intent": "command",
                "requested_action": "remember_user_context",
                "context_type": "preference",
                "context_content": "I like tea",
            },
        )
        service = ButlerRequestService(
            settings=settings,
            session_factory=self.sessions,
            butler=ButlerService(
                settings=settings,
                session_factory=self.sessions,
                ai_provider=ai,
                changes=DailyPlanChanges(self.sessions, push),
            ),
            push=push,
            speech=speech,
        )
        return service, ai, push, speech

    async def user_credits(self):
        async with self.sessions() as session:
            user = await session.get_one(UserModel, self.user_id)
            return user.credits

    async def test_cancellation_tombstone_wins_delayed_accept_and_restart(self):
        service, ai, _, _ = self.cancellation_service()
        request_id = uuid.uuid4()
        first = await service.cancel(self.user_id, request_id)
        restarted, _, _, _ = self.cancellation_service()
        self.assertEqual(await restarted.cancel(self.user_id, request_id), first)
        other_user = uuid.uuid4()
        async with self.sessions() as session, session.begin():
            session.add(UserModel(id=other_user))
        self.assertIsNone(await restarted.cancel(other_user, request_id))
        with self.assertRaises(ButlerRequestConflict):
            await restarted.accept_text(
                request_id=request_id, user_id=other_user, message="Another owner"
            )
        accepted = await restarted.accept_text(
            request_id=request_id, user_id=self.user_id, message="Delayed text"
        )
        self.assertEqual(accepted.status, "cancelled")
        input_path = Path(self.directory.name) / "late.ogg"
        input_path.write_bytes(b"OggS")
        accepted = await restarted.accept_audio(
            request_id=request_id,
            user_id=self.user_id,
            interaction_mode="order",
            path=input_path,
            mime_type="audio/ogg",
        )
        self.assertEqual(accepted.status, "cancelled")
        self.assertEqual(await restarted.recover(), [])
        await restarted.process(request_id)
        self.assertEqual(await restarted.result(self.user_id, request_id), first)
        self.assertEqual(await self.user_credits(), 100)
        ai.interact.assert_not_awaited()

    async def test_cancel_endpoint_blocks_late_upload_and_discards_incoming_audio(self):
        from types import SimpleNamespace

        from fastapi import FastAPI
        from httpx import ASGITransport, AsyncClient

        with patch.dict("os.environ", {"JWT_SECRET": "test-only-secret-32-characters-long"}):
            from app.api import butler as butler_api

        service, ai, _, _ = self.cancellation_service()
        request_id = uuid.uuid4()
        audio_root = Path(self.directory.name) / "uploads"
        settings = service._settings.model_copy(update={"butler_audio_root": str(audio_root)})
        app = FastAPI()
        app.include_router(butler_api.router)
        app.dependency_overrides[butler_api.get_authenticated_user] = lambda: SimpleNamespace(
            id=self.user_id
        )
        app.dependency_overrides[butler_api.get_settings] = lambda: settings
        base = "/api/butler/requests"

        with patch.object(butler_api, "butler_request_service", return_value=service):
            async with AsyncClient(
                transport=ASGITransport(app=app), base_url="http://test"
            ) as http:
                cancelled = await http.post(f"{base}/{request_id}/cancel")
                self.assertEqual(cancelled.status_code, 200)
                self.assertEqual(cancelled.json()["status"], "cancelled")
                upload = await http.post(
                    f"{base}/audio",
                    data={"request_id": str(request_id), "interaction_mode": "order"},
                    files={"audio": ("input.ogg", b"OggS" + b"0" * 24 + b"OpusHead", "audio/ogg")},
                )
                self.assertEqual(upload.status_code, 202)
                self.assertEqual(upload.json()["status"], "cancelled")
                app.dependency_overrides[butler_api.get_authenticated_user] = lambda: (
                    SimpleNamespace(id=uuid.uuid4())
                )
                denied = await http.post(f"{base}/{request_id}/cancel")
                self.assertEqual(denied.status_code, 404)

        self.assertEqual(list((audio_root / "inputs").iterdir()), [])
        ai.interact.assert_not_awaited()

    async def test_accept_and_cancel_can_race_without_resurrecting_a_request(self):
        service, ai, _, _ = self.cancellation_service()
        for _ in range(5):
            request_id = uuid.uuid4()
            _, result = await asyncio.gather(
                service.accept_text(request_id=request_id, user_id=self.user_id, message="Tea"),
                service.cancel(self.user_id, request_id),
            )
            self.assertEqual(result.status, "cancelled")
            await service.process(request_id)
        self.assertEqual(await service.recover(), [])
        ai.interact.assert_not_awaited()

    async def test_cancel_during_context_load_does_not_charge_or_invoke_ai(self):
        service, ai, push, speech = self.cancellation_service()
        request_id = uuid.uuid4()
        input_path = Path(self.directory.name) / "active.ogg"
        input_path.write_bytes(b"OggS")
        await service.accept_audio(
            request_id=request_id,
            user_id=self.user_id,
            interaction_mode="order",
            path=input_path,
            mime_type="audio/ogg",
        )
        loading = asyncio.Event()

        async def load(*args):
            loading.set()
            await asyncio.Future()

        with patch("app.application.butler.context.ButlerContextLoader.load", side_effect=load):
            async with asyncio.timeout(5):
                async with asyncio.TaskGroup() as tasks:
                    tasks.create_task(service.process(request_id))
                    await loading.wait()
                    self.assertEqual(
                        (await service.cancel(self.user_id, request_id)).status, "cancelled"
                    )
        self.assertFalse(input_path.exists())
        self.assertEqual(service._processing, {})
        self.assertEqual(await self.user_credits(), 100)
        ai.interact.assert_not_awaited()
        speech.generate.assert_not_awaited()
        self.assertEqual(
            [call.args[1] for call in push.butler_request_state.await_args_list],
            ["butler_request_handling"],
        )

    async def test_cancel_running_reasoning_leaves_replacement_independent(self):
        service, ai, push, speech = self.cancellation_service()
        old, new = uuid.uuid4(), uuid.uuid4()
        reasoning = asyncio.Event()
        provider_cancelled = asyncio.Event()
        proposal = ai.interact.return_value

        async def interact(**kwargs):
            if kwargs["request_id"] == old:
                reasoning.set()
                try:
                    await asyncio.Future()
                finally:
                    provider_cancelled.set()
            return proposal

        ai.interact.side_effect = interact
        for request_id in (old, new):
            await service.accept_text(request_id=request_id, user_id=self.user_id, message="Tea")
        async with asyncio.timeout(5):
            async with asyncio.TaskGroup() as tasks:
                tasks.create_task(service.process(old))
                await reasoning.wait()
                tasks.create_task(service.process(new))
                self.assertEqual((await service.cancel(self.user_id, old)).status, "cancelled")
        self.assertTrue(provider_cancelled.is_set())
        self.assertEqual((await service.result(self.user_id, new)).status, "completed")
        self.assertEqual((await service.cancel(self.user_id, new)).status, "completed")
        self.assertEqual(await self.user_credits(), 94)
        async with self.sessions() as session:
            entries = await session.scalar(select(func.count()).select_from(UserContextEntryModel))
            self.assertEqual(entries, 1)
        self.assertNotIn(
            (self.user_id, "butler_request_completed", old),
            [call.args for call in push.butler_request_state.await_args_list],
        )
        speech.generate.assert_awaited_once_with("request", new)

    async def test_cancel_before_action_commit_rolls_back_even_in_another_service(self):
        from app.application.butler.idempotency import save_action_result

        service, _, push, speech = self.cancellation_service()
        other_process, _, _, _ = self.cancellation_service()
        request_id = uuid.uuid4()
        await service.accept_text(request_id=request_id, user_id=self.user_id, message="Tea")
        action_staged, resume = asyncio.Event(), asyncio.Event()

        async def commit_action(*args):
            action_staged.set()
            await resume.wait()
            await save_action_result(*args)

        with patch(
            "app.application.butler.actions.user_context.save_action_result",
            side_effect=commit_action,
        ):
            async with asyncio.timeout(5):
                async with asyncio.TaskGroup() as tasks:
                    tasks.create_task(service.process(request_id))
                    await action_staged.wait()
                    result = await other_process.cancel(self.user_id, request_id)
                    self.assertEqual(result.status, "cancelled")
                    self.assertEqual(result.changed_entities, [])
                    resume.set()

        async with self.sessions() as session:
            entries = await session.scalar(select(func.count()).select_from(UserContextEntryModel))
            self.assertEqual(entries, 0)
            history = await session.scalar(
                select(func.count()).select_from(ConversationMessageModel)
            )
            self.assertEqual(history, 0)
        speech.generate.assert_not_awaited()
        push.butler_request_state.assert_awaited_once_with(
            self.user_id, "butler_request_handling", request_id
        )

    async def test_cancel_after_action_commit_reports_changes_without_response_delivery(self):
        service, _, push, speech = self.cancellation_service()
        request_id = uuid.uuid4()
        await service.accept_text(request_id=request_id, user_id=self.user_id, message="Tea")
        history_started = asyncio.Event()

        async def before_history(*args):
            history_started.set()
            await asyncio.Future()

        with patch(
            "app.application.butler.history.ButlerHistoryWriter.save",
            side_effect=before_history,
        ):
            async with asyncio.timeout(5):
                async with asyncio.TaskGroup() as tasks:
                    tasks.create_task(service.process(request_id))
                    await history_started.wait()
                    result = await service.cancel(self.user_id, request_id)
        self.assertEqual(result.status, "cancelled")
        self.assertEqual([entity.type for entity in result.changed_entities], ["user_context"])
        self.assertEqual(await service.cancel(self.user_id, request_id), result)
        self.assertIsNone(result.response_text)
        async with self.sessions() as session:
            entry = await session.get_one(UserContextEntryModel, result.changed_entities[0].id)
            self.assertEqual(entry.content, "I like tea")
        speech.generate.assert_not_awaited()
        push.butler_request_state.assert_awaited_once_with(
            self.user_id, "butler_request_handling", request_id
        )

    def test_response_retention_defaults_to_one_day_and_is_configurable(self):
        default = Settings(jwt_secret="test-only-secret-32-characters-long")
        override = Settings(
            jwt_secret="test-only-secret-32-characters-long",
            butler_response_audio_retention_days=3,
        )
        self.assertEqual(default.butler_response_audio_retention_days, 1)
        self.assertEqual(override.butler_response_audio_retention_days, 3)


if __name__ == "__main__":
    unittest.main()
