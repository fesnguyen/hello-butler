
package com.hellobutler.app

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.hellobutler.app.core.AppContainer
import com.hellobutler.app.core.AppVisibility
import com.hellobutler.app.execution.NightlyPlanSyncWorker
import com.hellobutler.app.execution.ScheduleRestoreWorker
import com.hellobutler.app.sync.DailySyncWorker
import com.hellobutler.app.sync.PushRegistrationWorker
import com.hellobutler.app.widget.ButlerWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application-level entry point for Hello Butler.
 *
 * Android creates this class when the app process starts, before
 * activities and services are initialized.
 *
 * Startup flow:
 * 1. Register application-wide observers.
 * 2. Initialize Firebase when configuration is available.
 * 3. Recover pending audio workflows and restore scheduled work.
 * 4. Schedule recurring background tasks.
 * 5. Restore authenticated features and pending Butler requests.
 *
 * This class coordinates startup without owning the implementation
 * of individual recovery or scheduling workflows.
 */
class ButlerApplication : Application() {

    /**
     * Shared application dependencies, initialized on first access.
     *
     * Kotlin's lazy delegate creates AppContainer only when needed
     * and reuses the same instance afterward.
     */
    val container by lazy { AppContainer(this) }

    /**
     * Coroutine scope for work associated with the application process.
     *
     * - SupervisorJob prevents one child coroutine's failure from
     *   automatically cancelling its siblings.
     * - Dispatchers.IO is intended for I/O-oriented background work.
     *
     * This scope lives for the process lifetime, unlike an Activity
     * or ViewModel scope.
     */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Called by Android when the application process is created.
     *
     * Startup registrations and scheduling are initiated here.
     * WorkManager handles execution of its scheduled background jobs.
     */
    override fun onCreate() {
        super.onCreate()

        // 1. Register process-wide visibility tracking and widget observation.
        // These observers must be available independently of any Activity.
        registerActivityLifecycleCallbacks(AppVisibility)
        ButlerWidgetProvider.observe(this)

        // 2. Initialize Firebase only when all required configuration
        // values are available. This supports builds without Firebase.
        if (
            BuildConfig.FIREBASE_APPLICATION_ID.isNotBlank() &&
            BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_PROJECT_ID.isNotBlank() &&
            BuildConfig.FIREBASE_SENDER_ID.isNotBlank()
        ) {
            FirebaseApp.initializeApp(
                this,
                FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FIREBASE_APPLICATION_ID)
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                    .build(),
            )
        }

        // 3. Recover audio workflows that may have been interrupted
        // when the previous application process stopped.
        container.audioWorkflowScheduler.recover()

        // 4. Restore event scheduling and arrange background work.
        // Each component owns its own scheduling and recovery rules.
        ScheduleRestoreWorker.enqueue(this)
        NightlyPlanSyncWorker.scheduleNext(this)
        DailySyncWorker.schedulePeriodic(this)

        // 5. Register push notifications when a user session exists.
        // Unauthenticated users do not need push registration.
        if (container.authRepository.hasSession()) {
            PushRegistrationWorker.enqueue(this)
        }

        // 6. Recover pending Butler requests asynchronously so the
        // remaining startup process is not blocked by this operation.
        applicationScope.launch {
            if (container.authRepository.hasSession()) {
                container.butlerRepository.recover()
            }
        }
    }
}
