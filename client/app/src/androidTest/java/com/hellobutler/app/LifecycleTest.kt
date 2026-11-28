package com.hellobutler.app

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hellobutler.app.auth.AuthRepository
import com.hellobutler.app.auth.SecureSessionStore
import com.hellobutler.app.data.local.ButlerDatabase
import com.hellobutler.app.data.local.ButlerRequestEntity
import com.hellobutler.app.data.local.ConversationMessageEntity
import com.hellobutler.app.data.local.DailyEventEntity
import com.hellobutler.app.data.remote.*
import com.hellobutler.app.data.repository.UserSettingsRepository
import com.hellobutler.app.data.repository.ButlerRepository
import com.hellobutler.app.data.repository.DailyEventRepository
import com.hellobutler.app.execution.DailyEventScheduler
import com.hellobutler.app.ui.main.CaptureMode
import com.hellobutler.app.ui.main.MainViewModel
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.*
import com.hellobutler.app.execution.audio.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okhttp3.MultipartBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response

@RunWith(AndroidJUnit4::class)
class LifecycleTest {
    private lateinit var context: Context
    private lateinit var database: ButlerDatabase
    private lateinit var store: SecureSessionStore
    private lateinit var auth: AuthRepository
    private lateinit var events: DailyEventRepository
    private lateinit var settings: UserSettingsRepository
    private val settingsApi = FakeUserSettingsApi()
    private val today = LocalDate.now().toString()

    @Before
    fun setup() = runBlocking {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        store = SecureSessionStore(context).also { it.clear() }
        database = Room.inMemoryDatabaseBuilder(context, ButlerDatabase::class.java).build()
        auth = AuthRepository(FakeAuth(), store, {}, {})
        auth.login("test@example.test", "password")
        settings = UserSettingsRepository(settingsApi, auth, database.savedContextDao())
        events = DailyEventRepository(context, database, UnusedSync(), UnusedPlanning(), auth, DailyEventScheduler(context), Json, enqueueSync = {})
    }

    @After fun cleanup() { database.close(); store.clear() }

    @Test
    fun typedTextIsPersistedExactlyAndAcceptedAsynchronously() = runBlocking {
        val submitted = mutableListOf<String>()
        val api = object : EmptyButlerApi() {
            override suspend fun text(authorization: String, request: ButlerTextRequestDto): Response<ButlerAcceptedDto> {
                submitted += request.message
                return Response.success(202, ButlerAcceptedDto(request.requestId, "accepted"))
            }
        }
        val repository = ButlerRepository(context, database, api, auth, events, settings)
        val exact = "  Move my meeting to 4 PM.  "
        val requestId = repository.queueText(exact)
        assertEquals(exact, database.butlerConversationDao().message(requestId, "user")?.text)
        repository.upload(requestId)
        assertEquals(listOf(exact), submitted)
        assertEquals("sent", database.butlerConversationDao().request(requestId)?.status)
    }

    @Test
    fun duplicateCompletedFetchUpsertsOneCanonicalPair() = runBlocking {
        val api = object : EmptyButlerApi() {
            override suspend fun result(authorization: String, id: String): Response<ButlerResultDto> = Response.success(
                ButlerResultDto(requestId = id, status = "completed", inputSource = "text", interactionMode = "talk",
                    createdAt = "2026-09-12T11:59:00Z", userMessageText = "Hello", responseText = "Got it.", completedAt = "2026-09-12T12:00:00Z")
            )
        }
        val repository = ButlerRepository(context, database, api, auth, events, settings)
        val requestId = repository.queueText("Hello")
        assertTrue(repository.reconcile(requestId)); assertTrue(repository.reconcile(requestId))
        assertEquals("Hello", database.butlerConversationDao().message(requestId, "user")?.text)
        assertEquals("Got it.", database.butlerConversationDao().message(requestId, "butler")?.text)
    }

