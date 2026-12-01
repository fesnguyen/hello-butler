// Coordinates durable device edits, interaction acceptance and server reconciliation.
package com.hellobutler.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import retrofit2.HttpException
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal val unresolvedInteractionStates = setOf("pending", "accepted", "processing", "retry", "cancelling")

/** Keeps local work visible immediately and binds every write to its originating account. */
internal class ButlerRepository(
    private val context: Context,
    private val session: SessionManager,
    private val db: ButlerDatabase,
    private val api: ButlerDataApi = backendRetrofit.create(ButlerDataApi::class.java),
) {
    private val dao = db.butler()
    private val writes = Mutex()
    private val connected = MutableStateFlow(online())
    val onlineState = connected.asStateFlow()
    private val refreshErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val contextErrors = refreshErrors.asStateFlow()
    private val manager get() = WorkManager.getInstance(context)

    /** Observe the accepted context and this account’s pending edits. */
    fun context(account: String) = dao.context(account)

    /** Observe the account’s canonical and provisional conversation entries. */
    fun messages(account: String) = dao.messages(account)

    /** Observe request status alongside conversation so input and retry stay consistent. */
    fun interactions(account: String) = dao.interactions(account)

    /** Commit a draft or deletion locally before requesting synchronization. */
    suspend fun saveContext(active: AppState.Active, edited: LocalContext?, value: ContextValue?) {
        write(active) { account ->
            val id = edited?.id ?: UUID.randomUUID().toString()
            val current = dao.record(account, id)
            check(
                current?.revision == edited?.revision && current?.operation == edited?.operation &&
                    current?.followUp == edited?.followUp && current?.problem == edited?.problem
            ) { "This record changed. Reopen it to review the latest version." }
            val row = (current ?: LocalContext(account, id)).stage(value, UUID.randomUUID().toString())
            if (row == null) dao.deleteContext(account, id) else dao.putContext(row)
        }
        schedule(active.profile.id)
    }

    /** Discard a conflicted proposal only when the same local operation is still present. */
    suspend fun keepAccepted(active: AppState.Active, edited: LocalContext) = write(active) { account ->
        val current = dao.record(account, edited.id)
        if (current?.operation == edited.operation && current?.problem != null &&
            current.followUp == edited.followUp && current.change == edited.change
        ) {
            if (current.revision == 0) dao.deleteContext(account, edited.id)
            else dao.putContext(current.clearEdit())
        }
    }

    /** Accept only one unresolved offline input and supersede only after a valid durable save. */
    suspend fun submit(active: AppState.Active, text: String?, voice: ByteArray? = null): Boolean {
        if (text != null && (text.isBlank() || text.length > 10000)) {
            Diagnostics.warning(Diagnostics.INTERACTION_TAG, "interaction_submit_rejected", "reason=invalid_text")
            return false
        }
        if ((text == null) == (voice == null)) {
            Diagnostics.warning(Diagnostics.INTERACTION_TAG, "interaction_submit_rejected", "reason=invalid_medium")
            return false
        }
        val id = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()
        val saved = write(active) { account ->
            // 1. Decide eligibility using the connection and the durable request queue.
            val previous = dao.requests(account).filter { it.status in unresolvedInteractionStates }
            if ((active.offline || !online()) && previous.isNotEmpty()) {
                Diagnostics.warning(
                    Diagnostics.INTERACTION_TAG,
                    "interaction_submit_rejected",
                    "request_id=$id reason=offline_queue_busy",
                )
                return@write false
            }

            // 2. Persist the validated input, then mark obsolete work for reconciliation.
            val path = voice?.let { pcm ->
                withContext(Dispatchers.IO) {
                    voiceDir(account).resolve("$id.wav").also { it.writeBytes(pcm) }.absolutePath
                }
            }
            val superseded = previous.flatMap { listOf(it.id) + it.supersedes.orEmpty().split(",") }
                .filter { it.isNotBlank() }.distinct()
            dao.putRequest(
                LocalInteraction(
                    account, id, text, path, ZoneId.systemDefault().id, timestamp,
                    supersedes = superseded.takeIf { it.isNotEmpty() }?.joinToString(","),
                ),
            )
            if (text != null) dao.putMessages(listOf(LocalMessage(account, id, id, "user", text, timestamp)))
            previous.forEach { old -> dao.putRequest(old.copy(status = "superseding")) }
            true
        }
        if (saved) {
            Diagnostics.info(
                Diagnostics.INTERACTION_TAG,
                "interaction_accepted_local",
                "request_id=$id medium=${if (voice != null) "audio" else "text"} outcome=persisted",
            )
            schedule(active.profile.id)
        }
        return saved
    }

    /** Retry the failed identity or resolve a cancellation against the server's committed state. */
    suspend fun requestAction(active: AppState.Active, id: String, retry: Boolean) {
        write(active) { account ->
            val current = dao.request(account, id) ?: return@write
            val status = when {
                retry && current.status == "failed" -> if (current.attempt < 0) "pending" else "retry"
                !retry && current.status in unresolvedInteractionStates -> "cancelling"
                else -> return@write
            }
            dao.putRequest(current.copy(status = status, error = null))
        }
        schedule(active.profile.id)
    }

    /** Resume pending records on a validated network after process loss or a new local write. */
    fun schedule(account: String) {
        val request = OneTimeWorkRequestBuilder<ButlerSyncWorker>()
            .setInputData(workDataOf("account" to account))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniqueWork("butler-$account", ExistingWorkPolicy.REPLACE, request)
    }

    /** Delete the previous account's records and recordings, serialized with local writes. */
    suspend fun clear(account: String) {
        manager.cancelUniqueWork("butler-$account")
        refreshErrors.value = refreshErrors.value - account
        writes.withLock {
            db.withTransaction {
                dao.clearContext(account)
                dao.clearMessages(account)
                dao.clearRequests(account)
            }
            withContext(Dispatchers.IO) { context.filesDir.resolve("voice/$account").deleteRecursively() }
        }
    }

    /** Push pending changes and observe unfinished requests during one background run. */
    suspend fun sync(active: AppState.Active): Boolean {
        val account = active.profile.id
        val started = System.nanoTime()
        // 1. Reconcile direct edits before asking Butler to interpret pending input.
        for (row in dao.pending(account)) {
            var id: String? = row.id
            while (id != null) id = syncContext(active, id)
        }
        prepareSnapshot(active)

        // 2. Submit once by ID and poll current statuses until the queue reaches a terminal state.
        repeat(30) {
            val queue = dao.requests(account).filter { it.status in unresolvedInteractionStates || it.status == "superseding" }
            if (queue.isEmpty()) {
                val elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
                    System.nanoTime() - started,
                )
                Diagnostics.info(
                    Diagnostics.WORK_TAG,
                    "sync_outcome",
                    "duration_ms=$elapsed outcome=succeeded",
                )
                return true
            }
            for (request in queue.sortedBy { it.status == "superseding" }) syncRequest(active, request)
            delay(1500)
        }
        val elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        Diagnostics.warning(
            Diagnostics.WORK_TAG,
            "sync_outcome",
            "duration_ms=$elapsed outcome=retryable reason=unfinished_queue",
        )
        return false
    }

    /** Show older server history on demand without replacing cached conversation. */
    suspend fun loadHistory(active: AppState.Active, before: String): Boolean {
        val page = session.authenticated(active) { api.conversation(it, before) }
        write(active) { account -> dao.putMessages(page.map { it.local(account) }) }
        return page.size == 100
    }

    /** Recompute connectivity after the default network changes. */
    fun updateConnectivity() {
        val previous = connected.value
        connected.value = online()
        if (previous != connected.value) {
            Diagnostics.info(
                Diagnostics.NETWORK_TAG,
                "connectivity_transition",
                "previous_state=${if (previous) "online" else "offline"} " +
                    "new_state=${if (connected.value) "online" else "offline"}",
            )
        }
    }

    /** Show a recoverable refresh failure while preserving visible cached data. */
    fun markRefreshFailure(account: String) {
        refreshErrors.value = refreshErrors.value + (account to "Could not refresh. Try again when connected.")
    }

    /** Report availability without mistaking an offline session cache for an online connection. */
    private fun online(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    /** Freeze one payload before I/O and replay it until its receipt can be reconciled. */
    private suspend fun syncContext(active: AppState.Active, id: String): String? {
        // 1. Mark the current operation submitted before it can leave this process.
        val row = write(active) { account ->
            val current = dao.record(account, id)
            if (current?.operation == null || current.problem != null) return@write null
            current.copy(submitted = true).also { dao.putContext(it) }
        } ?: return null
        val operation = checkNotNull(row.operation)
        val change = checkNotNull(row.outgoingChange())

        // 2. Preserve the frozen ID and payload on any uncertain network outcome.
        val receipt = try {
            session.authenticated(active) { api.change(it, operation, change) }
        } catch (error: HttpException) {
            if (error.code() != 422) throw error
            ContextReceipt("invalid", reason = "The server could not accept these values. Review the edit.")
        }

        // 3. Incorporate the receipt and stage any newer intent in the same transaction.
        return write(active) { account ->
            val latest = dao.record(account, row.id)
            if (latest?.operation != operation || !latest.submitted) return@write null
            val serverId = receipt.record?.id ?: row.id
            val cached = if (serverId == row.id) latest else {
                dao.deleteContext(account, row.id)
                dao.record(account, serverId) ?: LocalContext(account, serverId)
            }
            val reconciled = latest.reconcile(receipt, cached) { UUID.randomUUID().toString() }
            dao.putContext(reconciled)
            reconciled.id.takeIf { reconciled.operation != null && reconciled.problem == null }
        }
    }

    /** Refresh accepted context and cache the most recent server messages. */
    private suspend fun prepareSnapshot(active: AppState.Active) {
        val records = session.authenticated(active, api::context)
        val messages = session.authenticated(active) { api.conversation(it) }
        write(active) { account ->
            // A snapshot can observe a newly accepted add before the device has its receipt.
            // Defer unknown records until the receipt can map the temporary ID to the server ID.
            val awaitingAdd = dao.pending(account).any { it.submitted && it.outgoingChange()?.action == "add" }
            for (record in records) {
                val cached = dao.record(account, record.id)
                if (cached != null || !awaitingAdd) {
                    dao.putContext((cached ?: LocalContext(account, record.id)).withAccepted(record))
                }
            }
            // Only the response for a specific request can replace its provisional message.
            val provisional = dao.requests(account).filter {
                it.status in unresolvedInteractionStates || it.status == "superseding"
            }.map { it.id }.toSet()
            dao.putMessages(messages.filter { it.requestId !in provisional }.map { it.local(account) })
        }
        refreshErrors.value = refreshErrors.value - active.profile.id
    }

    /** Translate one durable local state into an idempotent server operation. */
    private suspend fun syncRequest(active: AppState.Active, request: LocalInteraction) {
        val result = try {
            session.authenticated(active) { auth ->
                when (request.status) {
                    "pending" -> api.submit(auth, request.id, request.parts())
                    "retry" -> api.retry(auth, request.id, request.parts(retry = true))
                    "cancelling" -> api.cancel(auth, request.id)
                    else -> api.interaction(auth, request.id)
                }
            }
        } catch (error: HttpException) {
            val terminal = when {
                error.code() == 404 && request.status == "cancelling" -> "cancelled"
                error.code() == 404 && request.status == "superseding" -> "superseded"
                error.code() in listOf(409, 413, 422) -> "failed"
                else -> throw error
            }
            write(active) { account ->
                val current = dao.request(account, request.id)
                if (current == request) dao.putRequest(
                    request.copy(
                        status = terminal,
                        attempt = if (request.status == "pending") -1 else request.attempt,
                        error = if (terminal == "failed") "Butler could not accept this input." else null,
                    ),
                )
            }
            if (terminal != "failed") deleteVoice(request.voicePath)
            return
        }
        val terminal = result.status !in unresolvedInteractionStates
        val applied = write(active) { account ->
            if (dao.request(account, request.id) != request) return@write false
            if (result.messages.any { it.author == "user" }) dao.deleteProvisionalMessage(account, request.id)
            dao.putMessages(result.messages.map { it.local(account) })
            dao.putRequest(
                request.copy(status = result.status, attempt = result.attempt, error = result.error),
            )
            true
        }
        if (applied && terminal && result.status != "failed") deleteVoice(request.voicePath)
        if (applied && result.status == "resolved") prepareSnapshot(active)
    }

    /** Encode the original input for a first submission or an explicit retry. */
    private fun LocalInteraction.parts(retry: Boolean = false): List<MultipartBody.Part> = buildList {
        if (retry) {
            add(MultipartBody.Part.createFormData("expected_attempt", attempt.toString()))
        } else {
            add(MultipartBody.Part.createFormData("timezone", timezone))
            add(MultipartBody.Part.createFormData("submitted_at", Instant.ofEpochMilli(timestamp).toString()))
            text?.let { add(MultipartBody.Part.createFormData("text", it)) }
            supersedes?.let { add(MultipartBody.Part.createFormData("supersedes", it)) }
        }
        voicePath?.let { path ->
            add(MultipartBody.Part.createFormData("audio", "voice.wav", File(path).asRequestBody("audio/wav".toMediaType())))
        }
    }

    /** Apply an account transaction only while the sign-in that started it owns the session. */
    private suspend fun <T> write(active: AppState.Active, block: suspend (String) -> T): T =
        writes.withLock {
            session.requireActive(active)
            db.withTransaction { block(active.profile.id) }.also { session.requireActive(active) }
        }

    /** Convert the server timestamp to Room’s sortable local representation. */
    private fun ButlerMessage.local(account: String) =
        LocalMessage(account, id, requestId, author, text, Instant.parse(createdAt).toEpochMilli())

    /** Keep original speech in the account directory for a retry of the same request. */
    private fun voiceDir(account: String) = context.filesDir.resolve("voice/$account").apply { mkdirs() }

    /** Release retained voice input when the request can no longer be retried. */
    private suspend fun deleteVoice(path: String?) {
        withContext(Dispatchers.IO) { path?.let { File(it).delete() } }
    }
}

