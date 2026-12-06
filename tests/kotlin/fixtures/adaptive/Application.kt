package com.goldrift.instadm
import android.content.Intent
import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.service.RealtimeService
class InstaDmApplication {
    class Settings(var current: AppSettings)
    class Session { var stored = true; fun hasStoredSession() = stored }
    val settings = Settings(AppSettings())
    val sessionStore = Session()
    var supportsBackgroundSync = true
    fun stopService(intent: Intent): Boolean {
        check(intent.context === this && intent.target == RealtimeService::class.java)
        RealtimeService.isRunning = false
        RealtimeService.isBusy = false
        return true
    }
}
