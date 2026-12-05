package com.goldrift.instadm.service

import kotlinx.coroutines.CancellationException

private const val PERIODIC_SYNC_THREAD_LIMIT = 20

data class ThreadSyncSnapshot(
    val lastMessageTs: Long,
    val messagesSyncedAt: Long,
)

data class SyncIncomingMessage(
    val id: String,
    val text: String,
    val senderName: String,
    val senderFbid: Long,
    val timestampMs: Long,
    val kind: String,
)

data class ThreadUnreadResult(
    val isMuted: Boolean,
    val unreadIncoming: List<SyncIncomingMessage>,
)

interface PeriodicSyncBackend {
    suspend fun snapshotThreads(): Map<String, ThreadSyncSnapshot>
    suspend fun fetchMailbox()
    suspend fun threadIdsWithUnseenPreview(limit: Int): List<String>
    suspend fun unreadThreadIds(limit: Int): List<String>
    suspend fun knownMessageIds(threadId: String): Set<String>
    suspend fun fetchThread(threadId: String)
    suspend fun unreadIncoming(threadId: String): ThreadUnreadResult
    suspend fun notifyMessage(threadId: String, message: SyncIncomingMessage)
    suspend fun dismissReadNotifications()
}

/**
 * Polls the mailbox and unread threads once, notifying only genuinely new
 * incoming messages since the previous cached state.
 */
class PeriodicSyncRunner(
    private val backend: PeriodicSyncBackend,
    private val onFreshMessage: (SyncIncomingMessage) -> Unit = {},
) {
    suspend fun syncOnce(limit: Int = PERIODIC_SYNC_THREAD_LIMIT) {
        val before = backend.snapshotThreads()
        // Never flood notifications on a cold empty cache.
        val allowNotifications = before.isNotEmpty()

        backend.fetchMailbox()

        val unseen = backend.threadIdsWithUnseenPreview(limit)
        val unread = backend.unreadThreadIds(limit)
        val fetched = LinkedHashSet<String>()

        for (threadId in unseen) {
            if (fetched.size >= limit) break
            if (!fetched.add(threadId)) continue
            val existingIds = if (allowNotifications) {
                backend.knownMessageIds(threadId)
            } else {
                emptySet()
            }
            try {
                backend.fetchThread(threadId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                continue
            }
            if (!allowNotifications) continue

            val result = backend.unreadIncoming(threadId)
            val previous = before[threadId]
            val cutoffTs = if (previous != null && previous.messagesSyncedAt == 0L) {
                previous.lastMessageTs
            } else {
                Long.MIN_VALUE
            }
            val fresh = result.unreadIncoming
                .filter { it.id !in existingIds && it.timestampMs > cutoffTs }
                .sortedWith(compareBy<SyncIncomingMessage> { it.timestampMs }.thenBy { it.id })
            for (message in fresh) {
                onFreshMessage(message)
                if (!result.isMuted) backend.notifyMessage(threadId, message)
            }
        }

        // Refetch already-unread threads to pick up reads made on other devices.
        for (threadId in unread) {
            if (fetched.size >= limit) break
            if (!fetched.add(threadId)) continue
            try {
                backend.fetchThread(threadId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Best effort; the next poll retries.
            }
        }

        backend.dismissReadNotifications()
    }
}
