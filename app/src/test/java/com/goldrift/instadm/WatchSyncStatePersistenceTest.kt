package com.goldrift.instadm

import com.goldrift.instadm.service.WatchSyncStatePersistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSyncStatePersistenceTest {

    @Test
    fun restoreLoadsSavedStateAndClearsCorruptState() {
        var stored: String? = """{"version":1,"seq_id":42}"""
        var loaded: String? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val persistence = WatchSyncStatePersistence(
                readSyncState = { stored },
                saveSyncState = { stored = it },
                clearSyncState = { stored = null },
                scope = scope,
            )

            assertTrue(persistence.restoreInto { loaded = it })
            assertEquals("""{"version":1,"seq_id":42}""", loaded)

            assertFalse(persistence.restoreInto { error("corrupt state") })
            assertNull(stored)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun syncStatePersistsImmediatelyAndDeduplicatesIdenticalPayloads() = runBlocking {
        val saves = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val persistence = WatchSyncStatePersistence(
                readSyncState = { null },
                saveSyncState = { saves += it },
                clearSyncState = {},
                scope = scope,
                seqIdDebounceMs = 200L,
            )

            persistence.onSyncStateChanged { """{"version":1,"seq_id":10}""" }
            delay(50)
            persistence.onSyncStateChanged { """{"version":1,"seq_id":10}""" }
            delay(50)
            persistence.onSyncStateChanged { """{"version":1,"seq_id":11}""" }
            delay(50)

            assertEquals(
                listOf("""{"version":1,"seq_id":10}""", """{"version":1,"seq_id":11}"""),
                saves,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun seqIdBurstCoalescesIntoOneSaveAndFlushPersistsLatestBeforeStop() = runBlocking {
        val saves = mutableListOf<String>()
        var currentSeq = 100
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val persistence = WatchSyncStatePersistence(
                readSyncState = { null },
                saveSyncState = { saves += it },
                clearSyncState = {},
                scope = scope,
                seqIdDebounceMs = 80L,
            )

            repeat(5) {
                currentSeq++
                persistence.onSeqIdAdvanced { """{"version":1,"seq_id":$currentSeq}""" }
            }
            delay(150)
            assertEquals(listOf("""{"version":1,"seq_id":105}"""), saves)

            currentSeq = 120
            persistence.onSeqIdAdvanced { """{"version":1,"seq_id":$currentSeq}""" }
            persistence.flushAndStop { """{"version":1,"seq_id":$currentSeq}""" }
            delay(120)
            assertEquals(
                listOf("""{"version":1,"seq_id":105}""", """{"version":1,"seq_id":120}"""),
                saves,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resnapshotCancelsPendingSeqSaveAndClearsStorage() = runBlocking {
        var stored: String? = """{"version":1,"seq_id":50}"""
        var clearCount = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val persistence = WatchSyncStatePersistence(
                readSyncState = { stored },
                saveSyncState = { stored = it },
                clearSyncState = {
                    clearCount++
                    stored = null
                },
                scope = scope,
                seqIdDebounceMs = 80L,
            )

            persistence.onSeqIdAdvanced { """{"version":1,"seq_id":51}""" }
            persistence.onResnapshot()
            delay(150)

            assertEquals(1, clearCount)
            assertNull(stored)
        } finally {
            scope.cancel()
        }
    }
}
