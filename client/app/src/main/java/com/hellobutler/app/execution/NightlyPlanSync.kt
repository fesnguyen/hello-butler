
package com.hellobutler.app.execution

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hellobutler.app.ButlerApplication
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

private val NIGHTLY_PLAN_TIME = LocalTime.of(22, 30)
private const val SUMMARY_DATE = "summary_date"
private const val PLANNING_PREFERENCES = "butler_nightly_planning"
private const val PREPARED_DATE = "prepared_date"

/**
 * Background worker responsible for preparing the evening summary
 * and the following day's plan.
 *
 * Execution flow:
 * 1. WorkManager starts the worker when its scheduled delay and
 *    network constraints are satisfied.
 * 2. Validate the user session and requested planning date.
 * 3. Ask the repository to prepare the evening.
 * 4. Schedule future work and report success or retry.
 *
 * WorkManager creates and manages worker instances automatically.
 */
class NightlyPlanSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    /**
     * Entry point invoked by WorkManager.
     *
     * Returns success for completed or invalid requests, retry for
     * preparation failures, and propagates coroutine cancellation.
     */
    override suspend fun doWork(): Result {
        val container = (applicationContext as ButlerApplication).container

        // 1. Read the requested date. Only today or yesterday is valid,
        // preventing old requests from generating outdated plans.
        val today = LocalDate.now()
        val date = runCatching {
            LocalDate.parse(inputData.getString(SUMMARY_DATE))
        }.getOrNull()


        // 2. Skip work when authentication or date validation fails.
        // Still schedule future nights so the planning cycle continues.
        if (!container.authRepository.hasSession() ||
            date == null ||
            date.isBefore(today.minusDays(1)) ||
            date.isAfter(today)
        ) {
            scheduleNext(applicationContext)
            return Result.success()
        }

        // 3. Prepare the evening summary and tomorrow's events.
        val result = try {
            container.dailyEventRepository.prepareEvening(
                date.toString(),
                date.plusDays(1).toString(),
            )
            Result.success()
        } catch (cancelled: CancellationException) {
            // Cancellation is not a preparation failure. Let WorkManager
            // stop the coroutine instead of scheduling another attempt.
            throw cancelled
        } catch (_: Exception) {
            // Retry the failed date. Future nights are scheduled separately
            // so they are not blocked by this request's retry cycle.
            Result.retry()
        }

        // 4. Always arrange the next nightly run after preparation
        // succeeds or fails, then return the outcome to WorkManager.
        scheduleNext(applicationContext)
        return result
    }

    /**
     * A companion object provides class-level functions in Kotlin.
     *
     * scheduleNext() belongs here because other components must be able
     * to schedule nightly planning without creating a worker instance.
     * WorkManager itself owns the worker's creation and lifecycle.
     */
    companion object {

        /**
         * Entry point for scheduling the nightly planning cycle.
         *
         * Flow:
         * 1. Find the next 22:30 execution.
         * 2. Enqueue that future execution.
         * 3. Check whether the latest due evening was prepared.
         * 4. Enqueue immediate recovery if preparation is missing.
         */
        fun scheduleNext(context: Context) {
            val now = ZonedDateTime.now()

            // 1. Schedule today's 22:30 if still upcoming,
            // otherwise schedule tomorrow's 22:30.
            val cutoff = now.withHour(NIGHTLY_PLAN_TIME.hour)
                .withMinute(NIGHTLY_PLAN_TIME.minute)
                .withSecond(0)
                .withNano(0)
            val next = if (cutoff.isAfter(now)) cutoff else cutoff.plusDays(1)

            enqueue(
                context,
                next.toLocalDate(),
                Duration.between(now, next).toMillis(),
            )

            // 2. Recover only the latest due evening to avoid
            // generating an unbounded backlog after a long absence.
            val missed = nightlyPlanningDate(now)

            // The repository persists the last successfully prepared date.
            // This prevents unnecessary preparation across app restarts.
            val prepared = context.getSharedPreferences(
                PLANNING_PREFERENCES,
                Context.MODE_PRIVATE,
            ).getString(PREPARED_DATE, null)

            // 3. If the latest evening is not prepared, request recovery
            // immediately. Network constraints still apply.
            if (!eveningAlreadyPrepared(prepared, missed.toString())) {
                enqueue(context, missed, 0)
            }
        }

        /**
         * Creates a network-dependent WorkManager request for one date.
         *
         * Each date uses a unique work name, allowing WorkManager to
         * manage its retries independently of other planning dates.
         */
        private fun enqueue(context: Context, date: LocalDate, delayMillis: Long) {

            // 1. Build a one-time request carrying the planning date.
            // WorkManager waits for network connectivity before execution.
            val request = OneTimeWorkRequestBuilder<NightlyPlanSyncWorker>()
                .setInputData(
                    Data.Builder()
                        .putString(SUMMARY_DATE, date.toString())
                        .build()
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .build()

            // 2. KEEP retains existing unfinished work for this date.
            // This avoids replacing an active request or its retry cycle.
            // Successful preparation is recorded durably by the repository.
            WorkManager.getInstance(context).enqueueUniqueWork(
                "nightly-plan-sync-$date",
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}

/**
 * Finds the latest evening eligible for recovery.
 *
 * Before 22:30, yesterday is the latest due evening.
 * At or after 22:30, today's evening becomes eligible.
 *
 * Only one date is returned to prevent an unbounded backlog.
 */
internal fun nightlyPlanningDate(now: ZonedDateTime): LocalDate =
    if (now.toLocalTime() >= NIGHTLY_PLAN_TIME) {
        now.toLocalDate()
    } else {
        now.toLocalDate().minusDays(1)
    }

/**
 * Determines whether the requested evening has already been prepared.
 *
 * ISO date strings (yyyy-MM-dd) sort chronologically, so a prepared
 * date equal to or later than the requested date counts as completed.
 */
internal fun eveningAlreadyPrepared(prepared: String?, requested: String): Boolean =
    prepared != null && prepared >= requested
