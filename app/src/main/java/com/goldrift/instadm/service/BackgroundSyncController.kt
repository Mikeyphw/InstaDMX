package com.goldrift.instadm.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.data.BackgroundSyncMode
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncCoordinator
import java.util.concurrent.TimeUnit

/**
 * Coordinates live [RealtimeService], in-process [ForegroundRealtimeWatch], and
 * WorkManager periodic sync according to the user's selected mode.
 */
class BackgroundSyncController(
    private val app: InstaDmApplication,
) {
    private val foregroundWatch by lazy { ForegroundRealtimeWatch(app.sessionStore) }
    internal val adaptive by lazy { AdaptiveSyncCoordinator(app, foregroundWatch) }
    private var scheduledInterval: Long? = null

    internal fun onMessageActivity(id: String) = adaptive.recordMessage(id)
    internal fun activityGeneration(): Long = adaptive.activityGeneration
    internal fun onSentMessageActivity(epoch: Long, id: String) = adaptive.recordMessage(id, epoch)
    internal fun onRealtimeServiceQuiescent() = adaptive.serviceQuiescent()
    internal fun onRealtimeServiceUserStopped() = adaptive.userStoppedService()
    internal fun acceptsRealtimeServiceStart(): Boolean = if (adaptive.selected) adaptive.acceptsServiceStart()
        else app.settings.current.backgroundSyncMode == BackgroundSyncMode.Live

    fun onProcessStart() {
        if (!app.supportsBackgroundSync) return
        val plan = currentPlan(isForeground = AppVisibility.isForeground)
        applyWorkSchedule(plan.schedulePeriodicWork)
        if (adaptive.selected) adaptive.reconcile(AppVisibility.isForeground)
    }

    fun onForeground() = reconcile(isForeground = true, restartLive = false)

    fun onBackground() = reconcile(isForeground = false, restartLive = false)

    fun onSessionChanged() = reconcile(isForeground = AppVisibility.isForeground, restartLive = true)

    fun onModeChanged() = reconcile(isForeground = AppVisibility.isForeground, restartLive = false)

    fun onOnlineStatusChanged() = syncPresenceActive(isForeground = AppVisibility.isForeground)

    fun onSignedOut() {
        scheduledInterval = null
        adaptive.leaveMode(stopService = true)
        PresenceSubscriptions.shared.clear()
        foregroundWatch.stop()
        if (app.supportsBackgroundSync) {
            cancelPeriodicWork(app)
        }
    }

    fun setTyping(threadId: String, typing: Boolean) {
        if (adaptive.selected) {
            adaptive.setTyping(threadId, typing)
            return
        }
        val plan = currentPlan(isForeground = AppVisibility.isForeground)
        when {
            plan.runForegroundService -> RealtimeService.setTyping(threadId, typing)
            plan.runForegroundWatch -> foregroundWatch.setTyping(threadId, typing)
        }
    }

    fun requestPresence(fbids: List<Long>) {
        val fresh = PresenceSubscriptions.shared.register(fbids)
        if (fresh.isEmpty()) return
        if (RealtimeService.isRunning) {
            RealtimeService.requestPresence(fresh)
        } else {
            foregroundWatch.requestPresence(fresh)
        }
    }

    private fun reconcile(isForeground: Boolean, restartLive: Boolean) {
        val plan = currentPlan(isForeground = isForeground)

        if (app.supportsBackgroundSync) {
            applyWorkSchedule(plan.schedulePeriodicWork)
        }

        if (adaptive.selected) {
            adaptive.reconcile(isForeground, restartLive)
            return
        }
        adaptive.leaveMode()
        adaptive.afterMailboxPass { applyOrdinaryPlan(plan, isForeground, restartLive) }
    }

    private fun applyOrdinaryPlan(plan: BackgroundSyncPlan, isForeground: Boolean, restartLive: Boolean) {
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

        syncPresenceActive(isForeground = isForeground)
    }

    private fun syncPresenceActive(isForeground: Boolean) {
        val reportActive = isForeground && app.settings.current.showOnlineStatus
        PresenceSubscriptions.shared.setActive(reportActive)
        if (RealtimeService.isRunning) {
            RealtimeService.setPresenceActive(reportActive)
        } else {
            foregroundWatch.setPresenceActive(reportActive)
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
            val interval = if (adaptive.selected) app.settings.current.adaptiveSync.standbyMinutes.toLong()
                else PERIODIC_INTERVAL_MINUTES
            if (scheduledInterval != interval) {
                // UPDATE preserves the existing schedule's enqueue time. A new
                // process also restores the ordinary 15-minute interval if needed.
                schedulePeriodicWork(app, interval)
                scheduledInterval = interval
            }
        } else {
            cancelPeriodicWork(app)
            scheduledInterval = null
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "instadm.periodic_sync"
        private const val ADAPTIVE_CONTINUATION_WORK = "instadmx.adaptive_sync.continuation"
        internal const val ADAPTIVE_CONTINUATION = "instadmx_adaptive_continuation"
        private const val PERIODIC_INTERVAL_MINUTES = 15L

        internal fun schedulePeriodicWork(context: Context, intervalMinutes: Long = PERIODIC_INTERVAL_MINUTES) {
            val request = PeriodicWorkRequestBuilder<PeriodicSyncWorker>(
                intervalMinutes,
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
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
        }

        internal fun cancelPeriodicWork(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(PERIODIC_WORK_NAME)
            cancelAdaptiveContinuation(context)
        }

        internal fun scheduleAdaptiveContinuation(context: Context, delayMs: Long, append: Boolean) {
            val request = OneTimeWorkRequestBuilder<PeriodicSyncWorker>()
                .setInputData(workDataOf(ADAPTIVE_CONTINUATION to true))
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                ADAPTIVE_CONTINUATION_WORK,
                if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
        }

        internal fun cancelAdaptiveContinuation(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(ADAPTIVE_CONTINUATION_WORK)
        }
    }
}
