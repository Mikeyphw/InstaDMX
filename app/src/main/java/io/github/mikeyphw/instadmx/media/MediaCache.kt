package io.github.mikeyphw.instadmx.media

import java.io.File
import java.security.MessageDigest
import java.util.Locale

private val cacheIoLock = Any()
private val cacheExtension = Regex("[a-z0-9]{1,8}")

// Length framing preserves the identity of IDs containing separators or characters
// that were collapsed by the previous sanitized/truncated filename scheme.
internal fun mediaCacheKey(threadId: String, messageId: String, partIndex: Int, targetId: String = "", targetUrl: String = ""): String {
    val childId = runCatching { java.net.URI(targetUrl.trim()).rawQuery }.getOrNull()
        ?.split('&')?.firstOrNull { it.substringBefore('=') == "carousel_share_child_media_id" }
        ?.substringAfter('=', "")?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault("") }.orEmpty()
    val fields = if (targetId.isNotBlank()) listOf("shared", targetId) + listOf(childId).filter { it.isNotBlank() }
        else listOf("attachment", threadId, messageId, partIndex.toString())
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in fields) {
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
        digest.update(':'.code.toByte())
        digest.update(bytes)
    }
    return "media_" + digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
}

internal fun isRegularCacheFile(file: File): Boolean = runCatching {
    file.isFile && file.canonicalFile == File(file.absoluteFile.parentFile!!.canonicalFile, file.name)
}.getOrDefault(false)

internal fun usableCacheFile(file: File): Boolean = isRegularCacheFile(file) && file.length() in 1..MAX_EXPORT_BYTES

private fun completedFiles(directory: File): List<File> = directory.listFiles()?.filter {
    !it.name.endsWith(".download") && isRegularCacheFile(it)
}.orEmpty()

/** The limit is soft for the newly published file; active staging files are not eviction candidates. */
internal fun pruneMediaCache(directory: File, maxBytes: Long, keep: File?) = synchronized(cacheIoLock) {
    require(maxBytes > 0)
    val files = completedFiles(directory)
    var total = files.sumOf { it.length() }
    val keepPath = keep?.absolutePath
    for (file in files.filter { it.absolutePath != keepPath }.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })) {
        if (total <= maxBytes) break
        val size = file.length()
        if (file.delete()) total -= size
    }
}

internal fun newMediaStagingFile(directory: File): File {
    directory.mkdirs()
    check(directory.isDirectory) { "Media cache is unavailable" }
    return File.createTempFile("media-", ".download", directory)
}

/** Only complete bytes are renamed into the visible cache; never copy directly to a final path. */
internal fun publishMediaCacheFile(staging: File, target: File, expectedBytes: Long, maxBytes: Long): File = synchronized(cacheIoLock) {
    require(staging.name.endsWith(".download") && staging.parentFile?.canonicalFile == target.parentFile?.canonicalFile)
    require(!target.name.endsWith(".download") && cacheExtension.matches(target.extension))
    require(expectedBytes in 1..MAX_EXPORT_BYTES && usableCacheFile(staging) && staging.length() == expectedBytes) { "Media download size mismatch" }
    require(!target.exists() || isRegularCacheFile(target)) { "Invalid cache destination" }
    check(staging.renameTo(target)) { "Cannot publish complete media file" }
    target.setLastModified(System.currentTimeMillis())
    pruneMediaCache(target.parentFile!!, maxBytes, target)
    target
}

/** Epochs invalidate a transfer that began before a cache clear without interrupting its private staging file. */
internal class DownloadMediaCache(private val directory: File, private val maxBytes: () -> Long) {
    private var epoch = 0L
    fun snapshot(): Long = synchronized(cacheIoLock) { epoch }

    fun find(key: String, expectedEpoch: Long): File? = synchronized(cacheIoLock) {
        check(epoch == expectedEpoch) { "Media cache was cleared" }
        completedFiles(directory).filter {
            it.name.substringBeforeLast('.') == key && cacheExtension.matches(it.extension) && usableCacheFile(it)
        }.singleOrNull()?.also { it.setLastModified(System.currentTimeMillis()) }
    }

    fun publish(key: String, extension: String, staging: File, size: Long, expectedEpoch: Long): File = synchronized(cacheIoLock) {
        check(epoch == expectedEpoch) { "Media cache was cleared" }
        require(key.matches(Regex("media_[a-f0-9]{64}")) && cacheExtension.matches(extension))
        val target = File(directory, "$key.$extension")
        val published = publishMediaCacheFile(staging, target, size, maxBytes())
        // A changed MIME type must not leave two candidates for one identity.
        completedFiles(directory).filter { it != target && it.name.substringBeforeLast('.') == key }.forEach { it.delete() }
        published
    }

    fun clear() = synchronized(cacheIoLock) {
        epoch++
        val failed = completedFiles(directory).filter { !it.delete() && it.exists() }
        check(failed.isEmpty()) { "Some media cache files could not be removed" }
    }
}

/** Reuse sent attachments only from the current row and the app's own completed cache. */
internal fun currentSentCacheFile(directory: File, path: String): File? {
    if (path.isBlank()) return null
    val file = File(path)
    return file.takeIf {
        !it.name.endsWith(".download") && it.name.matches(Regex("outbox_[0-9]+\\.[a-z0-9]{1,8}")) &&
            it.absoluteFile.parentFile?.canonicalFile == directory.canonicalFile && usableCacheFile(it)
    }?.also { it.setLastModified(System.currentTimeMillis()) }
}