/** Rebind durable work to the currently signed-in account after a background process restart. */
class ButlerSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    /** Resume only the account named in the work item, retrying transient transport failures. */
    override suspend fun doWork(): Result = withContext(Dispatchers.Main.immediate) {
        val app = applicationContext as HelloButlerApplication
        val account = inputData.getString("account")
        if (account == null) {
            Diagnostics.error(Diagnostics.WORK_TAG, "work_start", "reason=missing_account outcome=failure")
            return@withContext Result.failure()
        }
        val started = System.nanoTime()
        val state = app.session.state.value
        if (app.cleaning.value || state == AppState.Restoring || state == AppState.RestoreUnavailable) {
            Diagnostics.info(Diagnostics.WORK_TAG, "worker_outcome", "outcome=retry reason=session_not_ready")
            return@withContext Result.retry()
        }
        if (state !is AppState.Active || state.profile.id != account) {
            Diagnostics.info(Diagnostics.WORK_TAG, "worker_outcome", "outcome=skipped reason=account_not_active")
            return@withContext Result.success()
        }
        val elapsed = { java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) }
        try {
            if (app.butler.sync(state)) {
                Diagnostics.info(Diagnostics.WORK_TAG, "worker_outcome", "duration_ms=${elapsed()} outcome=succeeded")
                Result.success()
            } else {
                Diagnostics.warning(Diagnostics.WORK_TAG, "worker_outcome", "duration_ms=${elapsed()} outcome=retry reason=unfinished_queue")
                Result.retry()
            }
        } catch (error: java.io.IOException) {
            app.butler.markRefreshFailure(account)
            Diagnostics.warning(
                Diagnostics.WORK_TAG,
                "worker_outcome",
                "duration_ms=${elapsed()} outcome=retry reason=transport exception_type=${error.javaClass.simpleName}",
            )
            Result.retry()
        } catch (error: HttpException) {
            app.butler.markRefreshFailure(account)
            val retryable = error.code() !in 400..499 || error.code() in listOf(401, 408, 429)
            val fields = "duration_ms=${elapsed()} status=${error.code()} " +
                if (retryable) "outcome=retry reason=http_status" else "outcome=failed reason=http_status recovery=none"
            if (retryable) Diagnostics.warning(Diagnostics.WORK_TAG, "worker_outcome", fields)
            else Diagnostics.error(Diagnostics.WORK_TAG, "worker_outcome", fields)
            if (retryable) Result.retry() else Result.failure()
        }
    }
}
