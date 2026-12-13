package com.goldrift.instadm

import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.data.DiagnosticEntry
import com.goldrift.instadm.data.DiagnosticLevel
import com.goldrift.instadm.data.DiagnosticsExportWriter
import com.goldrift.instadm.data.DiagnosticsReportFormatter
import com.goldrift.instadm.data.DiagnosticsSnapshot
import com.goldrift.instadm.data.RealtimeStatus
import com.goldrift.instadm.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagnosticsReportTest {
    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun formatsSnapshotWithRedactedEventsAndReadableSizes() {
        val snapshot = DiagnosticsSnapshot(
            generatedAtMs = 1_733_659_200_000L, // 2024-12-08T12:00:00Z
            appVersion = "1.4.0 (10400)",
            applicationId = "com.goldrift.instadm",
            androidVersion = "Android 15 (API 35)",
            deviceModel = "Google Pixel 8",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            hasSession = true,
            hasSyncState = true,
            backgroundSyncMode = BackgroundSyncMode.Live,
            realtimeStatus = RealtimeStatus.Connected,
            realtimeServiceRunning = true,
            notificationsEnabled = true,
            threadCount = 14,
            messageCount = 420,
            outboxPending = 1,
            outboxSending = 0,
            outboxFailed = 2,
            mediaCacheBytes = 2_621_440L, // 2.5 MB
            outboxFilesBytes = 1_536L, // 1.5 KB
            settings = AppSettings(
                themeMode = ThemeMode.Dark,
                dynamicColor = false,
                sendTypingIndicators = true,
                sendReadReceipts = false,
                showNotificationPreviews = true,
                backgroundSyncMode = BackgroundSyncMode.Live,
                voiceBackgroundPlayback = true,
                autoCheckUpdates = false,
            ),
            entries = listOf(
                DiagnosticEntry(
                    timestampMs = 1_733_659_140_000L, // 2024-12-08T11:59:00Z
                    level = DiagnosticLevel.Info,
                    tag = "RealtimeService",
                    message = "watch started",
                ),
                DiagnosticEntry(
                    timestampMs = 1_733_659_195_000L, // 2024-12-08T11:59:55Z
                    level = DiagnosticLevel.Warn,
                    tag = "Outbox",
                    message = "send failed for sessionid=leak_secret",
                ),
            ),
        )

        val report = DiagnosticsReportFormatter.format(snapshot)

        assertTrue(report.contains("Generated: 2024-12-08T12:00:00Z"))
        assertTrue(report.contains("App version: 1.4.0 (10400)"))
        assertTrue(report.contains("Device: Google Pixel 8"))
        assertTrue(report.contains("Realtime status: Connected"))
        assertTrue(report.contains("Threads cached: 14"))
        assertTrue(report.contains("Messages cached: 420"))
        assertTrue(report.contains("Outbox: pending=1, sending=0, failed=2"))
        assertTrue(report.contains("Media cache: 2.5 MB"))
        assertTrue(report.contains("Outbox files: 1.5 KB"))
        assertTrue(report.contains("2024-12-08T11:59:00Z I/RealtimeService: watch started"))
        assertTrue(report.contains("2024-12-08T11:59:55Z W/Outbox: send failed for sessionid=[REDACTED]"))
        assertFalse(report.contains("leak_secret"))
    }

    @Test
    fun exportWriterWritesTimestampedFileAndPrunesStaleExports() {
        val dir = File(tempFolder.root, "diagnostics").apply { mkdirs() }
        val stale = File(dir, "instadm-diagnostics-20240101-000000.txt").apply {
            writeText("old")
        }
        val snapshot = DiagnosticsSnapshot(
            generatedAtMs = 1_733_659_200_000L,
            appVersion = "1.4.0 (10400)",
            applicationId = "com.goldrift.instadm",
            androidVersion = "Android 15 (API 35)",
            deviceModel = "Google Pixel 8",
            supportedAbis = listOf("arm64-v8a"),
            hasSession = false,
            hasSyncState = false,
            backgroundSyncMode = BackgroundSyncMode.Periodic,
            realtimeStatus = RealtimeStatus.Stopped,
            realtimeServiceRunning = false,
            notificationsEnabled = false,
            threadCount = 0,
            messageCount = 0,
            outboxPending = 0,
            outboxSending = 0,
            outboxFailed = 0,
            mediaCacheBytes = 0L,
            outboxFilesBytes = 0L,
            settings = AppSettings(),
            entries = emptyList(),
        )

        val exported = DiagnosticsExportWriter.writeReport(dir, snapshot)

        assertFalse(stale.exists())
        assertEquals("instadm-diagnostics-20241208-120000.txt", exported.name)
        assertTrue(exported.isFile)
        assertTrue(exported.readText().contains("Recent Events (0)"))
        assertTrue(exported.readText().contains("(none)"))
    }
}
