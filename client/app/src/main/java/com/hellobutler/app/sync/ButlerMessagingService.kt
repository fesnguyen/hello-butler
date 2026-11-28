package com.hellobutler.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.hellobutler.app.ButlerApplication
import com.hellobutler.app.execution.ButlerAudioPlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class ButlerMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        when (message.data["type"]) {
            "daily_plan_changed" -> DailySyncWorker.enqueue(this)
            "butler_request_completed", "butler_request_handling" -> {
                val requestId = message.data["request_id"] ?: return
                val app = application as ButlerApplication
                val highPriorityCompletion = message.data["type"] == "butler_request_completed" &&
                    message.priority == RemoteMessage.PRIORITY_HIGH
                if (highPriorityCompletion) {
                    // Reconcile first so the playback service can see the completed text and audio state.
                    app.applicationScope.launch {
                        try {
                            val completed = app.container.butlerRepository.reconcileFromPush(requestId) {
                                if (app.container.soundVoice.state.value.responses) {
                                    runCatching { ButlerAudioPlaybackService.play(this@ButlerMessagingService, requestId, false, automatic = true) }
                                }
                            }
                            if (!completed) ButlerResultWorker.enqueue(this@ButlerMessagingService, requestId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            ButlerResultWorker.enqueue(this@ButlerMessagingService, requestId)
                        }
                    }
                } else {
                    ButlerResultWorker.enqueue(this, requestId)
                }
            }
        }
    }

    override fun onNewToken(token: String) {
        PushRegistrationWorker.enqueue(this)
    }
}

class PushRegistrationWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as ButlerApplication).container
        return try {
            container.pushRegistration.registerCurrent()
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<PushRegistrationWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "push-device-registration", ExistingWorkPolicy.REPLACE, request
            )
        }
    }
}
