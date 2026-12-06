import android.os.Build
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.service.*
import io.github.mikeyphw.instadmx.sync.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

// The real coordinator executes against a controlled platform boundary, not a real Android service.
fun main() = runBlocking {
    var elapsed = 0L
    val app = InstaDmApplication()
    app.settings.current = AppSettings(backgroundSyncMode = BackgroundSyncMode.Periodic,
        adaptiveSync = AdaptiveSyncSettings(enabled = true))
    val watch = ForegroundRealtimeWatch()
    val coordinator = AdaptiveSyncCoordinator(app, watch, Dispatchers.Unconfined, Dispatchers.Unconfined) { elapsed }
    RealtimeService.accept = coordinator::acceptsServiceStart
    Build.VERSION.SDK_INT = 33
    coordinator.reconcile(false)
    val permit = checkNotNull(coordinator.beginWorker(false))
    check(coordinator.beginPass(permit, false))
    check(coordinator.beginWorker(false) == null)
    check(coordinator.finishPass(permit, setOf("incoming")) == 60_000L)
    check(RealtimeService.starts == 0)
    elapsed += 60_000
    check(coordinator.beginPass(permit, true))
    AppVisibility.isForeground = true
    coordinator.reconcile(true)
    check(RealtimeService.starts == 0)
    check(coordinator.finishPass(permit, setOf("incoming-2")) == null)
    check(RealtimeService.starts == 1 && !watch.isBusy)
    coordinator.finishWorker(permit, null)
    AppVisibility.isForeground = false
    coordinator.reconcile(false)
    elapsed += 240_000
    coordinator.recordMessage("sent")
    elapsed += 100_000
    coordinator.reconcile(false)
    check(RealtimeService.isRunning)
    elapsed += 200_000
    coordinator.reconcile(false)
    check(!RealtimeService.isRunning)
    coordinator.serviceQuiescent()
    check(coordinator.beginWorker(true) == null)
    val oldGeneration = coordinator.activityGeneration
    coordinator.reconcile(false, sessionChanged = true)
    coordinator.recordMessage("old-account-send", oldGeneration)
    check(coordinator.beginWorker(true) == null)
    coordinator.leaveMode(true)
    app.settings.current = app.settings.current.copy(adaptiveSync = AdaptiveSyncSettings())
    val ordinary = checkNotNull(coordinator.beginWorker(false))
    check(coordinator.beginPass(ordinary, false))
    var continued = false
    coordinator.afterMailboxPass { continued = true }
    check(!continued)
    check(coordinator.finishPass(ordinary, setOf("ordinary")) == null && continued)
    coordinator.finishWorker(ordinary, null)
    println("PASS: real coordinator against JVM platform fixture; standby activity, no overlap, foreground handoff, renewal, expiry, stale-account refusal and ordinary continuation")
}
