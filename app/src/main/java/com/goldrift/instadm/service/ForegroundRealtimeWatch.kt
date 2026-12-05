package com.goldrift.instadm.service

import android.util.Log
import com.goldrift.instadm.core.mobile.WatchCallback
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
    private val sessionStore: SessionStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeEpoch = AtomicInteger()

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
                val cookies = sessionStore.readCookies()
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
        // An idle foreground watch must not overwrite the live service's status.
        if (!wanted && client == null) return
        wanted = false
        closeWatch()
        RealtimeBus.setStatus(RealtimeStatus.Stopped)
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

    private fun openWatch() {
        if (!wanted) return
        val epoch = activeEpoch.incrementAndGet()
        RealtimeBus.setStatus(RealtimeStatus.Connecting)

        val cookies = sessionStore.readCookies()
        if (cookies == null) {
            RealtimeBus.setStatus(RealtimeStatus.NoSession)
            return
        }

        try {
            val goClient = GoClient(cookies)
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
        } catch (error: Throwable) {
            RealtimeBus.setStatus(RealtimeStatus.Error)
            Log.w(TAG, "foreground watch failed to start: ${error.javaClass.simpleName}")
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
            runCatching { active.close() }
        }
    }

    private fun handleEvent(raw: String) {
        val event = RealtimeEvent.fromJson(raw) ?: return
        when (event.type) {
            "connected" -> RealtimeBus.setStatus(RealtimeStatus.Connected)
            "disconnected", "resnapshot" -> RealtimeBus.setStatus(RealtimeStatus.Reconnecting)
            "auth.error" -> RealtimeBus.setStatus(RealtimeStatus.Error)
            "watch.error" -> {
                RealtimeBus.setStatus(RealtimeStatus.Error)
                closeWatch()
            }

            "message.new", "message.admin", "message.edit", "message.delete", "message.pin",
            "read.receipt", "mark.read", "reaction.add", "reaction.remove",
            "member.join", "member.leave", "admin.change", "thread.name", "thread.image",
            "typing",
            -> RealtimeBus.publish(event)
        }
    }

    private companion object {
        const val TAG = "ForegroundRealtimeWatch"
    }
}
