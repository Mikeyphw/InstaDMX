package com.goldrift.instadm.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.MainActivity
import com.goldrift.instadm.R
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps the DGW watch loop alive while the UI is not visible. The service owns
 * its own Go client and publishes events into [RealtimeBus]; the process-scoped
 * [MessageNotifier] consumes them to post per-conversation notifications.
 */
class RealtimeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeEpoch = AtomicInteger()
    private val syncState by lazy {
        val store = sharedSessionStore()
        WatchSyncStatePersistence(
            readSyncState = store::readSyncState,
            saveSyncState = store::saveSyncState,
            clearSyncState = store::clearSyncState,
            scope = serviceScope,
        )
    }

    @Volatile
    private var client: GoClient? = null

    @Volatile
    private var watchCallback: WatchCallback? = null

    @Volatile
    private var starting = false

    @Volatile
    private var reloading = false

    @Volatile
    private var sessionCookies: String? = null

    @Volatile
    private var destroyed = false

    @Volatile
    private var keepStatusOnDestroy = false

    @Volatile
    private var lastStatusText: String? = null

    override fun onCreate() {
        super.onCreate()
        destroyed = false
        active = this
        NotificationChannels.ensure(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = (application as? InstaDmApplication)?.backgroundSync
        if (intent?.action == ACTION_STOP) {
            controller?.onRealtimeServiceUserStopped()
            keepStatusOnDestroy = false
            if (!foregroundWatchOwnsStatus()) RealtimeBus.setStatus(RealtimeStatus.Stopped)
            stopSelf()
            return START_NOT_STICKY
        }

        if (controller?.acceptsRealtimeServiceStart() == false) {
            stopSelf()
            return START_NOT_STICKY
        }
        keepStatusOnDestroy = false
        val initialText = lastStatusText ?: getString(R.string.realtime_connecting)
        startForegroundNow(initialText)
        if (intent?.action == ACTION_RESTART) {
            reloadWatchIfSessionChanged()
        } else {
            requestWatch()
        }
        return if (controller?.adaptive?.selected == true) START_NOT_STICKY else START_STICKY
    }

    override fun onDestroy() {
        retiring.incrementAndGet()
        destroyed = true
        serviceScope.cancel()
        stopWatch()
        if (active === this) {
            active = null
        }
        if (!keepStatusOnDestroy && !foregroundWatchOwnsStatus()) {
            RealtimeBus.setStatus(RealtimeStatus.Stopped)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        AppLog.i(TAG, "service destroyed")
        val controller = (application as? InstaDmApplication)?.backgroundSync
        serviceScope.coroutineContext[Job]!!.invokeOnCompletion {
            retiring.decrementAndGet()
            controller?.onRealtimeServiceQuiescent()
        }
        super.onDestroy()
    }

    private fun requestWatch() {
        if (client != null || starting || destroyed) return
        starting = true
        serviceScope.launch {
            try {
                startWatch()
            } finally {
                starting = false
            }
        }
    }

    /**
     * The UI asks for a reload when the user presses refresh and may have
     * replaced cookies.json. Reconnect only when the file actually changed;
     * an unchanged file leaves the healthy watch alone.
     */
    private fun reloadWatchIfSessionChanged() {
        if (reloading || destroyed) return
        reloading = true
        serviceScope.launch {
            try {
                // Let an in-flight start finish so its client and cookies are
                // visible to this check.
                while (starting && !destroyed) {
                    delay(50)
                }

                val cookies = sharedSessionStore().readCookies()
                if (cookies == null) {
                    stopWatch()
                    keepStatusOnDestroy = true
                    RealtimeBus.setStatus(RealtimeStatus.NoSession)
                    updateForeground(getString(R.string.realtime_no_session))
                    AppLog.i(TAG, "no session file; stopping service")
                    stopSelf()
                    return@launch
                }

                if (client != null && cookies == sessionCookies) {
                    AppLog.i(TAG, "session unchanged; keeping watch")
                    return@launch
                }

                stopWatch()
                requestWatch()
            } finally {
                reloading = false
            }
        }
    }

    private fun foregroundWatchOwnsStatus(): Boolean {
        val app = application as? InstaDmApplication ?: return false
        return resolveBackgroundSyncPlan(
            mode = app.settings.current.backgroundSyncMode,
            hasSession = app.sessionStore.hasStoredSession(),
            supportsBackgroundSync = app.supportsBackgroundSync,
            isForeground = AppVisibility.isForeground,
        ).runForegroundWatch
    }

    private fun sharedSessionStore(): SessionStore =
        (application as? InstaDmApplication)?.sessionStore ?: SessionStore(this)

    private fun startWatch() {
        if (destroyed) return

        val epoch = activeEpoch.incrementAndGet()
        RealtimeBus.setStatus(RealtimeStatus.Connecting)
        updateForeground(getString(R.string.realtime_connecting))

        val cookies = sharedSessionStore().readCookies()
        if (cookies == null) {
            keepStatusOnDestroy = true
            RealtimeBus.setStatus(RealtimeStatus.NoSession)
            updateForeground(getString(R.string.realtime_no_session))
            AppLog.i(TAG, "no session file; stopping service")
            stopSelf()
            return
        }

        try {
            val goClient = GoClient(cookies)
            syncState.restoreInto { goClient.loadSyncStateJson(it) }
            val callback = object : WatchCallback {
                override fun onEvent(eventJSON: String) {
                    if (activeEpoch.get() == epoch) {
                        handleEvent(eventJSON)
                    }
                }
            }
            watchCallback = callback
            sessionCookies = cookies
            client = goClient
            if (destroyed) {
                stopWatch()
                return
            }
            goClient.startWatch(callback)
            runCatching { goClient.setPresenceActive(PresenceSubscriptions.shared.isActive()) }
            val pendingPresence = PresenceSubscriptions.shared.snapshot()
            if (pendingPresence.isNotEmpty()) {
                runCatching { goClient.requestPresence(pendingPresence) }
            }
            AppLog.i(TAG, "watch started")
        } catch (error: Throwable) {
            keepStatusOnDestroy = true
            RealtimeBus.setStatus(RealtimeStatus.Error)
            updateForeground(getString(R.string.realtime_error))
            AppLog.w(TAG, "watch failed to start: ${error.javaClass.simpleName}")
            stopWatch()
            stopSelf()
        }
    }

    private fun stopWatch() {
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
        if (event.type != "seq_id" && event.type != "sync.state" && event.type != "presence") {
            AppLog.i(TAG, "event ${event.type}")
        }

        when (event.type) {
            "sync.state" -> {
                client?.let { goClient ->
                    syncState.onSyncStateChanged { goClient.exportSyncStateJson() }
                }
            }

            "seq_id" -> {
                client?.let { goClient ->
                    syncState.onSeqIdAdvanced { goClient.exportSyncStateJson() }
                }
            }

            "connected" -> {
                RealtimeBus.setStatus(RealtimeStatus.Connected)
                updateForeground(getString(R.string.realtime_connected))
            }

            "disconnected" -> {
                RealtimeBus.setStatus(RealtimeStatus.Reconnecting)
                updateForeground(getString(R.string.realtime_reconnecting))
            }

            "resnapshot" -> {
                syncState.onResnapshot()
                RealtimeBus.setStatus(RealtimeStatus.Reconnecting)
                updateForeground(getString(R.string.realtime_reconnecting))
                RealtimeBus.publish(event)
            }

            "auth.error" -> {
                RealtimeBus.setStatus(RealtimeStatus.Error)
                updateForeground(getString(R.string.realtime_error))
            }

            "watch.error" -> {
                keepStatusOnDestroy = true
                RealtimeBus.setStatus(RealtimeStatus.Error)
                updateForeground(getString(R.string.realtime_error))
                AppLog.w(TAG, "watch stopped with an error")
                stopSelf()
            }

            else -> if (event.shouldPublishToBus) {
                RealtimeBus.publish(event)
                if (event.type == "message.new") {
                    event.message?.id?.let { (application as? InstaDmApplication)?.backgroundSync?.onMessageActivity(it) }
                }
            }
        }
    }

    private fun startForegroundNow(text: String) {
        lastStatusText = text
        val type = when {
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        ServiceCompat.startForeground(
            this,
            FOREGROUND_ID,
            buildStatusNotification(text),
            type,
        )
    }

    private fun updateForeground(text: String) {
        if (lastStatusText == text) return
        lastStatusText = text
        getSystemService(NotificationManager::class.java)
            .notify(FOREGROUND_ID, buildStatusNotification(text))
    }

    private fun buildStatusNotification(text: String): Notification =
        NotificationCompat.Builder(this, NotificationChannels.STATUS)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(appPendingIntent(0))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, getString(R.string.realtime_stop), stopPendingIntent())
            .build()

    private fun appPendingIntent(requestCode: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun stopPendingIntent(): PendingIntent {
        val intent = Intent(this, RealtimeService::class.java).setAction(ACTION_STOP)
        return PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val TAG = "RealtimeService"
        private const val ACTION_START = "com.goldrift.instadm.action.START_REALTIME"
        private const val ACTION_RESTART = "com.goldrift.instadm.action.RESTART_REALTIME"
        private const val ACTION_STOP = "com.goldrift.instadm.action.STOP_REALTIME"
        private const val FOREGROUND_ID = 1001
        private const val STOP_REQUEST_CODE = 1002

        fun start(context: Context) {
            val intent = Intent(context, RealtimeService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Recreates the watch only if cookies.json changed, so a replaced
         * session is picked up without reconnecting on every refresh tap.
         * Call this from a foreground UI action.
         */
        fun restart(context: Context) {
            val intent = Intent(context, RealtimeService::class.java).setAction(ACTION_RESTART)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Drops the watch socket; used when the session is discarded. */
        fun stop(context: Context) {
            val intent = Intent(context, RealtimeService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        /**
         * Sends a typing signal on the watch socket. The typing sockets belong to
         * the service's client, so a stopped service drops the signal; typing is
         * transient and must never fail a send.
         */
        fun setTyping(threadId: String, typing: Boolean) {
            val service = active ?: return
            val goClient = service.client ?: return
            service.serviceScope.launch {
                runCatching { goClient.setTyping(threadId, typing) }
            }
        }

        /**
         * Registers FBIDs for presence updates on the service's watch socket.
         * Recorded in [PresenceSubscriptions] so a starting or restarted watch
         * replays them once its client is ready.
         */
        fun requestPresence(fbids: List<Long>) {
            PresenceSubscriptions.shared.register(fbids)
            if (fbids.isEmpty()) return
            val service = active ?: return
            val goClient = service.client ?: return
            service.serviceScope.launch {
                runCatching { goClient.requestPresence(fbids) }
            }
        }

        fun setPresenceActive(active: Boolean) {
            PresenceSubscriptions.shared.setActive(active)
            val service = this.active ?: return
            val goClient = service.client ?: return
            service.serviceScope.launch {
                runCatching { goClient.setPresenceActive(active) }
            }
        }

        @Volatile
        private var active: RealtimeService? = null

        private val retiring = AtomicInteger()

        val isRunning: Boolean
            get() = active != null

        internal val isBusy: Boolean
            get() = isRunning || retiring.get() != 0
    }
}
