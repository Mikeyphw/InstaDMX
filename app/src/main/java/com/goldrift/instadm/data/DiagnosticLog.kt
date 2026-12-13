package com.goldrift.instadm.data

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class DiagnosticLevel(val code: String) {
    Info("I"),
    Warn("W"),
    Error("E"),
    ;

    companion object {
        fun fromCode(code: String): DiagnosticLevel =
            entries.firstOrNull { it.code == code } ?: Info
    }
}

data class DiagnosticEntry(
    val timestampMs: Long,
    val level: DiagnosticLevel,
    val tag: String,
    val message: String,
)

/**
 * Bounded, redacted ring buffer of operational events with optional
 * line-delimited persistence so diagnostics survive process restarts.
 */
class DiagnosticLog(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val storageFile: File? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEntry>(maxEntries)
    private var persistedLines = 0
    private val stateFlow = MutableStateFlow<List<DiagnosticEntry>>(emptyList())

    val entriesFlow: StateFlow<List<DiagnosticEntry>> = stateFlow.asStateFlow()

    init {
        loadFromDisk()
    }

    fun record(
        level: DiagnosticLevel,
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        val cleanTag = sanitizeField(tag).ifEmpty { "App" }
        val combined = buildString {
            append(message)
            if (throwable != null) {
                val detail = throwable.message?.trim().orEmpty()
                append(" (")
                append(throwable.javaClass.simpleName.ifEmpty { "Throwable" })
                if (detail.isNotEmpty()) {
                    append(": ")
                    append(detail)
                }
                append(")")
            }
        }
        val redacted = sanitizeField(DiagnosticsRedactor.redact(combined))
        val entry = DiagnosticEntry(
            timestampMs = clock(),
            level = level,
            tag = cleanTag,
            message = redacted,
        )
        val snapshot = synchronized(lock) {
            while (buffer.size >= maxEntries) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            appendToDiskLocked(entry)
            buffer.toList()
        }
        stateFlow.value = snapshot
    }

    fun entries(): List<DiagnosticEntry> = synchronized(lock) { buffer.toList() }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            persistedLines = 0
            storageFile?.let { file -> runCatching { file.delete() } }
        }
        stateFlow.value = emptyList()
    }

    private fun loadFromDisk() {
        val file = storageFile ?: return
        if (!file.isFile) return
        val loaded = runCatching {
            file.readLines(Charsets.UTF_8)
                .mapNotNull(::parseLine)
                .takeLast(maxEntries)
        }.getOrDefault(emptyList())
        synchronized(lock) {
            buffer.clear()
            buffer.addAll(loaded)
            persistedLines = loaded.size
        }
        stateFlow.value = loaded
    }

    private fun appendToDiskLocked(entry: DiagnosticEntry) {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            if (persistedLines >= maxEntries * 2) {
                rewriteDiskLocked(file)
            } else {
                file.appendText(formatLine(entry) + "\n", Charsets.UTF_8)
                persistedLines += 1
            }
        }
    }

    private fun rewriteDiskLocked(file: File) {
        val temp = File(file.parentFile, "${file.name}.tmp")
        val content = buildString {
            for (entry in buffer) {
                append(formatLine(entry))
                append('\n')
            }
        }
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(content, Charsets.UTF_8)
            temp.delete()
        }
        persistedLines = buffer.size
    }

    private fun formatLine(entry: DiagnosticEntry): String =
        "${entry.timestampMs}\t${entry.level.code}\t${entry.tag}\t${entry.message}"

    private fun parseLine(line: String): DiagnosticEntry? {
        val parts = line.split('\t', limit = 4)
        if (parts.size < 4) return null
        val ts = parts[0].toLongOrNull() ?: return null
        return DiagnosticEntry(
            timestampMs = ts,
            level = DiagnosticLevel.fromCode(parts[1]),
            tag = parts[2],
            message = DiagnosticsRedactor.redact(parts[3]),
        )
    }

    private fun sanitizeField(value: String): String =
        value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim()

    companion object {
        const val DEFAULT_MAX_ENTRIES = 500
    }
}

/**
 * Process-wide operational logger that writes redacted entries to [DiagnosticLog]
 * and mirrors them to Android's logcat when running on a device.
 */
object AppLog {
    @Volatile
    var log: DiagnosticLog = DiagnosticLog()
        private set

    fun install(diagnosticLog: DiagnosticLog) {
        log = diagnosticLog
    }

    fun i(tag: String, message: String) {
        log.record(DiagnosticLevel.Info, tag, message)
        runCatching { Log.i(tag, DiagnosticsRedactor.redact(message)) }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        log.record(DiagnosticLevel.Warn, tag, message, throwable)
        runCatching {
            val redacted = DiagnosticsRedactor.redact(message)
            if (throwable != null) {
                Log.w(tag, redacted, throwable)
            } else {
                Log.w(tag, redacted)
            }
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        log.record(DiagnosticLevel.Error, tag, message, throwable)
        runCatching {
            val redacted = DiagnosticsRedactor.redact(message)
            if (throwable != null) {
                Log.e(tag, redacted, throwable)
            } else {
                Log.e(tag, redacted)
            }
        }
    }
}
