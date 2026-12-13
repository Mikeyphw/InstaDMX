package com.goldrift.instadm

import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.data.RealtimeBus
import com.goldrift.instadm.data.RealtimeStatus
import com.goldrift.instadm.service.BackgroundSyncPlan
import com.goldrift.instadm.service.ForegroundRealtimeWatch
import com.goldrift.instadm.service.PeriodicSyncBackend
import com.goldrift.instadm.service.PeriodicSyncRunner
import com.goldrift.instadm.service.SyncIncomingMessage
import com.goldrift.instadm.service.ThreadSyncSnapshot
import com.goldrift.instadm.service.ThreadUnreadResult
import com.goldrift.instadm.service.resolveBackgroundSyncPlan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundSyncTest {
    @Test
    fun policyLiveModeRunsForegroundServiceAndCancelsPeriodicWork() {
        val foreground = resolveBackgroundSyncPlan(
            mode = BackgroundSyncMode.Live,
            hasSession = true,
            supportsBackgroundSync = true,
            isForeground = true,
        )
        val background = resolveBackgroundSyncPlan(
            mode = BackgroundSyncMode.Live,
            hasSession = true,
            supportsBackgroundSync = true,
            isForeground = false,
        )

        val expected = BackgroundSyncPlan(
            runForegroundService = true,
            runForegroundWatch = false,
            schedulePeriodicWork = false,
        )
        assertEquals(expected, foreground)
        assertEquals(expected, background)
    }

    @Test
    fun policyPeriodicModeAvoidsForegroundServiceAndUsesForegroundWatchOnlyOnScreen() {
        val foreground = resolveBackgroundSyncPlan(
            mode = BackgroundSyncMode.Periodic,
            hasSession = true,
            supportsBackgroundSync = true,
            isForeground = true,
        )
        val background = resolveBackgroundSyncPlan(
            mode = BackgroundSyncMode.Periodic,
            hasSession = true,
            supportsBackgroundSync = true,
            isForeground = false,
        )

        assertEquals(
            BackgroundSyncPlan(
                runForegroundService = false,
                runForegroundWatch = true,
                schedulePeriodicWork = true,
            ),
            foreground,
        )
        assertEquals(
            BackgroundSyncPlan(
                runForegroundService = false,
                runForegroundWatch = false,
                schedulePeriodicWork = true,
            ),
            background,
        )
    }

    @Test
    fun policyStopsEverythingWithoutSessionOrInDemo() {
        val disabled = BackgroundSyncPlan(
            runForegroundService = false,
            runForegroundWatch = false,
            schedulePeriodicWork = false,
        )

        assertEquals(
            disabled,
            resolveBackgroundSyncPlan(
                mode = BackgroundSyncMode.Live,
                hasSession = false,
                supportsBackgroundSync = true,
                isForeground = true,
            ),
        )
        assertEquals(
            disabled,
            resolveBackgroundSyncPlan(
                mode = BackgroundSyncMode.Periodic,
                hasSession = true,
                supportsBackgroundSync = false,
                isForeground = true,
            ),
        )
    }

    @Test
    fun idleForegroundWatchStopPreservesRealtimeServiceStatus() {
        RealtimeBus.setStatus(RealtimeStatus.Connected)
        try {
            val watch = ForegroundRealtimeWatch { null }
            watch.stop()
            assertEquals(RealtimeStatus.Connected, RealtimeBus.status.value)
        } finally {
            RealtimeBus.setStatus(RealtimeStatus.Stopped)
        }
    }

    @Test
    fun periodicRunnerNotifiesOnlyNewlyArrivedMessagesInOrder() = runBlocking {
        val backend = FakePeriodicSyncBackend(
            snapshots = mapOf("t1" to ThreadSyncSnapshot(lastMessageTs = 1000L, messagesSyncedAt = 1000L)),
            unseen = listOf("t1"),
            existingByThread = mapOf("t1" to setOf("m1")),
            unreadByThread = mapOf(
                "t1" to ThreadUnreadResult(
                    isMuted = false,
                    unreadIncoming = listOf(
                        msg("m3", "Second new", 3000L),
                        msg("m1", "Already seen", 1000L),
                        msg("m2", "First new", 2000L),
                    ),
                ),
            ),
        )

        val fresh = mutableListOf<String>()
        PeriodicSyncRunner(backend) { fresh += it.id }.syncOnce()
        assertEquals(listOf("m2", "m3"), fresh)

        assertEquals(listOf("t1" to "m2", "t1" to "m3"), backend.notified)
        assertEquals(1, backend.dismissCount)
    }

    @Test
    fun periodicRunnerSkipsOldHistoryForNeverSyncedThread() = runBlocking {
        val backend = FakePeriodicSyncBackend(
            snapshots = mapOf("t1" to ThreadSyncSnapshot(lastMessageTs = 2000L, messagesSyncedAt = 0L)),
            unseen = listOf("t1"),
            existingByThread = mapOf("t1" to emptySet()),
            unreadByThread = mapOf(
                "t1" to ThreadUnreadResult(
                    isMuted = false,
                    unreadIncoming = listOf(
                        msg("m1", "Old unread", 1500L),
                        msg("m2", "Previous preview", 2000L),
                        msg("m3", "Fresh message", 3000L),
                    ),
                ),
            ),
        )

        PeriodicSyncRunner(backend).syncOnce()

        assertEquals(listOf("t1" to "m3"), backend.notified)
    }

    @Test
    fun periodicRunnerDoesNotFloodOnColdEmptyCache() = runBlocking {
        val backend = FakePeriodicSyncBackend(
            snapshots = emptyMap(),
            unseen = listOf("t1"),
            existingByThread = emptyMap(),
            unreadByThread = mapOf(
                "t1" to ThreadUnreadResult(
                    isMuted = false,
                    unreadIncoming = listOf(msg("m1", "Old message", 1000L)),
                ),
            ),
        )

        val fresh = mutableListOf<String>()
        PeriodicSyncRunner(backend) { fresh += it.id }.syncOnce()
        assertTrue(fresh.isEmpty())

        assertEquals(listOf("t1"), backend.fetchedThreads)
        assertTrue(backend.notified.isEmpty())
        assertEquals(1, backend.dismissCount)
    }

    @Test
    fun periodicRunnerSilencesMutedThreadsAndReconcilesAlreadyUnreadThreads() = runBlocking {
        val backend = FakePeriodicSyncBackend(
            snapshots = mapOf(
                "muted" to ThreadSyncSnapshot(lastMessageTs = 1000L, messagesSyncedAt = 1000L),
                "stale_unread" to ThreadSyncSnapshot(lastMessageTs = 1000L, messagesSyncedAt = 1000L),
            ),
            unseen = listOf("muted"),
            unread = listOf("stale_unread", "muted"),
            existingByThread = mapOf("muted" to emptySet()),
            unreadByThread = mapOf(
                "muted" to ThreadUnreadResult(
                    isMuted = true,
                    unreadIncoming = listOf(msg("m1", "Quiet", 2000L)),
                ),
            ),
        )

        val fresh = mutableListOf<String>()
        PeriodicSyncRunner(backend) { fresh += it.id }.syncOnce()
        assertEquals(listOf("m1"), fresh)

        assertEquals(listOf("muted", "stale_unread"), backend.fetchedThreads)
        assertTrue(backend.notified.isEmpty())
        assertEquals(1, backend.dismissCount)
    }

    private fun msg(id: String, text: String, ts: Long) = SyncIncomingMessage(
        id = id,
        text = text,
        senderName = "Alex",
        senderFbid = 42L,
        timestampMs = ts,
        kind = "text",
    )

    private class FakePeriodicSyncBackend(
        private val snapshots: Map<String, ThreadSyncSnapshot>,
        private val unseen: List<String> = emptyList(),
        private val unread: List<String> = emptyList(),
        private val existingByThread: Map<String, Set<String>> = emptyMap(),
        private val unreadByThread: Map<String, ThreadUnreadResult> = emptyMap(),
    ) : PeriodicSyncBackend {
        val fetchedThreads = mutableListOf<String>()
        val notified = mutableListOf<Pair<String, String>>()
        var dismissCount = 0

        override suspend fun snapshotThreads(): Map<String, ThreadSyncSnapshot> = snapshots
        override suspend fun fetchMailbox() = Unit
        override suspend fun threadIdsWithUnseenPreview(limit: Int): List<String> = unseen.take(limit)
        override suspend fun unreadThreadIds(limit: Int): List<String> = unread.take(limit)
        override suspend fun knownMessageIds(threadId: String): Set<String> =
            existingByThread[threadId].orEmpty()
        override suspend fun fetchThread(threadId: String) {
            fetchedThreads += threadId
        }
        override suspend fun unreadIncoming(threadId: String): ThreadUnreadResult =
            unreadByThread[threadId] ?: ThreadUnreadResult(isMuted = false, unreadIncoming = emptyList())
        override suspend fun notifyMessage(threadId: String, message: SyncIncomingMessage) {
            notified += threadId to message.id
        }
        override suspend fun dismissReadNotifications() {
            dismissCount += 1
        }
    }
}
