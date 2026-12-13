package com.goldrift.instadm.service

import com.goldrift.instadm.core.mobile.WatchCallback
import com.goldrift.instadm.data.AppLog
import com.goldrift.instadm.data.GoClient
import com.goldrift.instadm.data.RealtimeBus
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeStatus
import com.goldrift.instadm.data.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

/**
 * In-process DGW watch used only while the app is visible in
 * [com.goldrift.instadm.data.BackgroundSyncMode.Periodic] mode. It keeps live
 * messages and typing indicators working on screen without starting a
 * foreground service or showing a persistent notification.
 */
internal class ForegroundRealtimeWatch(
    private val readCookies: () -> String?,
    private val readSyncState: () -> String?,
    private val saveSyncState: (String) -> Unit,
    private val clearSyncState: () -> Unit,
) {
    constructor(readCookies: () -> String?) : this(
        readCookies = readCookies,
        readSyncState = { null },
        saveSyncState = {},
        clearSyncState = {},
    )

    constructor(sessionStore: SessionStore) : this(
        readCookies = sessionStore::readCookies,
        readSyncState = sessionStore::readSyncState,
        saveSyncState = sessionStore::saveSyncState,
        clearSyncState = sessionStore::clearSyncState,
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeEpoch = AtomicInteger()
    private val syncState = WatchSyncStatePersistence(
        readSyncState = readSyncState,
        saveSyncState = saveSyncState,
        clearSyncState = clearSyncState,
        scope = scope,
    )

    @Volatile
    private var client: GoClient? = null

    @Volatile
    private var watchCallback: WatchCallback? = null

    @Volatile
    private var sessionCookies: String? = null

    @Volatile
    private var starting = false

    @Volatile
    private var reloading = false

    @Volatile
    private var wanted = false

    internal val isBusy: Boolean get() = wanted || client != null || starting || reloading

    fun start() {
        wanted = true
        if (client != null || starting) return
        starting = true
        scope.launch {
            try {
                openWatch()
            } finally {
                starting = false
            }
        }
    }

    fun restartIfSessionChanged() {
        wanted = true
        if (reloading) return
        reloading = true
        scope.launch {
            try {
                while (starting && wanted) {
                    delay(50.milliseconds)
                }
                if (!wanted) return@launch
                val cookies = readCookies()
                if (cookies == null) {
                    closeWatch()
                    RealtimeBus.setStatus(RealtimeStatus.NoSession)
                    return@launch
                }
                if (client != null && cookies == sessionCookies) return@launch
                closeWatch()
                start()
            } finally {
                reloading = false
            }
        }
    }

    fun stop() {
        val wasActive = wanted || client != null || starting || reloading
        wanted = false
        closeWatch()
        if (wasActive) {
            RealtimeBus.setStatus(RealtimeStatus.Stopped)
        }
    }

    /** An adaptive handoff waits for a pending start/reload to finish before starting another watch. */
    suspend fun stopAndAwait(): Boolean {
        stop()
        while (starting || reloading) {
            if (wanted) return false
            delay(25.milliseconds)
        }
        if (wanted) return false
        closeWatch()
        return true
    }

    fun setTyping(threadId: String, typing: Boolean): Boolean {
        val active = client ?: return false
        scope.launch {
            runCatching { active.setTyping(threadId, typing) }
        }
        return true
    }

    fun requestPresence(fbids: List<Long>): Boolean {
        val active = client ?: return false
        scope.launch {
            runCatching { active.requestPresence(fbids) }
        }
        return true
    }

    fun setPresenceActive(active: Boolean): Boolean {
        val goClient = client ?: return false
        scope.launch {
            runCatching { goClient.setPresenceActive(active) }
        }
        return true
    }

    private fun openWatch() {
        if (!wanted) return
        val epoch = activeEpoch.incrementAndGet()
        RealtimeBus.setStatus(RealtimeStatus.Connecting)

        val cookies = readCookies()
        if (cookies == null) {
            RealtimeBus.setStatus(RealtimeStatus.NoSession)
            return
        }

        try {
            val goClient = GoClient(cookies)
            syncState.restoreInto { goClient.loadSyncStateJson(it) }
            val callback = object : WatchCallback {
                override fun onEvent(eventJSON: String) {
                    if (activeEpoch.get() == epoch && wanted) {
                        handleEvent(eventJSON)
                    }
                }
            }
            watchCallback = callback
            sessionCookies = cookies
            client = goClient
            if (!wanted) {
                closeWatch()
                return
            }
            goClient.startWatch(callback)
            runCatching { goClient.setPresenceActive(PresenceSubscriptions.shared.isActive()) }
            val pendingPresence = PresenceSubscriptions.shared.snapshot()
            if (pendingPresence.isNotEmpty()) {
                runCatching { goClient.requestPresence(pendingPresence) }
            }
        } catch (error: Throwable) {
            RealtimeBus.setStatus(RealtimeStatus.Error)
            AppLog.w(TAG, "foreground watch failed to start: ${error.javaClass.simpleName}")
            closeWatch()
        }
    }

    private fun closeWatch() {
        activeEpoch.incrementAndGet()
        val active = client
        client = null
        watchCallback = null
        sessionCookies = null
        if (active != null) {
            runCatching { active.stopWatch() }
            syncState.flushAndStop { active.exportSyncStateJson() }
            runCatching { active.close() }
        }
    }

    private fun handleEvent(raw: String) {
        val event = RealtimeEvent.fromJson(raw) ?: return
        when (event.type) {
            "sync.state" -> client?.let { goClient ->
                syncState.onSyncStateChanged { goClient.exportSyncStateJson() }
            }
            "seq_id" -> client?.let { goClient ->
                syncState.onSeqIdAdvanced { goClient.exportSyncStateJson() }
            }
            "connected" -> RealtimeBus.setStatus(RealtimeStatus.Connected)
            "disconnected" -> RealtimeBus.setStatus(RealtimeStatus.Reconnecting)
            "resnapshot" -> {
                syncState.onResnapshot()
                RealtimeBus.setStatus(RealtimeStatus.Reconnecting)
                RealtimeBus.publish(event)
            }
            "auth.error" -> RealtimeBus.setStatus(RealtimeStatus.Error)
            "watch.error" -> {
                RealtimeBus.setStatus(RealtimeStatus.Error)
                closeWatch()
            }

            else -> if (event.shouldPublishToBus) {
                RealtimeBus.publish(event)
            }
        }
    }

    private companion object {
        const val TAG = "ForegroundRealtimeWatch"
    }
}
