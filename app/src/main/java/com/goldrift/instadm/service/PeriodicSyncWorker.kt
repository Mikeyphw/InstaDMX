package com.goldrift.instadm.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeMessage
import kotlinx.coroutines.CancellationException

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
            BackgroundSyncController.cancelPeriodicWork(app)
            return Result.success()
        }
        // While on screen, ForegroundRealtimeWatch already streams live updates.
        if (AppVisibility.isForeground) return Result.success()

        return try {
            PeriodicSyncRunner(AppPeriodicSyncBackend(app)).syncOnce()
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(TAG, "periodic sync failed: ${error.javaClass.simpleName}")
            Result.retry()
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