    @Test
    fun changedContextReconcilesEvenWhileTtsIsPendingOrUnavailable() = runBlocking {
        settingsApi.items = listOf(SavedContextDto("preference-1", "Beach on days off", true, 1))
        for (audioStatus in listOf("pending", "unavailable")) {
            val api = object : EmptyButlerApi() {
                override suspend fun result(authorization: String, requestId: String) = Response.success(
                    ButlerResultDto(requestId = requestId, status = "completed", inputSource = "text", interactionMode = "talk",
                        createdAt = "2026-09-30T00:00:00Z", userMessageText = "I love the beach", responseText = "Remembered.",
                        audioStatus = audioStatus, changedEntities = listOf(ChangedEntityDto("user_context", "preference-1")))
                )
            }
            val repository = ButlerRepository(context, database, api, auth, events, settings)
            val id = repository.queueText("I love the beach")
            repository.reconcile(id)
            assertEquals("Remembered.", database.butlerConversationDao().message(id, "butler")?.text)
            assertEquals("preference-1", settings.observeContext().first().single().id)
        }
    }

    @Test
    fun audioRequestMovesRecordingIntoDurableQueue() = runBlocking {
        val recording = File(context.cacheDir, "test-recording.ogg").apply { writeBytes("OggS".encodeToByteArray() + ByteArray(24) + "OpusHead".encodeToByteArray()) }
        val repository = ButlerRepository(context, database, EmptyButlerApi(), auth, events, settings)
        val requestId = repository.queueAudio("order", recording)
        val request = database.butlerConversationDao().request(requestId)
        assertNotNull(request); assertTrue(File(request!!.localAudioPath!!).isFile); assertFalse(recording.exists())
    }

    @Test
    fun cancelledAndInvalidVoiceLeaveOutstandingInteractionAlone() = runBlocking {
        val submitted = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val repository = ButlerRepository(
            context, database, EmptyButlerApi(), auth, events, settings,
            enqueueUpload = { submitted.add(it) }, cancelWork = { cancelled.add(it) }, enqueueCancellation = {},
        )
        val requestId = repository.queueText("Keep processing")
        val invalid = File(context.cacheDir, "invalid-capture.ogg").apply { writeText("invalid") }
        val discarded = File(context.cacheDir, "cancelled-capture.ogg").apply {
            writeBytes("OggS".encodeToByteArray() + ByteArray(24) + "OpusHead".encodeToByteArray())
        }
        try {
            assertTrue(runCatching { repository.queueAudio("talk", invalid) }.isFailure)
            withContext(Dispatchers.Main) {
                val viewModel = MainViewModel(repository, events)
                viewModel.beginRecording(CaptureMode.TALK)
                viewModel.cancelRecording()
                viewModel.finishRecording(discarded)
                assertFalse(viewModel.state.value.recording)
                assertNull(viewModel.state.value.captureMode)
                viewModel.viewModelScope.cancel()
            }
            assertFalse(discarded.exists())
            assertEquals(listOf(requestId), submitted)
            assertTrue(cancelled.isEmpty())
            assertEquals("sending", database.butlerConversationDao().request(requestId)?.status)
        } finally {
            invalid.delete()
            discarded.delete()
        }
    }

