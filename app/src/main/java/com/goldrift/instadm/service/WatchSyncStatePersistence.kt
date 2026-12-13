package com.goldrift.instadm.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates restoring and persisting the encrypted realtime sync state
 * (`seq_id` + cached reconnection configs) for a watch client.
 *
 * `sync.state` updates persist immediately; `seq_id` bursts during delta replay
 * coalesce into one write per [seqIdDebounceMs]; `resnapshot` cancels pending
 * writes and clears the saved file so the next restart does not reuse an
 * expired cursor.
 */
internal class WatchSyncStatePersistence(
    private val readSyncState: () -> String?,
    private val saveSyncState: (String) -> Unit,
    private val clearSyncState: () -> Unit,
    private val scope: CoroutineScope,
    private val seqIdDebounceMs: Long = DEFAULT_SEQ_ID_DEBOUNCE_MS,
) {
    private val ioMutex = Mutex()
    private val generation = AtomicLong(0L)
    private val pendingLock = Any()

    private var pendingSeqJob: Job? = null

    @Volatile
    private var lastSaved: String? = null

    fun restoreInto(load: (String) -> Unit): Boolean {
        val saved = runCatching { readSyncState() }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return false

        return runCatching {
            load(saved)
            lastSaved = saved
            true
        }.getOrElse {
            lastSaved = null
            runCatching { clearSyncState() }
            false
        }
    }

    fun onSyncStateChanged(export: () -> String) {
        val gen = generation.get()
        cancelPendingSeqJob()
        scope.launch {
            persistIfCurrent(gen, export)
        }
    }

    fun onSeqIdAdvanced(export: () -> String) {
        val gen = generation.get()
        synchronized(pendingLock) {
            if (pendingSeqJob?.isActive == true) return
            pendingSeqJob = scope.launch {
                delay(seqIdDebounceMs)
                synchronized(pendingLock) {
                    pendingSeqJob = null
                }
                persistIfCurrent(gen, export)
            }
        }
    }

    fun onResnapshot() {
        val gen = generation.incrementAndGet()
        cancelPendingSeqJob()
        scope.launch {
            ioMutex.withLock {
                if (generation.get() != gen) return@withLock
                lastSaved = null
                runCatching { clearSyncState() }
            }
        }
    }

    fun flushAndStop(export: () -> String) {
        generation.incrementAndGet()
        cancelPendingSeqJob()
        val exported = runCatching { export() }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return
        if (exported == lastSaved) return
        runCatching {
            saveSyncState(exported)
            lastSaved = exported
        }
    }

    private suspend fun persistIfCurrent(gen: Long, export: () -> String) {
        val exported = runCatching { export() }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return
        ioMutex.withLock {
            if (generation.get() != gen || exported == lastSaved) return@withLock
            runCatching {
                saveSyncState(exported)
                lastSaved = exported
            }
        }
    }

    private fun cancelPendingSeqJob() {
        synchronized(pendingLock) {
            pendingSeqJob?.cancel()
            pendingSeqJob = null
        }
    }

    companion object {
        const val DEFAULT_SEQ_ID_DEBOUNCE_MS = 1_500L
    }
}
