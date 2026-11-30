package com.goldrift.instadm.data

import java.io.File

/**
 * Deletes the least recently used files until the cache fits [maxBytes].
 * [keep] (the file just downloaded) is never deleted.
 */
internal fun pruneMediaCache(directory: File, maxBytes: Long, keep: File?) {
    val files = directory.listFiles()?.filter { it.isFile && !it.name.endsWith(".download") } ?: return
    var total = files.sumOf { it.length() }
    if (total <= maxBytes) return

    val keepPath = keep?.absolutePath
    val oldestFirst = files
        .filter { it.absolutePath != keepPath }
        .sortedBy { it.lastModified() }
    for (file in oldestFirst) {
        if (total <= maxBytes) break
        val size = file.length()
        if (runCatching { file.delete() }.getOrDefault(false)) {
            total -= size
        }
    }
}
