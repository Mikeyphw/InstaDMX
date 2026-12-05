package io.github.mikeyphw.instadmx.sync

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.service.AppVisibility
import com.goldrift.instadm.service.BackgroundSyncController
import com.goldrift.instadm.service.ForegroundRealtimeWatch
import com.goldrift.instadm.service.RealtimeService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Fork-owned scheduling only. The existing DGW service and periodic runner remain the
 * sole transports; the arbiter admits one network pass or a live handoff at a time. */
internal class AdaptiveSyncCoordinator(
    private val app: InstaDmApplication,
    private val watch: ForegroundRealtimeWatch,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val callbacks: CoroutineDispatcher = Dispatchers.Main,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    internal data class WorkerPermit(val token: Long, val generation: Long, val continuation: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + main)
    private val window = AdaptiveSyncWindow()
    private val gate = AdaptiveTransportGate()
    private var enabled = false
    @Volatile private var generation = 0L
    private var launchJob: Job? = null
    private var expiry: Job? = null
    private var startTimeout: Job? = null
    private var watchRetirement: Job? = null
    private var launchBlocked = false
    private var serviceRequested = false
    private var stopping = false
    private var lastPassFinished: Long? = null
    private var pendingOrdinary: (() -> Unit)? = null

    private val settings get() = app.settings.current.adaptiveSync
    val activityGeneration get() = generation
    val selected get() = app.settings.current.usesAdaptiveSync
    private val eligible get() = selected && app.supportsBackgroundSync && app.sessionStore.hasStoredSession()
    private fun now() = clock()
    private fun active() = window.isActive(now(), settings.quietMillis)

    fun reconcile(visible: Boolean, sessionChanged: Boolean = false) {
        pendingOrdinary = null
        if (!eligible) {
            leaveMode(stopService = true)
            return
        }
        if (!enabled || sessionChanged) {
            generation++
            launchJob?.cancel()
            launchJob = null
            if (serviceRequested && !RealtimeService.isRunning) stopLive()
            window.reset(now(), visible)
            enabled = true
            launchBlocked = false
            lastPassFinished = null
            if (sessionChanged && !visible) stopLive()
        } else {
            if (visible && !window.visible) launchBlocked = false
            window.visibilityChanged(now(), visible)
        }
        if (sessionChanged && visible && RealtimeService.isRunning && !stopping) {
            // Preserve the upstream reload's cookie comparison and reconnection semantics.
            RealtimeService.restart(app)
        }
        reconcileTransport()
        requestFollowupIfIdle()
    }

    fun leaveMode(stopService: Boolean = false) {
        pendingOrdinary = null
        if (enabled) generation++
        enabled = false
        expiry?.cancel()
        expiry = null
        startTimeout?.cancel()
        startTimeout = null
        watchRetirement?.cancel()
        watchRetirement = null
        launchJob?.cancel()
        launchJob = null
        window.reset(now(), false)
        launchBlocked = false
        lastPassFinished = null
        if (app.supportsBackgroundSync) BackgroundSyncController.cancelAdaptiveContinuation(app)
        if (stopService) stopLive()
        else if (!RealtimeService.isBusy) {
            serviceRequested = false
            gate.releaseLive()
        }
    }

    // A transition away from Adaptive may cancel WorkManager, but cancellation
    // is not proof that a running native mailbox request has returned.
    fun afterMailboxPass(action: () -> Unit) {
        if (gate.hasPass) pendingOrdinary = action else { pendingOrdinary = null; action() }
    }

    fun acceptsServiceStart(): Boolean {
        val allowed = enabled && eligible && active() && gate.liveReserved && !stopping
        if (allowed) {
            serviceRequested = false
            startTimeout?.cancel()
            startTimeout = null
        }
        return allowed
    }

    fun recordMessage(key: String, epoch: Long = generation) {
        scope.launch {
            if (epoch != generation || !enabled || !eligible) return@launch
            if (window.recordMessage(key, now())) {
                reconcileTransport()
                requestFollowupIfIdle()
            }
        }
    }

    fun userStoppedService() {
        if (!enabled) return
        launchBlocked = true
        window.clearActivity()
        expiry?.cancel()
        expiry = null
        stopping = true
    }

    fun serviceQuiescent() {
        scope.launch(callbacks) {
            if (RealtimeService.isBusy) return@launch
            gate.releaseLive()
            serviceRequested = false
            startTimeout?.cancel()
            val expected = stopping
            stopping = false
            if (!enabled || !eligible) return@launch
            // Unexpected termination must not cause an unattended restart loop.
            if (!expected) launchBlocked = true
            reconcileTransport()
            requestFollowupIfIdle()
        }
    }

    fun setTyping(threadId: String, typing: Boolean) {
        if (RealtimeService.isRunning && !stopping) RealtimeService.setTyping(threadId, typing)
        else watch.setTyping(threadId, typing)
    }

    private fun reconcileTransport() {
        expiry?.cancel()
        expiry = null
        if (!enabled || !eligible || !active()) {
            window.expire(now(), settings.quietMillis)
            retireWatch()
            stopLive()
            return
        }
        if (!window.visible) {
            expiry = scope.launch {
                delay(window.remaining(now(), settings.quietMillis).coerceAtLeast(1L))
                reconcileTransport()
            }
        }
        if (stopping) return
        // Android 12+ prohibits most unattended FGS starts. Keep the existing
        // WorkManager transport for that case, rather than trying to bypass it.
        val canStart = window.visible || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        if (RealtimeService.isRunning) {
            if (gate.reserveLive()) watch.stop()
            return
        }
        if (!canStart || launchBlocked) {
            if (window.visible && !RealtimeService.isBusy && !serviceRequested) {
                if (watchRetirement?.isActive != true && gate.reserveLive()) watch.start()
            } else retireWatch()
            return
        }
        if (RealtimeService.isBusy || serviceRequested || launchJob?.isActive == true || watchRetirement?.isActive == true || !gate.reserveLive()) return
        launchJob = scope.launch(start = CoroutineStart.LAZY) {
            val epoch = generation
            val stopped = withTimeoutOrNull(5_000L) { watch.stopAndAwait() } == true
            if (epoch != generation || !enabled || !eligible || !active() || stopping) {
                if (!RealtimeService.isBusy) gate.releaseLive()
                return@launch
            }
            if (!stopped || (!window.visible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)) {
                launchBlocked = true
                if (window.visible && gate.reserveLive()) watch.start()
                else {
                    launchJob = null
                    retireWatch()
                    requestFollowupIfIdle()
                }
                return@launch
            }
            serviceRequested = true
            try {
                RealtimeService.start(app)
                startTimeout = scope.launch {
                    delay(10_000L)
                    if (serviceRequested) {
                        launchBlocked = true
                        stopLive()
                        reconcileTransport()
                        requestFollowupIfIdle()
                    }
                }
            } catch (error: IllegalStateException) {
                liveStartFailed(error)
            } catch (error: SecurityException) {
                liveStartFailed(error)
            }
        }
        launchJob?.start()
    }

    private fun liveStartFailed(error: RuntimeException) {
        Log.w(TAG, "adaptive live start unavailable: ${error.javaClass.simpleName}")
        serviceRequested = false
        launchBlocked = true
        if (!RealtimeService.isBusy) gate.releaseLive()
        if (window.visible && !RealtimeService.isBusy && gate.reserveLive()) watch.start()
        else requestFollowupIfIdle()
    }

    private fun retireWatch() {
        if (!watch.isBusy) {
            if (!RealtimeService.isBusy && !serviceRequested && launchJob?.isActive != true) gate.releaseLive()
            return
        }
        if (watchRetirement?.isActive == true) return
        watchRetirement = scope.launch(start = CoroutineStart.LAZY) {
            watch.stopAndAwait()
            if (!RealtimeService.isBusy && !serviceRequested && launchJob?.isActive != true) gate.releaseLive()
            watchRetirement = null
            if (enabled && eligible) {
                reconcileTransport()
                requestFollowupIfIdle()
            }
        }
        watchRetirement?.start()
    }

    private fun stopLive() {
        startTimeout?.cancel()
        startTimeout = null
        launchJob?.cancel()
        launchJob = null
        if (RealtimeService.isBusy || serviceRequested) {
            stopping = true
            app.stopService(Intent(app, RealtimeService::class.java))
        }
        if (!RealtimeService.isBusy) {
            stopping = false
            serviceRequested = false
            if (!watch.isBusy) gate.releaseLive()
        }
    }

    private fun canPoll(continuation: Boolean): Boolean {
        if (!app.supportsBackgroundSync || !app.sessionStore.hasStoredSession() ||
            app.settings.current.backgroundSyncMode != BackgroundSyncMode.Periodic ||
            RealtimeService.isBusy || gate.liveReserved) return false
        if (!selected) return !continuation
        if (AppVisibility.isForeground || watch.isBusy) return false
        return !continuation || (enabled && eligible && active())
    }

    suspend fun beginWorker(continuation: Boolean): WorkerPermit? = withContext(main) {
        if (!canPoll(continuation)) return@withContext null
        gate.beginWorker()?.let { WorkerPermit(it, generation, continuation) }
    }

    suspend fun beginPass(permit: WorkerPermit, followup: Boolean): Boolean = withContext(main) {
        if (!canPoll(permit.continuation || followup) || permit.generation != generation) return@withContext false
        // Two WorkManager requests may become eligible together; do not issue
        // consecutive rapid checks just because a different request woke up.
        if (selected && lastPassFinished?.let { now() - it < ADAPTIVE_POLL_INTERVAL_MS } == true) return@withContext false
        gate.beginPass(permit.token)
    }

    suspend fun finishPass(permit: WorkerPermit, fresh: Set<String>?): Long? =
        withContext(NonCancellable + main) {
            if (!gate.finishPass(permit.token)) return@withContext null
            pendingOrdinary?.let { pendingOrdinary = null; it() }
            if (enabled && eligible) {
                if (permit.generation == generation && fresh != null) {
                    val elapsed = now()
                    lastPassFinished = elapsed
                    fresh.forEach { window.recordMessage(it, elapsed) }
                }
                reconcileTransport()
            }
            if (fresh == null || !enabled || !eligible || permit.generation != generation || RealtimeService.isBusy) null
            else nextAdaptivePollDelay(settings, window, now(), gate.liveReserved)
        }

    suspend fun finishWorker(permit: WorkerPermit, continueAfter: Long?) =
        withContext(NonCancellable + main) {
            gate.finishWorker(permit.token)
            if (!gate.hasPass) pendingOrdinary?.let { pendingOrdinary = null; it() }
            if (enabled && eligible) {
                reconcileTransport()
                if (continueAfter != null && permit.generation == generation && canPoll(true)) {
                    BackgroundSyncController.scheduleAdaptiveContinuation(app, continueAfter, permit.continuation)
                }
            }
        }

    private fun requestFollowupIfIdle() {
        if (!enabled || !eligible || gate.hasWorker || RealtimeService.isBusy || !canPoll(true)) return
        val delay = nextAdaptivePollDelay(settings, window, now(), gate.liveReserved) ?: return
        BackgroundSyncController.scheduleAdaptiveContinuation(app, delay, false)
    }

    private companion object { const val TAG = "AdaptiveSync" }
}
