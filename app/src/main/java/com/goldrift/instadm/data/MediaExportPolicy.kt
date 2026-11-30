package com.goldrift.instadm.data

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

internal enum class ExportCategory { Photo, Video, Reel, Voice, File }

internal data class ExportFormat(val extension: String, val mime: String)
internal data class MediaFingerprint(val bytes: Long, val sha256: String)

internal fun exportCategory(type: String, restricted: Boolean, hasSource: Boolean): ExportCategory? {
    if (restricted || !hasSource) return null
    return when (type) {
        "image", "sticker" -> ExportCategory.Photo
        "video", "gif" -> ExportCategory.Video
        "reel" -> ExportCategory.Reel
        "audio" -> ExportCategory.Voice
        "media" -> ExportCategory.File
        else -> null
    }
}

internal fun exportFormat(filename: String, category: ExportCategory): ExportFormat? {
    val extension = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val mime = when (extension) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4", "m4v" -> if (category == ExportCategory.Voice) "audio/mp4" else "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg" -> "audio/ogg"
        "aac" -> "audio/aac"
        "bin" -> "application/octet-stream"
        else -> return null
    }
    val valid = when (category) {
        ExportCategory.Photo -> mime.startsWith("image/")
        ExportCategory.Video, ExportCategory.Reel -> mime.startsWith("video/") || mime == "image/gif"
        ExportCategory.Voice -> mime.startsWith("audio/")
        ExportCategory.File -> true
    }
    return if (valid) ExportFormat(extension, mime) else null
}

internal const val MAX_EXPORT_BYTES = 100L * 1024 * 1024

internal fun copyMediaFingerprint(
    input: InputStream,
    output: OutputStream? = null,
    maxBytes: Long = MAX_EXPORT_BYTES,
    checkActive: () -> Unit = {},
): MediaFingerprint {
    require(maxBytes > 0)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var count = 0L
    while (true) {
        checkActive()
        val read = input.read(buffer)
        if (read < 0) break
        require(read > 0) { "Media stream made no progress" }
        require(read.toLong() <= maxBytes - count) { "Media exceeds export limit" }
        digest.update(buffer, 0, read)
        output?.write(buffer, 0, read)
        count += read
    }
    checkActive()
    require(count > 0) { "Empty media" }
    return MediaFingerprint(count, digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) })
}

internal fun validExportPrefix(prefix: String): Boolean = prefix.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,31}"))

internal fun exportName(fingerprint: MediaFingerprint, format: ExportFormat, prefix: String = "instadmx"): String {
    require(validExportPrefix(prefix)) { "Invalid filename prefix" }
    require(fingerprint.sha256.matches(Regex("[a-f0-9]{64}")))
    require(format.extension.matches(Regex("[a-z0-9]{1,8}")))
    return "$prefix-${fingerprint.sha256}.${format.extension}"
}


internal enum class ExportOutcome { Saved, Duplicate }

/** Storage boundary for a single user-selected folder. Each returned entry is an opaque provider ID. */
internal interface MediaExportDestination<Entry> {
    fun find(name: String): List<Entry>
    fun create(name: String, mime: String): Entry
    fun read(entry: Entry): InputStream
    fun write(entry: Entry): OutputStream
    fun remove(entry: Entry): Boolean
}

internal fun <Entry> exportVerifiedMedia(
    source: () -> InputStream,
    category: ExportCategory,
    filename: String,
    destination: MediaExportDestination<Entry>,
    prefix: String = "instadmx",
    checkActive: () -> Unit = {},
): ExportOutcome {
    val format = requireNotNull(exportFormat(filename, category)) { "Unsupported media format" }
    val fingerprint = source().use { copyMediaFingerprint(it, checkActive = checkActive) }
    val name = exportName(fingerprint, format, prefix)
    checkActive()
    val existing = destination.find(name)
    if (existing.isNotEmpty()) {
        require(existing.size == 1) { "Ambiguous existing file" }
        val stored = destination.read(existing.single()).use {
            copyMediaFingerprint(it, checkActive = checkActive)
        }
        require(stored == fingerprint) { "Existing file differs; not overwritten" }
        return ExportOutcome.Duplicate
    }
    checkActive()
    val created = destination.create(name, format.mime)
    try {
        val written = source().use { input ->
            destination.write(created).use { output ->
                copyMediaFingerprint(input, output, checkActive = checkActive)
            }
        }
        require(written == fingerprint) { "Media changed during export" }
        val verified = destination.read(created).use {
            copyMediaFingerprint(it, checkActive = checkActive)
        }
        require(verified == fingerprint) { "Export verification failed" }
        checkActive()
        return ExportOutcome.Saved
    } catch (failure: Exception) {
        try {
            check(destination.remove(created)) { "Incomplete export could not be removed" }
        } catch (cleanup: Exception) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
}
