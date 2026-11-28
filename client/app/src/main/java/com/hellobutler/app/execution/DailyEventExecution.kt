
package com.hellobutler.app.execution

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hellobutler.app.ButlerApplication
import com.hellobutler.app.data.local.DailyEventEntity
import com.hellobutler.app.execution.audio.AudioExecution
import com.hellobutler.app.execution.audio.AudioWorkflows
import com.hellobutler.app.sync.DailySyncWorker
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Handles the Android-side lifecycle of scheduled daily events.
 *
 * When an event becomes due, this file validates its current state,
 * attempts automatic playback when permitted, or provides a deferred
 * playback option when immediate execution is unavailable.
 *
 * It also restores event schedules after system changes such as
 * device reboot, app updates, and time changes.
 *
 * Responsibilities:
 * - Receive and validate scheduled event alarms.
 * - Dispatch playback requests or defer execution.
 * - Recover pending schedules and interrupted audio preparation.
 * - Support legacy speech commands.
 * - Validate that audio executions still match their original events.
 *
 * Boundaries:
 * - DailyEventScheduler owns alarm registration and cancellation.
 * - DailyEventRepository handles playback eligibility and preparation.
 * - ButlerAudioPlaybackService owns actual audio playback.
 */


/** Exposes speaking state to observers without allowing direct mutation. */
object SpeechPlaybackState {
    private val mutableSpeaking = MutableStateFlow(false)

    val speaking = mutableSpeaking.asStateFlow()

    /** Updates the speaking state when playback starts or stops. */
    internal fun setSpeaking(value: Boolean) {
        mutableSpeaking.value = value
    }
}

/** Handles scheduled alarms and dispatches eligible event playback. */
class DailyEventAlarmReceiver : BroadcastReceiver() {

    /** Validates an incoming alarm and initiates or defers playback. */
    override fun onReceive(context: Context, intent: Intent) {
        // 1. Validate the alarm action and event identity.
        if (intent.action != ACTION_EXECUTE_EVENT) return
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID) ?: return

        val pending = goAsync()
        val application = context.applicationContext as ButlerApplication

        application.applicationScope.launch {
            try {
                // 2. Load the canonical event and reject outdated alarms.
                val container = application.container
                val event = container.database.dailyEventDao().get(eventId)
                    ?: return@launch

                if (!event.isDueForSpeech() || !event.matchesAlarm(
                        intent.getIntExtra(EXTRA_EVENT_VERSION, -1),
                        intent.getLongExtra(EXTRA_EVENT_TRIGGER, -1),
                    )
                ) {
                    return@launch
                }

                // 3. Offer playback or enqueue a deferred attempt.
                val offered = container.dailyEventRepository.offerEventPlayback(
                    event,
                ) { current, ready ->
                    DeferredSpeechNotification.show(
                        context,
                        current,
                        audioReady = ready,
                    )
                }

                if (!offered) {
                    DailyEventExecutionWorker.enqueue(context, event, 0)
                }

                // 4. Start automatic playback if sound/voice settings allow it.
                val workflow = AudioWorkflows.forEvent(event.eventType)

                if (container.soundVoice.state.value.allows(workflow)) {
                    try {
                        ButlerAudioPlaybackService.playEvent(
                            context,
                            eventId,
                            automatic = true,
                            expectedVersion = event.version,
                            expectedTrigger = event.triggerAtMillis(),
                        )
                    } catch (_: IllegalStateException) {
                        // Android may restrict background service startup.
                        DailyEventExecutionWorker.enqueue(context, event, 0)
                    } catch (_: SecurityException) {
                        DailyEventExecutionWorker.enqueue(context, event, 0)
                    }
                }
            } finally {
                // 5. Release the asynchronous broadcast in every outcome.
                pending.finish()
            }
        }
    }
}

/** Requests schedule recovery after relevant Android system changes. */
class ScheduleRestoreReceiver : BroadcastReceiver() {

    /** Restores schedules after reboot, app update, or clock changes. */
    override fun onReceive(context: Context, intent: Intent) {
        val restoreActions = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            android.app.AlarmManager
                .ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )

