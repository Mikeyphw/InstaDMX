package com.goldrift.instadm.demo

import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.data.DiagnosticLevel
import com.goldrift.instadm.data.ProtocolApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Demo entry point. It uses the real app shell and Room store but replaces the
 * Go protocol with local data, and starts the outbox so sends resolve offline.
 * Realtime is deliberately never started.
 */
class DemoApplication : InstaDmApplication() {
    private val demoScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val demoSeeder by lazy { DemoSeeder(chatStore) }

    override val repository: ProtocolApi by lazy {
        DemoProtocol(this, chatStore, demoSeeder, demoScope)
    }

    override val requestsNotificationPermission: Boolean = false

    override val supportsBackgroundSync: Boolean = false

    override fun hasInitialSession(): Boolean = true

    override fun onCreate() {
        super.onCreate()
        demoScope.launch {
            resetDemoData()
            outbox.start()
        }
    }

    /** Wipes and reseeds the demo database on launch and before screenshot runs. */
    suspend fun resetDemoData() {
        outbox.clear()
        demoSeeder.reset()
        diagnosticLog.clear()
        diagnosticLog.record(DiagnosticLevel.Info, "DemoApp", "offline demo session initialized")
        diagnosticLog.record(DiagnosticLevel.Info, "DemoSeeder", "seeded fictional threads and media")
        diagnosticLog.record(DiagnosticLevel.Info, "Outbox", "local send queue ready")
    }

    /** Screenshot runs also start from default settings so captures stay stable. */
    suspend fun resetForScreenshots() {
        settings.reset()
        resetDemoData()
    }

    /** Fires a fictional incoming message so the in-app banner can be captured. */
    suspend fun simulateIncoming(threadId: String, text: String) {
        (repository as DemoProtocol).simulateIncoming(threadId, text)
    }

    /** Applies a group rename delivered by another admin, offline. */
    suspend fun simulateThreadName(threadId: String, title: String) {
        (repository as DemoProtocol).simulateThreadName(threadId, title)
    }

    /** Applies a group photo change delivered by another admin, offline. */
    suspend fun simulateThreadImage(threadId: String, imageUrl: String) {
        (repository as DemoProtocol).simulateThreadImage(threadId, imageUrl)
    }
}
