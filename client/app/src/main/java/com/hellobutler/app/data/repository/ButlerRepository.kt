package com.hellobutler.app.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.room.withTransaction
import com.hellobutler.app.auth.ApiException
import com.hellobutler.app.auth.AuthRepository
import com.hellobutler.app.data.local.ButlerDatabase
import com.hellobutler.app.data.local.ButlerRequestEntity
import com.hellobutler.app.data.local.ConversationMessageEntity
import com.hellobutler.app.data.remote.ButlerApi
import com.hellobutler.app.data.remote.ButlerResultDto
import com.hellobutler.app.data.remote.ButlerTextRequestDto
import com.hellobutler.app.execution.ButlerAudioPlaybackService
import com.hellobutler.app.execution.ButlerPlayback
import com.hellobutler.app.sync.cancelButlerWork
import com.hellobutler.app.sync.ButlerAudioWorker
import com.hellobutler.app.sync.ButlerCancellationWorker
import com.hellobutler.app.sync.ButlerNotification
import com.hellobutler.app.sync.ButlerRequestWorker
import com.hellobutler.app.sync.ButlerResultWorker
import com.hellobutler.app.speech.isOggOpusContainer
import java.io.IOException
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response

/** Owns local Butler requests, canonical response delivery, and downloaded speech. */
class ButlerRepository(
    private val context: Context,
    private val database: ButlerDatabase,
    private val api: ButlerApi,
    private val auth: AuthRepository,
    private val events: DailyEventRepository,
    private val settings: UserSettingsRepository,
    private val enqueueUpload: (String) -> Unit = { ButlerRequestWorker.enqueue(context, it) },
    private val cancelWork: (String) -> Unit = { cancelButlerWork(context, it) },
    private val enqueueCancellation: (String) -> Unit = { ButlerCancellationWorker.enqueue(context, it) },
) {
    private val dao = database.butlerConversationDao()
    private val submissionLock = Mutex()
    private val pushReconciliations = ConcurrentHashMap<String, Job>()
    private val audioLocks = ConcurrentHashMap<String, Mutex>()

    fun observeMessages(): Flow<List<ConversationMessageEntity>> = dao.observeMessages()
    fun observeLatestResponse(): Flow<ConversationMessageEntity?> = dao.observeLatestResponse()

    companion object {
        private const val TAG = "ButlerRepository"
    }

    /** Accepts a valid text interaction and supersedes outstanding work on this device. */
    suspend fun queueText(message: String): String {
        require(message.isNotBlank())
        val request = ButlerRequestEntity(
            UUID.randomUUID().toString(), "text", "talk", message, null, "sending", Instant.now().toString(),
        )
        return submit(request, message)
    }

    /** Takes ownership of a validated Opus recording before accepting it as the latest interaction. */
    suspend fun queueAudio(mode: String, recording: File): String {
        require(mode == "order" || mode == "talk")
        require(recording.isOggOpusContainer()) { "Voice recording is not valid Ogg/Opus" }
        val requestId = UUID.randomUUID().toString()
        val durable = File(File(context.filesDir, "butler_pending").apply { mkdirs() }, "$requestId.ogg")
        try {
            if (!recording.renameTo(durable)) {
                recording.copyTo(durable, overwrite = true)
                recording.delete()
            }
            return submit(
                ButlerRequestEntity(
                    requestId, "audio", mode, null, durable.absolutePath, "sending", Instant.now().toString(),
                ),
                "Voice message",
            )
        } finally {
            // A cancellation or failed transaction before acceptance leaves no durable file owner.
            withContext(NonCancellable) { if (dao.request(requestId) == null) durable.delete() }
        }
    }

    /** Atomically retires previous requests, then starts upload and cancels their local effects. */
    private suspend fun submit(request: ButlerRequestEntity, text: String): String = submissionLock.withLock {
        withContext(NonCancellable) {
            // 1. Commit the replacement and its cancellation markers together.
            val retired = database.withTransaction {
                val previous = dao.requestsToSupersede(
                    Instant.now().minusSeconds(600).toString(), ButlerPlayback.state.value.requestId,
                )
                dao.supersedeCompletedRequests()
                for (old in previous) {
                    val status = if (old.status == "completed") "superseded" else "cancellation_pending"
                    dao.upsertRequest(old.copy(status = status, localAudioPath = null, lastError = null))
                    if (old.status != "completed") dao.updateDelivery(old.requestId, "superseded")
                }
                dao.upsertRequest(request)
                dao.upsertMessage(ConversationMessageEntity(
                    "${request.requestId}:user", request.requestId, "user", text,
                    request.createdAt, "sending", request.inputSource,
                ))
                previous
            }
            // 2. Dispatch cancellation and replacement upload as independent work.
            for (old in retired) {
                pushReconciliations.remove(old.requestId)?.cancel()
                cancelWork(old.requestId)
                if (old.status != "completed") enqueueCancellation(old.requestId)
            }
            enqueueUpload(request.requestId)
            for (old in retired) {
                old.localAudioPath?.let { File(it).delete() }
                ButlerNotification.dismiss(context, old.requestId)
                ButlerAudioPlaybackService.cancelAutomaticResponse(context, old.requestId)
            }
            request.requestId
        }
    }

    /** Automatic speech belongs to a completed local interaction that has not been superseded. */
    suspend fun isCurrentResponse(requestId: String): Boolean = dao.isCompleted(requestId)

    /** Registers an automatic audio effect while keeping admission atomic with supersession. */
    suspend fun forCurrentResponse(requestId: String, play: () -> Unit) {
        submissionLock.withLock {
            if (isCurrentResponse(requestId)) play()
        }
    }

    /** Tracks the expedited completion fetch so a replacement can cancel it as well as durable work. */
    suspend fun reconcileFromPush(requestId: String, onAudioPending: () -> Unit): Boolean {
        val job = currentCoroutineContext().job
        if (pushReconciliations.putIfAbsent(requestId, job) != null) return true
        return try {
            reconcile(requestId, onAudioPending)
        } finally {
            pushReconciliations.remove(requestId, job)
        }
    }

    /** Delivers one saved cancellation and synchronizes changes that already committed. */
    suspend fun deliverCancellation(requestId: String) {
        if (dao.request(requestId)?.status != "cancellation_pending") return
        val result = authorized { token -> api.cancel(token, requestId) }
        check(result.requestId == requestId && result.status in setOf("cancelled", "completed"))
        synchronizeChanges(result)
        dao.acknowledgeCancellation(requestId)
    }

    suspend fun upload(requestId: String) {
        val request = dao.request(requestId) ?: return
        if (request.status !in setOf("sending", "failed")) return
        events.flushPending()
        try {
            if (dao.request(requestId)?.status !in setOf("sending", "failed")) return
            val accepted = if (request.inputSource == "audio") {
                val file = request.localAudioPath?.let(::File)?.takeIf(File::isFile)
                    ?: throw ApiException("Voice recording is unavailable")
                authorized { token ->
                    api.audio(
                        token,
                        requestId.toRequestBody("text/plain".toMediaType()),
                        request.interactionMode.toRequestBody("text/plain".toMediaType()),
                        MultipartBody.Part.createFormData("audio", file.name, file.asRequestBody("audio/ogg".toMediaType())),
                    )
                }
            } else {
                authorized { token -> api.text(token, ButlerTextRequestDto(requestId, request.submittedText.orEmpty())) }
            }
            submissionLock.withLock {
                val current = dao.request(requestId)
                if (current?.status !in setOf("sending", "failed")) return
                if (accepted.status == "cancelled") {
                    dao.upsertRequest(request.copy(status = "superseded", localAudioPath = null))
                    dao.updateDelivery(requestId, "superseded")
                    request.localAudioPath?.let { File(it).delete() }
                    return
                }
                dao.updateRequest(requestId, "sent", Instant.now().toString(), null)
                dao.updateDelivery(requestId, "sent")
                ButlerResultWorker.enqueue(context, accepted.requestId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            submissionLock.withLock {
                if (dao.request(requestId)?.status !in setOf("sending", "failed")) return
                dao.updateRequest(requestId, "failed", null, error.message)
                dao.updateDelivery(requestId, "failed")
                throw error
            }
        }
    }

    /** Applies a result only while its request is current, even if cancellation lost the HTTP race. */
    suspend fun reconcile(requestId: String, onAudioPending: (() -> Unit)? = null): Boolean {
        val request = dao.request(requestId) ?: return true
        if (request.status in setOf("superseded", "cancellation_pending", "history")) return true
        val result = authorized { token -> api.result(token, requestId) }
        submissionLock.withLock {
            val current = dao.request(requestId) ?: return true
            if (current.status in setOf("superseded", "cancellation_pending", "history")) return true
            if (current.status != "completed") {
                if (result.status == "cancelled") {
                    dao.upsertRequest(current.copy(status = "superseded", localAudioPath = null))
                    dao.updateDelivery(requestId, "superseded")
                    current.localAudioPath?.let { File(it).delete() }
                    return@withLock
                }
                if (result.status in setOf("accepted", "processing")) {
                    dao.updateRequest(requestId, result.status, current.acceptedAt, null)
                    dao.updateDelivery(requestId, "sent")
                    return false
                }
                if (result.status == "failed") {
                    dao.updateRequest(requestId, "failed", current.acceptedAt, result.failureReason)
                    dao.updateDelivery(requestId, "failed")
                    return true
                }
                persistCompleted(current, result)
                current.localAudioPath?.let { File(it).delete() }
                result.warnings.forEach { warning ->
                    Log.w(TAG, "Butler request warning request_id=$requestId warning=$warning")
                }
                ButlerNotification.showCompleted(context, result)
            }
            if (result.audioStatus in setOf("pending", "processing", "ready")) {
                onAudioPending?.invoke()
                ButlerAudioWorker.enqueue(context, requestId)
            }
        }
        synchronizeChanges(result)
        return true
    }

    private suspend fun persistCompleted(request: ButlerRequestEntity, result: ButlerResultDto) {
        val completedAt = result.completedAt ?: Instant.now().toString()
        database.withTransaction {
            val existingUser = dao.message(request.requestId, "user")
            val existingButler = dao.message(request.requestId, "butler")
            dao.upsertMessage(
                ConversationMessageEntity(
                    id = "${request.requestId}:user", requestId = request.requestId, role = "user",
                    text = if (request.inputSource == "audio") result.userMessageText ?: "Voice message" else request.submittedText.orEmpty(),
                    createdAt = existingUser?.createdAt ?: request.createdAt, deliveryState = "completed", inputSource = request.inputSource,
                )
            )
            dao.upsertMessage(
                ConversationMessageEntity(
                    id = "${request.requestId}:butler", requestId = request.requestId, role = "butler",
                    text = result.responseText.orEmpty(), createdAt = completedAt, deliveryState = "completed", inputSource = request.inputSource,
                    responseAudioUrl = result.responseAudioUrl ?: existingButler?.responseAudioUrl?.takeIf {
                        existingButler?.localAudioPath?.let(::File)?.isFile == true
                    },
                    responseAudioMimeType = result.responseAudioMimeType ?: existingButler?.responseAudioMimeType,
                    responseAudioDurationMs = result.responseAudioDurationMs,
                    audioCacheState = when {
                        existingButler?.localAudioPath?.let(::File)?.isFile == true -> "cached"
                        result.audioStatus in setOf("pending", "processing") -> "pending"
                        result.responseAudioUrl != null -> "pending"
                        else -> "unavailable"
                    },
                    localAudioPath = existingButler?.localAudioPath?.takeIf { File(it).isFile },
                )
            )
            dao.upsertRequest(request.copy(status = if (request.status == "history") "history" else "completed", localAudioPath = null, lastError = null))
        }
    }

    suspend fun ensureAudio(requestId: String): File? = audioLocks.getOrPut(requestId) { Mutex() }.withLock {
        var message = dao.message(requestId, "butler") ?: return@withLock null
        message.localAudioPath?.let(::File)?.takeIf { it.isFile && it.hasExpectedSignature(it.extension.lowercase()) }
            ?.let { return@withLock it }
        if (message.responseAudioUrl == null && message.audioCacheState == "pending") {
            val result = authorized { token -> api.result(token, requestId) }
            if (result.audioStatus == "unavailable") {
                dao.updateAudio(requestId, "unavailable", null)
                return@withLock null
            }
            if (result.responseAudioUrl == null) return@withLock null
            dao.upsertMessage(message.copy(responseAudioUrl = result.responseAudioUrl,
                responseAudioMimeType = result.responseAudioMimeType, audioCacheState = "pending"))
            message = dao.message(requestId, "butler") ?: return@withLock null
        }
        if (message.responseAudioUrl == null) return@withLock null
        val expectedExtension = responseAudioExtension(message.responseAudioMimeType)
        message.localAudioPath?.let(::File)?.takeIf(File::isFile)?.let { cached ->
            if (cached.extension.equals(expectedExtension, ignoreCase = true) && cached.hasExpectedSignature(expectedExtension)) {
                return@withLock cached
            }
            cached.delete()
            dao.updateAudio(requestId, "pending", null)
        }
        dao.updateAudio(requestId, "downloading", null)
        var temporary: File? = null
        try {
            val body = authorized { token -> api.responseAudio(token, requestId) }
            val responseMimeType = body.contentType()?.let { "${it.type}/${it.subtype}" }
                ?: message.responseAudioMimeType
            val extension = responseAudioExtension(responseMimeType)
            val directory = File(context.filesDir, "butler_audio").apply { mkdirs() }
            directory.listFiles { file -> file.name.startsWith("$requestId.") }?.forEach(File::delete)
            val downloaded = File(directory, "$requestId.$extension.part")
            temporary = downloaded
            val target = File(directory, "$requestId.$extension")
            body.byteStream().use { input -> downloaded.outputStream().use { output -> input.copyTo(output) } }
            if (!downloaded.hasExpectedSignature(extension)) {
                throw IOException("Butler returned invalid $responseMimeType audio")
            }
            if (!downloaded.renameTo(target)) {
                downloaded.copyTo(target, overwrite = true)
                downloaded.delete()
            }
            dao.updateAudio(requestId, "cached", target.absolutePath)
            val metadata = MediaMetadataRetriever()
            runCatching {
                metadata.setDataSource(target.absolutePath)
                metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull()
                    ?.let { dao.updateAudioDuration(requestId, it) }
            }
            metadata.release()
            target
        } catch (cancelled: CancellationException) {
            temporary?.delete()
            withContext(NonCancellable) { dao.updateAudio(requestId, "pending", null) }
            throw cancelled
        } catch (error: Exception) {
            temporary?.delete()
            dao.updateAudio(requestId, "failed", null)
            throw error
        }
    }

    suspend fun audioUnavailable(requestId: String): Boolean =
        dao.message(requestId, "butler")?.audioCacheState in setOf("unavailable", "none")

    private fun responseAudioExtension(mimeType: String?): String = when (mimeType?.substringBefore(';')?.lowercase()) {
        "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
        "audio/mpeg" -> "mp3"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/ogg" -> "ogg"
        else -> throw IOException("Unsupported Butler audio type: ${mimeType ?: "unknown"}")
    }

    internal fun File.hasExpectedSignature(extension: String): Boolean {
        if (length() < 12) return false

        val header = ByteArray(256)
        val count = runCatching { inputStream().use { it.read(header) } }.getOrElse { return false }
        if (count < 12) return false
        return when (extension) {
            "wav" -> header.copyOfRange(0, 4).contentEquals("RIFF".encodeToByteArray()) &&
                    header.copyOfRange(8, 12).contentEquals("WAVE".encodeToByteArray())
            "mp3" -> header.copyOfRange(0, 3).contentEquals("ID3".encodeToByteArray()) ||
                    (header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xE0) == 0xE0
            "m4a" -> header.copyOfRange(4, 8).contentEquals("ftyp".encodeToByteArray())
            "ogg" -> isOggOpusContainer()
            else -> false
        }
    }

    /** Restores durable work and imports history without reactivating superseded interactions. */
    suspend fun recover() {
        submissionLock.withLock {
            dao.pendingCancellations().forEach(enqueueCancellation)
            dao.recoverableRequests().forEach { request ->
                if (request.status in setOf("sending", "failed")) enqueueUpload(request.requestId)
                else ButlerResultWorker.enqueue(context, request.requestId)
            }
        }
        try {
            refreshHistory()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A missing history fetch does not affect durable request recovery.
        }
    }

    /** Backfills historical text and resumes audio work for completed local requests. */
    private suspend fun refreshHistory() {
        val results = authorized { token -> api.recent(token) }
        for (result in results) {
            submissionLock.withLock {
                val local = dao.request(result.requestId)
                when (local?.status) {
                    "superseded", "cancellation_pending" -> Unit
                    null, "history" -> persistCompleted(
                        local ?: ButlerRequestEntity(
                            result.requestId, result.inputSource, result.interactionMode,
                            result.userMessageText.takeIf { result.inputSource == "text" }, null,
                            "history", result.createdAt,
                        ),
                        result,
                    )
                    "completed" -> {
                        if (result.audioStatus in setOf("pending", "processing", "ready")) {
                            ButlerAudioWorker.enqueue(context, result.requestId)
                        }
                    }
                    else -> ButlerResultWorker.enqueue(context, result.requestId)
                }
                Unit
            }
        }
    }

    suspend fun clear() {
        dao.recoverableRequests().mapNotNull { it.localAudioPath }.forEach { File(it).delete() }
        File(context.filesDir, "butler_audio").deleteRecursively()
        File(context.filesDir, "butler_pending").deleteRecursively()
        database.withTransaction { dao.clearMessages(); dao.clearRequests() }
    }

    private suspend fun synchronizeChanges(result: ButlerResultDto) {
        if (result.changedEntities.isEmpty()) return
        val today = LocalDate.now()
        val dates = listOf(today.toString(), today.plusDays(1).toString()) + result.changedEntities.flatMap { it.planDates }
        events.queueSynchronization(dates)
        if (result.changedEntities.any { it.type == "user_context" }) {
            try { settings.synchronize()
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { /* DailySyncWorker retries independently of event sync. */ }
        }
        try {
            events.synchronize(dates)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The durable DailySyncWorker queue will reconcile this completed command.
        }
    }

    private suspend fun <T> authorized(call: suspend (String) -> Response<T>): T {
        var token = auth.accessToken()
        var response = call("Bearer $token")
        if (response.code() == 401) {
            token = auth.refreshAfterUnauthorized(token)
            response = call("Bearer $token")
        }
        if (!response.isSuccessful) throw ApiException("Butler request failed (${response.code()})", response.code())
        return response.body() ?: throw ApiException("Butler returned an empty response")
    }
}
