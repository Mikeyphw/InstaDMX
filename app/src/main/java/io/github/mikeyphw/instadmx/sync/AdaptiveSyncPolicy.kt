package io.github.mikeyphw.instadmx.sync

private const val MINUTE_MS = 60_000L
internal const val ADAPTIVE_POLL_INTERVAL_MS = MINUTE_MS
internal const val ADAPTIVE_WORK_BUDGET_MS = 7 * MINUTE_MS

/** Adaptive is an opt-in fork policy over the upstream Periodic mode. */
data class AdaptiveSyncSettings(
    val enabled: Boolean = false,
    val standbyMinutes: Int = 15,
    val quietMinutes: Int = 5,
) {
    init {
        require(standbyMinutes in standbyChoices && quietMinutes in quietChoices)
    }

    val quietMillis: Long get() = quietMinutes * MINUTE_MS

    companion object {
        val standbyChoices: List<Int> = listOf(15, 30, 60)
        val quietChoices: List<Int> = listOf(2, 5, 10, 15)

        fun fromStored(enabled: Boolean, standby: Int, quiet: Int): AdaptiveSyncSettings =
            AdaptiveSyncSettings(
                enabled = enabled,
                standbyMinutes = standby.takeIf { it in standbyChoices } ?: 15,
                quietMinutes = quiet.takeIf { it in quietChoices } ?: 5,
            )
    }
}

/** Process-local, monotonic activity window; never persisted across account/process changes. */
internal class AdaptiveSyncWindow {
    var visible = false
        private set
    private var lastActivity: Long? = null
    private val recentMessages = LinkedHashSet<String>()

    fun reset(now: Long, visible: Boolean) {
        this.visible = visible
        lastActivity = now.takeIf { visible }
        recentMessages.clear()
    }

    fun visibilityChanged(now: Long, visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        lastActivity = now
    }

    fun recordMessage(key: String, now: Long): Boolean {
        if (key.isBlank() || !recentMessages.add(key)) return false
        if (recentMessages.size > 512) recentMessages.remove(recentMessages.first())
        lastActivity = maxOf(lastActivity ?: now, now)
        return true
    }

    fun remaining(now: Long, quietMillis: Long): Long =
        lastActivity?.let { (quietMillis - (now - it).coerceAtLeast(0L)).coerceAtLeast(0L) } ?: 0L

    fun isActive(now: Long, quietMillis: Long): Boolean = visible || remaining(now, quietMillis) > 0

    fun expire(now: Long, quietMillis: Long) {
        if (!isActive(now, quietMillis)) clearActivity()
    }

    fun clearActivity() { lastActivity = null }
}

/** The main-thread coordinator owns this gate. A live handoff can preempt a sleeping
 * worker, but never a running mailbox pass. A stale worker token cannot release its successor. */
internal class AdaptiveTransportGate {
    private var sequence = 0L
    private var worker: Long? = null
    private var passRunning = false
    var liveReserved = false
        private set
    val hasWorker: Boolean get() = worker != null
    val hasPass: Boolean get() = passRunning

    fun beginWorker(): Long? {
        if (worker != null || liveReserved) return null
        return (++sequence).also { worker = it }
    }

    fun beginPass(token: Long): Boolean {
        if (worker != token || passRunning || liveReserved) return false
        passRunning = true
        return true
    }

    fun finishPass(token: Long): Boolean {
        if (worker != token || !passRunning) return false
        passRunning = false
        return true
    }

    fun finishWorker(token: Long) {
        if (worker != token) return
        passRunning = false
        worker = null
    }

    fun reserveLive(): Boolean {
        if (passRunning) return false
        liveReserved = true
        return true
    }

    fun releaseLive() { liveReserved = false }
}

internal fun nextAdaptivePollDelay(
    settings: AdaptiveSyncSettings,
    window: AdaptiveSyncWindow,
    now: Long,
    liveReserved: Boolean,
): Long? {
    if (!settings.enabled || window.visible || liveReserved) return null
    return ADAPTIVE_POLL_INTERVAL_MS.takeIf {
        window.remaining(now, settings.quietMillis) > it
    }
}