        if (intent.action !in restoreActions) return

        // Restore event alarms, nightly planning, and daily synchronization.
        ScheduleRestoreWorker.enqueue(context)
        NightlyPlanSyncWorker.scheduleNext(context)
        DailySyncWorker.enqueue(context)
    }
}

/** Supports legacy speech intents while delegating playback to its current owner. */
class SpeechForegroundService : Service() {

    /** Handles legacy stop commands and foreground playback requests. */
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // 1. Delegate stop commands or extract the requested event.
        if (intent?.action == ACTION_STOP_SPEECH) {
            ButlerAudioPlaybackService.stop(this)
        } else {
            intent?.getStringExtra(EXTRA_EVENT_ID)?.let { eventId ->
                // 2. Create the notification required for foreground execution.
                val channel = NotificationChannel(
                    "butler_speech",
                    "Butler speech",
                    NotificationManager.IMPORTANCE_LOW,
                )

                getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(channel)

                val notification = NotificationCompat.Builder(
                    this,
                    "butler_speech",
                )
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle("Hello Butler")
                    .setContentText("Preparing speech…")
                    .build()

                // 3. Enter foreground mode before requesting playback.
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(
                        4102,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                    )
                } else {
                    startForeground(4102, notification)
                }

                // 4. Delegate playback and remove this service's notification.
                try {
                    ButlerAudioPlaybackService.playEvent(this, eventId)
                } finally {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            }
        }

        // 5. Stop this compatibility service after handling the command.
        stopSelf(startId)
        return START_NOT_STICKY
    }

    /** Disables binding because this service only handles start commands. */
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP_SPEECH =
            "com.hellobutler.app.STOP_SPEECH"

        /** Starts automatic event playback through the current audio service. */
        fun start(context: Context, eventId: String) =
            ButlerAudioPlaybackService.playEvent(
                context,
                eventId,
                automatic = true,
            )

        /** Stops playback through the current audio service. */
        fun stop(context: Context) =
            ButlerAudioPlaybackService.stop(context)
    }
}