    @Test
    fun latestInteractionCancelsWorkAndDropsAnAlreadyReturningResult() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val releaseResult = CompletableDeferred<Unit>()
        val uploaded = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val api = object : EmptyButlerApi() {
            override suspend fun result(authorization: String, requestId: String): Response<ButlerResultDto> {
                entered.complete(Unit)
                releaseResult.await()
                return Response.success(ButlerResultDto(
                    requestId, "completed", "text", "talk", java.time.Instant.now().toString(),
                    responseText = "Late response", audioStatus = "pending",
                ))
            }
        }
        val repository = ButlerRepository(
            context, database, api, auth, events, settings,
            enqueueUpload = { uploaded.add(it) }, cancelWork = { cancelled.add(it) }, enqueueCancellation = {},
        )
        val first = repository.queueText("First")
        var audioStarts = 0
        val fetch = async { repository.reconcile(first) { audioStarts++ } }
        try {
            withTimeout(5_000) { entered.await() }
            val second = repository.queueText("Second")
            assertEquals(listOf(first, second), uploaded)
            assertEquals(listOf(first), cancelled)
            releaseResult.complete(Unit)
            assertTrue(fetch.await())
            with(database.butlerConversationDao()) {
                assertEquals("cancellation_pending", request(first)?.status)
                assertNull(message(first, "butler"))
                assertEquals("sending", request(second)?.status)
            }
            repository.forCurrentResponse(first) { audioStarts++ }
            assertEquals(0, audioStarts)
        } finally {
            fetch.cancelAndJoin()
        }
    }

    @Test
    fun latestInteractionCancelsAnExpeditedPushFetch() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val api = object : EmptyButlerApi() {
            override suspend fun result(authorization: String, requestId: String): Response<ButlerResultDto> {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val repository = ButlerRepository(
            context, database, api, auth, events, settings, enqueueUpload = {}, cancelWork = {}, enqueueCancellation = {},
        )
        val first = repository.queueText("First")
        val fetch = launch { repository.reconcileFromPush(first) { error("Outdated automatic playback") } }
        try {
            withTimeout(5_000) { started.await() }
            repository.queueText("Second")
            withTimeout(5_000) { fetch.join() }
            assertTrue(fetch.isCancelled)
        } finally {
            fetch.cancelAndJoin()
        }
    }

    @Test
    fun offlineCancellationIsRetriedByIdAndNeverRestartsTheOldUpload() = runBlocking {
        val queuedUploads = mutableListOf<String>()
        val queuedCancellations = mutableListOf<String>()
        val calls = mutableListOf<String>()
        var online = false
        val api = object : EmptyButlerApi() {
            override suspend fun cancel(authorization: String, requestId: String): Response<ButlerResultDto> {
                calls.add(requestId)
                if (!online) throw java.io.IOException("offline")
                return Response.success(ButlerResultDto(
                    requestId, "cancelled", "text", "talk", java.time.Instant.now().toString(),
                    changedEntities = listOf(ChangedEntityDto("user_context", "preference-1")),
                ))
            }
        }
        fun repository() = ButlerRepository(
            context, database, api, auth, events, settings,
            enqueueUpload = { queuedUploads.add(it) },
            cancelWork = {},
            enqueueCancellation = { queuedCancellations.add(it) },
        )
        val original = repository()
        val first = original.queueText("First")
        val second = original.queueText("Second")
        assertEquals(listOf(first, second), queuedUploads)
        assertEquals(listOf(first), queuedCancellations)
        assertTrue(runCatching { original.deliverCancellation(first) }.isFailure)
        assertEquals(listOf(first), database.butlerConversationDao().pendingCancellations())

        queuedUploads.clear()
        queuedCancellations.clear()
        val restarted = repository()
        restarted.recover()
        assertEquals(listOf(second), queuedUploads)
        assertEquals(listOf(first), queuedCancellations)
        restarted.upload(first) // The fake API would fail if the superseded ID reached upload.
        online = true
        settingsApi.items = listOf(SavedContextDto("preference-1", "Committed before cancel", true, 1))
        restarted.deliverCancellation(first)
        restarted.deliverCancellation(first)
        assertEquals(listOf(first, first), calls)
        assertEquals("superseded", database.butlerConversationDao().request(first)?.status)
        assertTrue(database.butlerConversationDao().pendingCancellations().isEmpty())
        assertNull(database.butlerConversationDao().message(first, "butler"))
        assertEquals("preference-1", settings.observeContext().first().single().id)
    }

    @Test
    fun completedHistoryIsNotSentForBackendCancellation() = runBlocking {
        val cancellations = mutableListOf<String>()
        val repository = ButlerRepository(
            context, database, EmptyButlerApi(), auth, events, settings,
            enqueueUpload = {}, cancelWork = {}, enqueueCancellation = { cancellations.add(it) },
        )
        val previous = repository.queueText("Finished")
        database.butlerConversationDao().updateRequest(previous, "completed", null, null)
        repository.queueText("Next")
        assertTrue(cancellations.isEmpty())
        assertEquals("superseded", database.butlerConversationDao().request(previous)?.status)
    }

    @Test
    fun liveSoundSettingsGateAutomaticSpeechWhenAudioBecomesReady() = runBlocking {
        val voice = SoundVoiceSettings(context)
        val original = voice.state.value
        val entered = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val now = java.time.Instant.now().toString()
        val id = java.util.UUID.randomUUID().toString()
        val executionId = "response:$id"
        val journal = AudioWorkflowStore(context)
        val scheduler = AudioWorkflowScheduler(context, journal)
        val api = object : EmptyButlerApi() {
            override suspend fun result(authorization: String, requestId: String): Response<ButlerResultDto> {
                entered.complete(Unit)
                ready.await()
                return Response.success(ButlerResultDto(
                    requestId, "completed", "text", "talk", now, audioStatus = "ready",
                    responseAudioUrl = "/audio", responseAudioMimeType = "audio/wav",
                ))
            }
            override suspend fun responseAudio(authorization: String, requestId: String) =
                Response.success("RIFF0000WAVE0000".encodeToByteArray().toResponseBody("audio/wav".toMediaType()))
        }
        val repository = ButlerRepository(context, database, api, auth, events, settings)
        database.butlerConversationDao().upsertRequest(ButlerRequestEntity(id, "text", "talk", "Hello", null, "completed", now))
        database.butlerConversationDao().upsertMessage(ConversationMessageEntity(
            "$id:butler", id, "butler", "Hello", now, "completed", "text", audioCacheState = "pending",
        ))
        val preparer = AudioExecutionPreparer(
            database, events, repository, journal, scheduler, voice,
            showDeferred = {}, dismissDeferred = {}, reserveActiveId = {},
        )
        try {
            voice.toggle("responses", false)
            voice.toggle("reminders", true)
            assertFalse(voice.state.value.allows(AudioWorkflow.BUTLER_RESPONSE))
            assertTrue(voice.state.value.allows(AudioWorkflow.REMINDER))
            assertTrue(SoundVoiceSettings(context).state.value.reminders)
            assertNull(preparer.prepare(id, null, true, false, "manual"))
            voice.toggle("responses", true)
            val preparing = async { preparer.prepare(id, null, true, false, "manual") }
            try {
                withTimeout(5_000) { entered.await() }
                ready.complete(Unit)
                val execution = withTimeout(5_000) { preparing.await() }
                assertNotNull(execution)
                assertEquals("ready", journal.get(executionId)?.status)
                assertTrue(File(execution!!.speechPath).isFile)
            } finally {
                preparing.cancelAndJoin()
            }
            voice.toggle("responses", false)
            voice.toggle("reminders", false)
            assertFalse(voice.state.value.allows(AudioWorkflow.REMINDER))
            assertNull(preparer.prepare(id, null, true, false, "manual"))
            assertEquals("Hello", database.butlerConversationDao().message(id, "butler")?.text)
        } finally {
            journal.get(executionId)?.speechPath?.let { File(it).delete() }
            scheduler.cancel(executionId)
            voice.toggle("responses", original.responses)
            voice.toggle("reminders", original.reminders)
        }
    }

    @Test
    fun directEventEditRemainsLocalFirst() = runBlocking {
        val event = local(); events.update(event)
        assertEquals("19:00", database.dailyEventDao().get(event.id)?.startTime)
        assertEquals(1, database.pendingSyncOperationDao().next().size)
    }

    @Test
    fun proactivePlaybackClaimRejectsSkippedAndDeduplicates() = runBlocking {
        val event = local().copy(speakAloud = true, content = "Prepared speech", status = "skipped", syncedFromServer = true)
        database.dailyEventDao().upsert(event)
        assertEquals(0, database.dailyEventDao().claimPlayback(event.id, "now", today, "19:00", event.content!!, 0))
        database.dailyEventDao().upsert(event.copy(status = "planned"))
        assertEquals(1, database.dailyEventDao().claimPlayback(event.id, "now", today, "19:00", event.content!!, 0))
        assertEquals(0, database.dailyEventDao().claimPlayback(event.id, "now", today, "19:00", event.content!!, 0))
    }

    /** Automatic preparation reserves its identity before I/O and cannot duplicate or complete cancelled work. */
    @Test fun automaticResponseReservationPrecedesDownloadAndSurvivesCancellation() = runBlocking {
        val id = "reservation-${java.util.UUID.randomUUID()}"
        val executionId = "response:$id"
        val now = java.time.Instant.now().toString()
        val journal = AudioWorkflowStore(context)
        val workflows = AudioWorkflowScheduler(context, journal)
        val voice = SoundVoiceSettings(context)
        val responsesEnabled = voice.state.value.responses
        val entered = CompletableDeferred<Unit>()
        var reserved: String? = null
        var calls = 0
        val api = object : EmptyButlerApi() {
            override suspend fun result(authorization: String, requestId: String): Response<ButlerResultDto> {
                calls++
                assertEquals(executionId, reserved)
                assertEquals("preparing", journal.get(executionId)!!.status)
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        database.butlerConversationDao().upsertRequest(com.hellobutler.app.data.local.ButlerRequestEntity(
            id, "text", "talk", "Hello", null, "completed", now,
        ))
        database.butlerConversationDao().upsertMessage(com.hellobutler.app.data.local.ConversationMessageEntity(
            "$id:butler", id, "butler", "Hello", now, "completed", "text", audioCacheState = "pending",
        ))
        val preparer = AudioExecutionPreparer(
            database, events, ButlerRepository(context, database, api, auth, events, settings),
            journal, workflows, voice, showDeferred = {}, dismissDeferred = {}, reserveActiveId = { reserved = it },
        )
        voice.toggle("responses", true)
        try {
            coroutineScope {
                val first = async { preparer.prepare(id, null, true, false, "manual") }
                try {
                    withTimeout(5_000) { entered.await() }
                    assertNull(preparer.prepare(id, null, true, false, "other"))
                } finally { first.cancelAndJoin() }
                assertTrue(first.isCancelled)
            }
            assertEquals(1, calls)
            // Final cancellation belongs to the service, not the extracted preparer.
            assertEquals("preparing", journal.get(executionId)!!.status)
        } finally {
            workflows.cancel(executionId)
            voice.toggle("responses", responsesEnabled)
        }
    }

    private fun local() = DailyEventEntity("event", "plan", today, "Exercise", null, "exercise", "planned", "19:00", null, null, "exact", null, null, false, 0, 0, "user", false, null)

    private open class EmptyButlerApi : ButlerApi {
        override suspend fun recent(authorization: String): Response<List<ButlerResultDto>> = Response.success(emptyList())
        override suspend fun text(authorization: String, request: ButlerTextRequestDto): Response<ButlerAcceptedDto> = error("unused")
        override suspend fun audio(authorization: String, requestId: RequestBody, interactionMode: RequestBody, audio: MultipartBody.Part): Response<ButlerAcceptedDto> = error("unused")
        override suspend fun result(authorization: String, requestId: String): Response<ButlerResultDto> = error("unused")
        override suspend fun cancel(authorization: String, requestId: String): Response<ButlerResultDto> = error("unused")
        override suspend fun responseAudio(authorization: String, requestId: String): Response<ResponseBody> = error("unused")
    }

    private class FakeAuth : AuthApi {
        private fun tokens() = Response.success(AuthTokensDto("access", "refresh", "bearer", 900))
        override suspend fun login(request: EmailAuthRequest) = tokens()
        override suspend fun register(request: EmailAuthRequest) = tokens()
        override suspend fun google(request: GoogleAuthRequest) = tokens()
        override suspend fun refresh(request: RefreshRequest) = tokens()
        override suspend fun logout(request: LogoutRequest): Response<Unit> = Response.success(Unit)
    }
    private class UnusedSync : SyncApi {
        override suspend fun prepareEventSpeech(authorization: String, eventId: String, version: Int): Response<EventSpeechPreparationDto> = error("unused")
        override suspend fun syncEvents(
            authorization: String,
            request: SyncBatchRequestDto
        ): Response<SyncBatchResultDto> = error("unused")

        override suspend fun dailyPlan(
            authorization: String,
            date: String
        ): Response<DailyPlanSnapshotDto> = error("unused")

        override suspend fun mutateUpcomingEvent(
            authorization: String,
            contextId: String,
            mutation: UpcomingEventMutationDto
        ): Response<UpcomingMutationResultDto> = error("unused")

        override suspend fun eventAudio(
            authorization: String,
            eventId: String,
            version: Int
        ): Response<ResponseBody> = error("unused")
    }
    private class UnusedPlanning : PlanningApi {
        override suspend fun prepare(authorization: String, request: PrepareDayRequestDto): Response<ResponseBody> = error("unused")
        override suspend fun prepareEvening(authorization: String, request: EveningPrepareRequestDto): Response<EveningPreparationResultDto> = error("unused")
    }
}
