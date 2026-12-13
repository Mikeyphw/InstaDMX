package com.goldrift.instadm.service

import android.content.Context
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.data.AppLog
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncCoordinator
import io.github.mikeyphw.instadmx.sync.ADAPTIVE_WORK_BUDGET_MS

/**
 * Periodic WorkManager fallback when the user chooses [BackgroundSyncMode.Periodic]
 * instead of the foreground [RealtimeService].
 */
class PeriodicSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? InstaDmApplication ?: return Result.success()
        if (!app.supportsBackgroundSync ||
            !app.sessionStore.hasStoredSession() ||
            app.settings.current.backgroundSyncMode != BackgroundSyncMode.Periodic
        ) {
            return Result.success()
        }
        val adaptive = app.backgroundSync.adaptive
        val continuation = inputData.getBoolean(BackgroundSyncController.ADAPTIVE_CONTINUATION, false)
        var acquired: AdaptiveSyncCoordinator.WorkerPermit? = null
        var continueAfter: Long? = null
        return try {
            // Assign inside the non-cancellable acquisition so prompt cancellation
            // cannot discard an admitted token before the finally block owns it.
            withContext(NonCancellable) { acquired = adaptive.beginWorker(continuation) }
            val permit = acquired ?: return Result.success()
            coroutineContext.ensureActive()
            val started = SystemClock.elapsedRealtime()
            var followup = continuation
            while (adaptive.beginPass(permit, followup)) {
                val fresh = mutableSetOf<String>()
                var completed = false
                val nextDelay: Long?
                try {
                    PeriodicSyncRunner(AppPeriodicSyncBackend(app)) { message ->
                        if (message.id.isNotBlank()) fresh.add(message.id)
                    }.syncOnce()
                    completed = true
                } finally {
                    nextDelay = adaptive.finishPass(permit, fresh.takeIf { completed })
                }
                if (nextDelay == null) break
                if (SystemClock.elapsedRealtime() - started + nextDelay >= ADAPTIVE_WORK_BUDGET_MS) {
                    continueAfter = nextDelay
                    break
                }
                delay(nextDelay)
                followup = true
            }
            AppLog.i(TAG, "periodic sync completed")
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            AppLog.w(TAG, "periodic sync failed: ${error.javaClass.simpleName}")
            Result.retry()
        } finally {
            acquired?.let { adaptive.finishWorker(it, continueAfter) }
        }
    }

    private companion object {
        const val TAG = "PeriodicSyncWorker"
    }
}

private class AppPeriodicSyncBackend(
    private val app: InstaDmApplication,
) : PeriodicSyncBackend {
    override suspend fun snapshotThreads(): Map<String, ThreadSyncSnapshot> =
        app.chatStore.threadSyncSnapshots()

    override suspend fun fetchMailbox() {
        app.mailboxSync.fetchAndStore()
    }

    override suspend fun threadIdsWithUnseenPreview(limit: Int): List<String> =
        app.chatStore.threadIdsWithUnseenPreview(limit)

    override suspend fun unreadThreadIds(limit: Int): List<String> =
        app.chatStore.unreadThreadIds(limit)

    override suspend fun knownMessageIds(threadId: String): Set<String> =
        app.chatStore.knownMessageIds(threadId)

    override suspend fun fetchThread(threadId: String) {
        app.chatStore.ingestThread(app.repository.loadThread(threadId))
    }

    override suspend fun unreadIncoming(threadId: String): ThreadUnreadResult =
        app.chatStore.unreadIncomingForSync(threadId)

    override suspend fun notifyMessage(threadId: String, message: SyncIncomingMessage) {
        app.messageNotifier.postNow(
            RealtimeEvent(
                type = "message.new",
                threadId = threadId,
                message = RealtimeMessage(
                    id = message.id,
                    text = message.text,
                    senderName = message.senderName,
                    senderFbid = message.senderFbid,
                    isFromViewer = false,
                    timestampMs = message.timestampMs,
                    kind = message.kind,
                ),
            ),
        )
    }

    override suspend fun dismissReadNotifications() {
        app.messageNotifier.dismissReadNotificationsNow()
    }
}
