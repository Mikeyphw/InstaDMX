package com.goldrift.instadm.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class DiagnosticsSnapshot(
    val generatedAtMs: Long,
    val appVersion: String,
    val applicationId: String,
    val androidVersion: String,
    val deviceModel: String,
    val supportedAbis: List<String>,
    val hasSession: Boolean,
    val hasSyncState: Boolean,
    val backgroundSyncMode: BackgroundSyncMode,
    val realtimeStatus: RealtimeStatus,
    val realtimeServiceRunning: Boolean,
    val notificationsEnabled: Boolean,
    val threadCount: Int,
    val messageCount: Int,
    val outboxPending: Int,
    val outboxSending: Int,
    val outboxFailed: Int,
    val mediaCacheBytes: Long,
    val outboxFilesBytes: Long,
    val settings: AppSettings,
    val entries: List<DiagnosticEntry>,
)

object DiagnosticsReportFormatter {
    fun format(snapshot: DiagnosticsSnapshot): String = buildString {
        appendLine("InstaDM Diagnostics Report")
        appendLine("Generated: ${formatUtcIso(snapshot.generatedAtMs)}")
        appendLine("Note: Cookies, message contents, usernames, and account/thread IDs are omitted or redacted.")
        appendLine()

        appendLine("[App & Device]")
        appendLine("App version: ${snapshot.appVersion}")
        appendLine("Application ID: ${snapshot.applicationId}")
        appendLine("OS: ${snapshot.androidVersion}")
        appendLine("Device: ${snapshot.deviceModel}")
        appendLine("ABIs: ${snapshot.supportedAbis.joinToString(", ").ifEmpty { "unknown" }}")
        appendLine()

        appendLine("[Sync & Connection]")
        appendLine("Session stored: ${yesNo(snapshot.hasSession)}")
        appendLine("Sync state saved: ${yesNo(snapshot.hasSyncState)}")
        appendLine("Background sync mode: ${snapshot.backgroundSyncMode.name}")
        appendLine("Realtime status: ${snapshot.realtimeStatus.name}")
        appendLine("Foreground service running: ${yesNo(snapshot.realtimeServiceRunning)}")
        appendLine("Notifications enabled: ${yesNo(snapshot.notificationsEnabled)}")
        appendLine()

        appendLine("[Storage & Queue]")
        appendLine("Threads cached: ${snapshot.threadCount}")
        appendLine("Messages cached: ${snapshot.messageCount}")
        appendLine(
            "Outbox: pending=${snapshot.outboxPending}, " +
                "sending=${snapshot.outboxSending}, " +
                "failed=${snapshot.outboxFailed}",
        )
        appendLine("Media cache: ${formatBytes(snapshot.mediaCacheBytes)}")
        appendLine("Outbox files: ${formatBytes(snapshot.outboxFilesBytes)}")
        appendLine()

        appendLine("[Settings]")
        appendLine("Theme: ${snapshot.settings.themeMode.name}")
        appendLine("Dynamic color: ${yesNo(snapshot.settings.dynamicColor)}")
        appendLine("Send typing indicators: ${yesNo(snapshot.settings.sendTypingIndicators)}")
        appendLine("Send read receipts: ${yesNo(snapshot.settings.sendReadReceipts)}")
        appendLine("Show online status: ${yesNo(snapshot.settings.showOnlineStatus)}")
        appendLine("Notification previews: ${yesNo(snapshot.settings.showNotificationPreviews)}")
        appendLine("Voice background playback: ${yesNo(snapshot.settings.voiceBackgroundPlayback)}")
        appendLine("Auto-check updates: ${yesNo(snapshot.settings.autoCheckUpdates)}")
        appendLine()

        appendLine("[Recent Events (${snapshot.entries.size})]")
        if (snapshot.entries.isEmpty()) {
            appendLine("(none)")
        } else {
            for (entry in snapshot.entries) {
                val ts = formatUtcIso(entry.timestampMs)
                val redacted = DiagnosticsRedactor.redact(entry.message)
                appendLine("$ts ${entry.level.code}/${entry.tag}: $redacted")
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatUtcIso(timestampMs: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return formatter.format(Date(timestampMs))
    }

    internal fun formatFileTimestamp(timestampMs: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return formatter.format(Date(timestampMs))
    }

    private fun yesNo(value: Boolean): String = if (value) "yes" else "no"
}

object DiagnosticsExportWriter {
    private const val FILE_PREFIX = "instadm-diagnostics-"
    private const val FILE_SUFFIX = ".txt"

    fun writeReport(exportDir: File, snapshot: DiagnosticsSnapshot): File {
        exportDir.mkdirs()
        exportDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(FILE_PREFIX) && it.name.endsWith(FILE_SUFFIX) }
            ?.forEach { runCatching { it.delete() } }

        val filename = "$FILE_PREFIX${DiagnosticsReportFormatter.formatFileTimestamp(snapshot.generatedAtMs)}$FILE_SUFFIX"
        val file = File(exportDir, filename)
        file.writeText(DiagnosticsReportFormatter.format(snapshot), Charsets.UTF_8)
        return file
    }
}