/** Retries offering scheduled playback when immediate execution cannot proceed. */
class DailyEventExecutionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    /** Validates the captured event and offers deferred playback. */
    override suspend fun doWork(): Result {
        // 1. Identify the scheduled event.
        val eventId = inputData.getString(EXTRA_EVENT_ID)
            ?: return Result.success()

        return try {
            // 2. Load the canonical event and validate the captured alarm.
            val container =
                (applicationContext as ButlerApplication).container

            val event = container.database.dailyEventDao().get(eventId)

            if (event != null &&
                event.isDueForSpeech() &&
                event.matchesAlarm(
                    inputData.getInt(EXTRA_EVENT_VERSION, -1),
                    inputData.getLong(EXTRA_EVENT_TRIGGER, -1),
                )
            ) {
                // 3. Preserve manual Listen when Android disallows automatic playback.
                val offered =
                    container.dailyEventRepository.offerEventPlayback(
                        event,
                    ) { current, ready ->
                        DeferredSpeechNotification.show(
                            applicationContext,
                            current,
                            audioReady = ready,
                        )
                    }

                if (com.hellobutler.app.core.AppVisibility.isForeground &&
                    container.soundVoice.state.value.allows(AudioWorkflows.forEvent(event.eventType))
                ) {
                    try {
                        ButlerAudioPlaybackService.playEvent(
                            applicationContext, event.id, automatic = true,
                            expectedVersion = event.version, expectedTrigger = event.triggerAtMillis(),
                        )
                        return Result.success()
                    } catch (_: IllegalStateException) {
                        // The foreground state may have changed since validation.
                    } catch (_: SecurityException) {
                        // Keep the existing notification fallback.
                    }
                }
                if (!offered) return Result.retry()
            }

            // 4. Missing, outdated, or successfully offered work is complete.
            Result.success()
        } catch (cancelled: CancellationException) {
            // Propagate cancellation instead of treating it as a failure.
            throw cancelled
        } catch (error: Exception) {
            Log.w(
                "HelloButlerTTS",
                "Could not offer scheduled playback",
                error,
            )
            Result.retry()
        }
    }

    companion object {

        /** Enqueues playback using the event's current version and trigger. */
        fun enqueue(
            context: Context,
            event: DailyEventEntity,
            delayMillis: Long,
        ) = enqueue(
            context,
            event.id,
            delayMillis,
            event.version,
            event.triggerAtMillis() ?: -1,
        )

        /** Creates or replaces the deferred request for a specific event. */
        fun enqueue(
            context: Context,
            eventId: String,
            delayMillis: Long,
            version: Int,
            trigger: Long,
        ) {
            val data = Data.Builder()
                .putString(EXTRA_EVENT_ID, eventId)
                .putInt(EXTRA_EVENT_VERSION, version)
                .putLong(EXTRA_EVENT_TRIGGER, trigger)
                .build()

            val request =
                OneTimeWorkRequestBuilder<DailyEventExecutionWorker>()
                    .setInputData(data)
                    .setInitialDelay(
                        delayMillis.coerceAtLeast(0),
                        TimeUnit.MILLISECONDS,
                    )
                    .build()

            // Replace older deferred work for the same event identity.
            WorkManager.getInstance(context).enqueueUniqueWork(
                executionWorkName(eventId),
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        /** Cancels pending deferred playback for an event. */
        fun cancel(context: Context, eventId: String) {
            WorkManager.getInstance(context)
                .cancelUniqueWork(executionWorkName(eventId))
        }

        /** Provides the stable work name shared by enqueue and cancel. */
        private fun executionWorkName(eventId: String) =
            "daily-event-execution-$eventId"
    }
}

/** Restores pending event schedules and audio-related work after system changes. */
class ScheduleRestoreWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    /** Reschedules pending events and recovers interrupted audio workflows. */
    override suspend fun doWork(): Result {
        val container =
            (applicationContext as ButlerApplication).container

        // 1. Re-register alarms for pending spoken events.
        container.database.dailyEventDao()
            .pendingSpokenEvents()
            .forEach(container.eventScheduler::schedule)

        // 2. Recover audio preparation and previously scheduled workflows.
        container.dailyEventRepository.recoverAudioPreparation()
        container.audioWorkflowScheduler.recover(
            cancelInterrupted = false,
        )

        // 3. Re-establish the next nightly plan synchronization.
        NightlyPlanSyncWorker.scheduleNext(applicationContext)

        return Result.success()
    }

    companion object {

        /** Enqueues schedule recovery, replacing any pending recovery request. */
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "restore-daily-event-schedules",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ScheduleRestoreWorker>()
                    .build(),
            )
        }
    }
}

/**
 * Rejects audio executions that no longer match their canonical event.
 * Manual execution bypasses planned-event eligibility, not identity checks.
 */
internal fun DailyEventEntity?.matchesExecution(
    execution: AudioExecution,
): Boolean {
    val event = this ?: return false

    // 1. Reject outdated versions and cancelled/skipped events.
    if (event.version != execution.eventVersion) return false
    if (event.status in setOf("cancelled", "skipped")) return false

    // 2. Automatic playback requires an eligible planned event for today.
    if (!execution.manualEvent) {
        if (event.status != "planned") return false
        if (!event.speakAloud && event.eventType != "reminder") return false
        if (event.eventDate != LocalDate.now().toString()) return false
    }

    // 3. Verify captured execution fields against current event content.
    // Null captured fields impose no additional matching requirement.
    if (execution.eventText != null &&
        event.spokenText() != execution.eventText
    ) return false

    if (execution.eventTriggerAt != null &&
        event.triggerAtMillis() != execution.eventTriggerAt
    ) return false

    if (execution.eventType != null &&
        event.eventType != execution.eventType
    ) return false

    if (execution.eventSpeakAloud != null &&
        event.speakAloud != execution.eventSpeakAloud
    ) return false

    return true
}
