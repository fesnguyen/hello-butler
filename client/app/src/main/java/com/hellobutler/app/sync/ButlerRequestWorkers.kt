package com.hellobutler.app.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hellobutler.app.ButlerApplication
import com.hellobutler.app.core.AppVisibility
import com.hellobutler.app.execution.ButlerAudioPlaybackService
import com.hellobutler.app.execution.audio.AudioExecution
import com.hellobutler.app.execution.audio.AudioWorkflow
import java.time.Instant
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

private const val REQUEST_ID = "request_id"

class ButlerRequestWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val requestId = inputData.getString(REQUEST_ID) ?: return Result.failure()
        val container = (applicationContext as ButlerApplication).container
        if (!container.authRepository.hasSession()) return Result.success()
        return runCatching { container.butlerRepository.upload(requestId); Result.success() }.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            Result.retry()
        }
    }
    companion object {
        fun enqueue(context: Context, requestId: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(uploadName(requestId), ExistingWorkPolicy.KEEP, request<ButlerRequestWorker>(requestId))
        }
    }
}

/** Sends durable cancellation independently of the old upload and the replacement request. */
class ButlerCancellationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val requestId = inputData.getString(REQUEST_ID) ?: return Result.failure()
        val container = (applicationContext as ButlerApplication).container
        if (!container.authRepository.hasSession()) return Result.success()
        return try {
            container.butlerRepository.deliverCancellation(requestId)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun enqueue(context: Context, requestId: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "butler-cancel-$requestId", ExistingWorkPolicy.KEEP, request<ButlerCancellationWorker>(requestId),
            )
        }
    }
}

class ButlerResultWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val requestId = inputData.getString(REQUEST_ID) ?: return Result.failure()
        val container = (applicationContext as ButlerApplication).container
        if (!container.authRepository.hasSession()) return Result.success()
        return runCatching { if (container.butlerRepository.reconcile(requestId)) Result.success() else Result.retry() }.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            Result.retry()
        }
    }
    companion object {
        fun enqueue(context: Context, requestId: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(resultName(requestId), ExistingWorkPolicy.REPLACE, request<ButlerResultWorker>(requestId))
        }
    }
}

class ButlerAudioWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    /** Polls for prepared speech and uses live settings when audio actually becomes available. */
    override suspend fun doWork(): Result {
        val requestId = inputData.getString(REQUEST_ID) ?: return Result.failure()
        val container = (applicationContext as ButlerApplication).container
        if (!container.authRepository.hasSession() || !container.butlerRepository.isCurrentResponse(requestId)) {
            return Result.success()
        }
        return try {
            val audio = container.butlerRepository.ensureAudio(requestId)
            if (audio == null) {
                return if (container.butlerRepository.audioUnavailable(requestId)) Result.success() else Result.retry()
            }
            val request = container.database.butlerConversationDao().request(requestId)
            val recent = request?.createdAt?.let {
                runCatching { Instant.parse(it).isAfter(Instant.now().minusSeconds(600)) }.getOrDefault(false)
            } == true
            if (recent) container.butlerRepository.forCurrentResponse(requestId) {
                if (container.soundVoice.state.value.responses) offerAutomaticPlayback(requestId, audio.absolutePath)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
    /** Starts the ready response in the foreground, with Listen available if Android blocks it. */
    private fun offerAutomaticPlayback(requestId: String, path: String) {
        val container = (applicationContext as ButlerApplication).container
        val execution = AudioExecution(
            "response:$requestId", AudioWorkflow.BUTLER_RESPONSE, path, requestId = requestId,
        )
        if (!container.audioWorkflowStore.reserve(execution)) return
        if (AppVisibility.isForeground) {
            try {
                ButlerAudioPlaybackService.resume(applicationContext, execution.id, execution.next, execution.dueAt)
                return
            } catch (_: IllegalStateException) {
                // Android may revoke the foreground launch exemption before dispatch.
            } catch (_: SecurityException) {
                // Fall back to the existing Listen action.
            }
        }
        container.audioWorkflowScheduler.offer(execution)
    }

    companion object {
        fun enqueue(context: Context, requestId: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(audioName(requestId), ExistingWorkPolicy.KEEP, request<ButlerAudioWorker>(requestId))
        }
    }
}

/** Cancels every existing work stage for one superseded interaction. */
internal fun cancelButlerWork(context: Context, requestId: String) {
    val workManager = WorkManager.getInstance(context)
    workManager.cancelUniqueWork(uploadName(requestId))
    workManager.cancelUniqueWork(resultName(requestId))
    workManager.cancelUniqueWork(audioName(requestId))
}

private fun uploadName(requestId: String) = "butler-upload-$requestId"
private fun resultName(requestId: String) = "butler-result-$requestId"
private fun audioName(requestId: String) = "butler-audio-$requestId"

private inline fun <reified T : androidx.work.ListenableWorker> request(requestId: String) =
    OneTimeWorkRequestBuilder<T>()
        .setInputData(Data.Builder().putString(REQUEST_ID, requestId).build())
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
        .build()
