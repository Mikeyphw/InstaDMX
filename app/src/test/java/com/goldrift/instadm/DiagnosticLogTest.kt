package com.goldrift.instadm

import com.goldrift.instadm.data.DiagnosticLevel
import com.goldrift.instadm.data.DiagnosticLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagnosticLogTest {
    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun evictsOldestEntriesWhenCapacityIsExceeded() {
        var now = 1_700_000_000_000L
        val log = DiagnosticLog(maxEntries = 3, clock = { now++ })

        log.record(DiagnosticLevel.Info, "Sync", "first")
        log.record(DiagnosticLevel.Info, "Sync", "second")
        log.record(DiagnosticLevel.Warn, "Sync", "third")
        log.record(DiagnosticLevel.Error, "Sync", "fourth")

        val entries = log.entries()
        assertEquals(3, entries.size)
        assertEquals(listOf("second", "third", "fourth"), entries.map { it.message })
    }

    @Test
    fun redactsMessagesAndThrowableDetailsOnRecord() {
        val log = DiagnosticLog(maxEntries = 10, clock = { 1_700_000_000_000L })

        log.record(
            level = DiagnosticLevel.Warn,
            tag = "Realtime",
            message = "event message.new thread=123456789012",
            throwable = IllegalStateException("cookie sessionid=supersecret"),
        )

        val entry = log.entries().single()
        assertFalse(entry.message.contains("123456789012"))
        assertFalse(entry.message.contains("supersecret"))
        assertEquals(
            "event message.new thread=[ID] (IllegalStateException: cookie sessionid=[REDACTED])",
            entry.message,
        )
    }

    @Test
    fun persistsAndReloadsRedactedEntriesAcrossRestarts() {
        val logFile = File(tempFolder.root, "diagnostics.log")
        var now = 1_700_000_000_000L
        val first = DiagnosticLog(maxEntries = 2, storageFile = logFile, clock = { now += 1_000L; now })
        first.record(DiagnosticLevel.Info, "App", "boot")
        first.record(DiagnosticLevel.Warn, "Sync", "retry thread=9988776655")
        first.record(DiagnosticLevel.Error, "Outbox", "send failed")

        val reloaded = DiagnosticLog(maxEntries = 2, storageFile = logFile)
        val entries = reloaded.entries()

        assertEquals(2, entries.size)
        assertEquals("Sync", entries[0].tag)
        assertEquals(DiagnosticLevel.Warn, entries[0].level)
        assertEquals("retry thread=[ID]", entries[0].message)
        assertEquals("Outbox", entries[1].tag)
        assertEquals(DiagnosticLevel.Error, entries[1].level)
        assertEquals("send failed", entries[1].message)

        reloaded.clear()
        assertTrue(reloaded.entries().isEmpty())
        assertTrue(DiagnosticLog(maxEntries = 2, storageFile = logFile).entries().isEmpty())
    }
}
