package com.goldrift.instadm.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.service.RealtimeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class DiagnosticsStoreStats(
    val threadCount: Int = 0,
    val messageCount: Int = 0,
    val outboxPending: Int = 0,
    val outboxSending: Int = 0,
    val outboxFailed: Int = 0,
)

/**
 * Gathers redacted app/device/sync/storage state and writes shareable
 * diagnostics reports into the FileProvider-backed cache directory.
 */
class DiagnosticsCollector(
    private val app: InstaDmApplication,
    private val log: DiagnosticLog,
) {
    suspend fun collect(): DiagnosticsSnapshot = withContext(Dispatchers.IO) {
        val stats = runCatching { app.chatStore.diagnosticsStats() }
            .getOrDefault(DiagnosticsStoreStats())
        val mediaCacheBytes = directorySizeBytes(app.sessionStore.mediaCacheDir) +
            directorySizeBytes(File(app.cacheDir, IMAGE_DISK_CACHE_DIR))
        val outboxFilesBytes = directorySizeBytes(app.sessionStore.outboxDir)
        val notificationsEnabled = runCatching {
            NotificationManagerCompat.from(app).areNotificationsEnabled()
        }.getOrDefault(false)

        DiagnosticsSnapshot(
            generatedAtMs = System.currentTimeMillis(),
            appVersion = resolveAppVersion(app),
            applicationId = app.packageName,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            deviceModel = buildDeviceModel(),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            hasSession = app.hasInitialSession(),
            hasSyncState = app.sessionStore.hasSyncState(),
            backgroundSyncMode = app.settings.current.backgroundSyncMode,
            realtimeStatus = RealtimeBus.status.value,
            realtimeServiceRunning = RealtimeService.isRunning,
            notificationsEnabled = notificationsEnabled,
            threadCount = stats.threadCount,
            messageCount = stats.messageCount,
            outboxPending = stats.outboxPending,
            outboxSending = stats.outboxSending,
            outboxFailed = stats.outboxFailed,
            mediaCacheBytes = mediaCacheBytes,
            outboxFilesBytes = outboxFilesBytes,
            settings = app.settings.current,
            entries = log.entries(),
        )
    }

    suspend fun exportReportUri(snapshot: DiagnosticsSnapshot): Uri = withContext(Dispatchers.IO) {
        val exportDir = File(app.cacheDir, "diagnostics")
        val file = DiagnosticsExportWriter.writeReport(exportDir, snapshot)
        FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
    }

    fun clearLogs() {
        log.clear()
    }

    private fun resolveAppVersion(context: Context): String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val versionName = info.versionName ?: "unknown"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "$versionName ($versionCode)"
    }.getOrDefault("unknown")

    private fun buildDeviceModel(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            manufacturer.isEmpty() -> model.ifEmpty { "unknown" }
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
    }

    private fun directorySizeBytes(root: File): Long {
        if (!root.exists()) return 0L
        if (root.isFile) return root.length()
        return root.walkTopDown()
            .filter { it.isFile }
            .sumOf { runCatching { it.length() }.getOrDefault(0L) }
    }
}
