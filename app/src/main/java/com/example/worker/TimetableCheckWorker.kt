package com.example.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.EdAlerteApplication
import com.example.data.SyncResult
import com.example.notifications.NotificationHelper
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

class TimetableCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? EdAlerteApplication ?: return Result.failure()
        val repository = app.container.repository
        val settings = repository.getMonitoringSettings()
        val session = repository.getSession()

        if (!settings.enabled || !session.isLoggedIn) {
            return Result.success()
        }

        val now = LocalDateTime.now()
        if (settings.pauseWeekends &&
            (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY)
        ) {
            return Result.success()
        }

        if (settings.activeHoursOnly && (now.hour < 6 || now.hour > 20)) {
            return Result.success()
        }

        return when (val result = repository.syncTimetable(isBackground = true)) {
            is SyncResult.Success -> {
                if (result.changesDetected.isNotEmpty()) {
                    val childName = session.selectedEleve?.prenom.orEmpty()
                    NotificationHelper.notifyScheduleChanges(
                        context = applicationContext,
                        eleveName = childName,
                        changes = result.changesDetected
                    )
                }
                Result.success()
            }
            is SyncResult.NeedsDoubleAuth -> {
                NotificationHelper.notifyReauthNeeded(applicationContext)
                Result.success()
            }
            is SyncResult.NotLoggedIn -> Result.success()
            is SyncResult.Error -> {
                if (result.isNetworkError && runAttemptCount < 2) {
                    Result.retry()
                } else {
                    Result.success()
                }
            }
        }
    }
}

object WorkScheduler {

    private const val UNIQUE_PERIODIC_WORK_NAME = "edalerte_hourly_timetable_check"

    fun schedulePeriodicCheck(
        context: Context,
        intervalMinutes: Long = 60L,
        replaceExisting: Boolean = false
    ) {
        val safeInterval = intervalMinutes.coerceAtLeast(15L)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<TimetableCheckWorker>(
            repeatInterval = safeInterval,
            repeatIntervalTimeUnit = TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()

        val policy = if (replaceExisting) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }

        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_WORK_NAME, policy, request)
    }

    fun cancelPeriodicCheck(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
    }

    fun runImmediateCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<TimetableCheckWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }
}
