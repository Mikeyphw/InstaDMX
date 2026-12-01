package com.goldrift.instadm.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.goldrift.instadm.InstaDmApplication
import java.util.concurrent.TimeUnit

/**
 * Coordinates live [RealtimeService], in-process [ForegroundRealtimeWatch], and
 * WorkManager periodic sync according to the user's selected mode.
 */
class BackgroundSyncController(
    private val app: InstaDmApplication,
) {
    private val foregroundWatch by lazy { ForegroundRealtimeWatch(app.sessionStore) }

    fun onProcessStart() {
        if (!app.supportsBackgroundSync) return
        val plan = currentPlan(isForeground = AppVisibility.isForeground)
        applyWorkSchedule(plan.schedulePeriodicWork)
    }

    fun onForeground() = reconcile(isForeground = true, restartLive = false)

    fun onBackground() = reconcile(isForeground = false, restartLive = false)

    fun onSessionChanged() = reconcile(isForeground = AppVisibility.isForeground, restartLive = true)

    fun onModeChanged() = reconcile(isForeground = AppVisibility.isForeground, restartLive = false)

    fun onSignedOut() {
        foregroundWatch.stop()
        if (RealtimeService.isRunning) {
            RealtimeService.stop(app)
        }
        if (app.supportsBackgroundSync) {
            cancelPeriodicWork(app)
        }
    }

    fun setTyping(threadId: String, typing: Boolean) {
        val plan = currentPlan(isForeground = AppVisibility.isForeground)
        when {
            plan.runForegroundService -> RealtimeService.setTyping(threadId, typing)
            plan.runForegroundWatch -> foregroundWatch.setTyping(threadId, typing)
        }
    }

    private fun reconcile(isForeground: Boolean, restartLive: Boolean) {
        val plan = currentPlan(isForeground = isForeground)

        if (app.supportsBackgroundSync) {
            applyWorkSchedule(plan.schedulePeriodicWork)
        }

        if (plan.runForegroundService) {
            foregroundWatch.stop()
            if (isForeground) {
                if (restartLive) {
                    RealtimeService.restart(app)
                } else {
                    RealtimeService.start(app)
                }
            }
        } else if (RealtimeService.isRunning) {
            RealtimeService.stop(app)
        }

        if (plan.runForegroundWatch) {
            if (restartLive) {
                foregroundWatch.restartIfSessionChanged()
            } else {
                foregroundWatch.start()
            }
        } else {
            foregroundWatch.stop()
        }
    }

    private fun currentPlan(isForeground: Boolean): BackgroundSyncPlan = resolveBackgroundSyncPlan(
        mode = app.settings.current.backgroundSyncMode,
        hasSession = app.sessionStore.hasStoredSession(),
        supportsBackgroundSync = app.supportsBackgroundSync,
        isForeground = isForeground,
    )

    private fun applyWorkSchedule(schedule: Boolean) {
        if (schedule) {
            schedulePeriodicWork(app)
        } else {
            cancelPeriodicWork(app)
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "instadm.periodic_sync"
        private const val PERIODIC_INTERVAL_MINUTES = 15L

        internal fun schedulePeriodicWork(context: Context) {
            val request = PeriodicWorkRequestBuilder<PeriodicSyncWorker>(
                PERIODIC_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
        }

        internal fun cancelPeriodicWork(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(PERIODIC_WORK_NAME)
        }
    }
}
