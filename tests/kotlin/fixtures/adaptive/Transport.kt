package com.goldrift.instadm.service
import com.goldrift.instadm.InstaDmApplication
object AppVisibility { var isForeground = false }
class ForegroundRealtimeWatch {
    var isBusy = false
    fun start() { isBusy = true }
    fun stop() { isBusy = false }
    suspend fun stopAndAwait(): Boolean { stop(); return true }
    fun setTyping(threadId: String, typing: Boolean) = isBusy && threadId.isNotBlank() && typing
}
class RealtimeService {
    companion object {
        var isRunning = false
        var isBusy = false
        var starts = 0
        var accept: (() -> Boolean)? = null
        var reject = false
        fun start(app: InstaDmApplication) {
            check(app.sessionStore.hasStoredSession())
            if (reject) throw IllegalStateException("fixture background restriction")
            check(accept?.invoke() == true)
            starts++; isRunning = true; isBusy = true
        }
        fun restart(app: InstaDmApplication) { check(app.sessionStore.hasStoredSession()) }
        fun setTyping(threadId: String, typing: Boolean) = threadId.isNotBlank() && typing
    }
}
object BackgroundSyncController {
    val delays = mutableListOf<Long>()
    fun cancelAdaptiveContinuation(app: InstaDmApplication) { check(app.supportsBackgroundSync); delays.clear() }
    fun scheduleAdaptiveContinuation(app: InstaDmApplication, delay: Long, append: Boolean) {
        check(app.sessionStore.hasStoredSession())
        if (!append) delays.clear()
        delays.add(delay)
    }
}
