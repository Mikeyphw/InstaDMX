package io.github.mikeyphw.instadmx.media

import com.goldrift.instadm.data.*
import java.io.*
import java.nio.file.Files

private class ExportFolder(private val rename: Boolean = false, private val corrupt: Boolean = false) : MediaExportDestination<String> {
    val files = linkedMapOf<String, ByteArray>()
    var removes = 0
    var creates = 0
    override fun find(name: String) = files.keys.filter { it == name }
    override fun create(name: String, mime: String): String = (if (rename) "$name.renamed" else name).also { creates++; files[it] = byteArrayOf() }
    override fun read(entry: String): InputStream = ByteArrayInputStream(files.getValue(entry))
    override fun write(entry: String): OutputStream = object : ByteArrayOutputStream() {
        override fun close() { files[entry] = if (corrupt) byteArrayOf(9) else toByteArray() }
    }
    override fun remove(entry: String): Boolean { removes++; return files.remove(entry) != null }
}

internal fun runMediaReliabilityChecks(): Int {
    val root = Files.createTempDirectory("idmx-media-witness").toFile()
    var passed = 0
    fun test(name: String, block: () -> Unit) {
        block()
        passed++
        println("PASS $name")
    }
    fun refuse(block: () -> Unit) { check(runCatching(block).isFailure) }
    val source = { ByteArrayInputStream("abc".toByteArray()) }
    try {
        test("provider rename refused and new entry rolled back") {
            val folder = ExportFolder(rename = true)
            refuse { exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder) }
            check(folder.files.isEmpty() && folder.removes == 1)
        }
        test("exact content duplicate retained without overwrite") {
            val folder = ExportFolder()
            check(exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder) == ExportOutcome.Saved)
            val name = "instadmx-ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad.jpg"
            check(folder.files.keys == setOf(name))
            check(exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder) == ExportOutcome.Duplicate)
            check(folder.creates == 1 && folder.removes == 0)
            folder.files[name] = byteArrayOf(1, 2, 3)
            refuse { exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder) }
            check(folder.files[name]!!.contentEquals(byteArrayOf(1, 2, 3)))
        }
        test("corrupt provider readback rolls back") {
            val folder = ExportFolder(corrupt = true)
            refuse { exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder) }
            check(folder.files.isEmpty() && folder.removes == 1)
        }
        test("cancel after create rolls back only new entry") {
            val folder = ExportFolder()
            refuse { exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder, checkActive = {
                if (folder.creates > 0) throw java.util.concurrent.CancellationException()
            }) }
            check(folder.files.isEmpty() && folder.removes == 1)
        }
        test("source mutation after fingerprint refused") {
            val folder = ExportFolder()
            var opened = 0
            refuse { exportVerifiedMedia({ ByteArrayInputStream((if (++opened == 1) "abc" else "xyz").toByteArray()) }, ExportCategory.Photo, "a.jpg", folder) }
            check(folder.files.isEmpty() && folder.removes == 1)
        }
        test("symlink excluded from cache payload and eviction pressure") {
            val dir = File(root, "symlinks").apply { mkdir() }
            val external = File(root, "external.bin").apply { writeBytes(ByteArray(1000)) }
            val ordinary = File(dir, "ordinary.jpg").apply { writeBytes(ByteArray(10)); setLastModified(1000) }
            val alias = File(dir, "foreign.jpg")
            Files.createSymbolicLink(alias.toPath(), external.toPath())
            pruneMediaCache(dir, 10, null)
            check(ordinary.isFile && external.length() == 1000L && !usableCacheFile(alias))
        }
        test("cache keys preserve framed IDs and domain separation") {
            val ids = listOf(
                mediaCacheKey("a:b", "m", 0), mediaCacheKey("a/b", "m", 0),
                mediaCacheKey("a_b", "c", 0), mediaCacheKey("a", "b_c", 0),
                mediaCacheKey("a".repeat(120) + "x", "m", 0), mediaCacheKey("a".repeat(120) + "y", "m", 0),
                mediaCacheKey("t", "m", 0), mediaCacheKey("t", "m", 1),
                mediaCacheKey("t", "m", 0, "m"), mediaCacheKey("t", "m", 0, "n"),
            )
            check(ids.toSet().size == ids.size && ids.all { it.matches(Regex("media_[a-f0-9]{64}")) })
            check(mediaCacheKey("t1", "m1", 0) == "media_80ba238595e98ee24e5888e0e8d066916b3e8abbbadcfa3f534d2fba6899d4cb")
            check(mediaCacheKey("t1", "m1", 0, "42") == mediaCacheKey("t2", "m2", 5, "42"))
        }
        test("only exact completed key and regular bounded bytes are hits") {
            val dir = File(root, "exact").apply { mkdir() }
            val cache = DownloadMediaCache(dir) { 1024 }
            val key = mediaCacheKey("t", "m", 0)
            val epoch = cache.snapshot()
            File(dir, "$key.foreign.jpg").writeText("abc")
            File(dir, "$key.download").writeText("partial")
            File(dir, "$key.jpg").createNewFile()
            check(cache.find(key, epoch) == null)
            val staging = newMediaStagingFile(dir).apply { writeText("abc") }
            val result = cache.publish(key, "jpg", staging, 3, epoch)
            check(!staging.exists() && cache.find(key, epoch) == result && result.readText() == "abc")
        }
        test("invalid or incomplete staged payload never becomes final") {
            val dir = File(root, "sizes").apply { mkdir() }
            val cache = DownloadMediaCache(dir) { 1024 }
            val key = mediaCacheKey("t", "m", 0)
            val epoch = cache.snapshot()
            val staging = newMediaStagingFile(dir).apply { writeText("abc") }
            for (size in listOf(0L, 2L, 4L, MAX_EXPORT_BYTES + 1)) {
                refuse { cache.publish(key, "jpg", staging, size, epoch) }
                check(cache.find(key, epoch) == null && staging.readText() == "abc")
            }
            val outside = File(root, "other.download").apply { writeText("abc") }
            refuse { cache.publish(key, "jpg", outside, 3, epoch) }
            check(!File(dir, "$key.jpg").exists())
        }
        test("clear invalidates old generation but does not remove private staging") {
            val dir = File(root, "epoch").apply { mkdir() }
            val cache = DownloadMediaCache(dir) { 1024 }
            val key = mediaCacheKey("t", "m", 0)
            val before = cache.snapshot()
            val staging = newMediaStagingFile(dir).apply { writeText("old") }
            File(dir, "previous.jpg").writeText("previous")
            cache.clear()
            check(staging.readText() == "old" && !File(dir, "previous.jpg").exists())
            refuse { cache.publish(key, "jpg", staging, 3, before) }
            refuse { cache.find(key, before) }
            val after = cache.snapshot()
            val fresh = newMediaStagingFile(dir).apply { writeText("new") }
            check(cache.publish(key, "jpg", fresh, 3, after).readText() == "new")
        }
        test("LRU respects complete new file and active staging") {
            val dir = File(root, "lru").apply { mkdir() }
            val old = File(dir, "old.jpg").apply { writeText("old"); setLastModified(1000) }
            val active = newMediaStagingFile(dir).apply { writeText("active") }
            val staging = newMediaStagingFile(dir).apply { writeText("new") }
            val target = File(dir, "complete.jpg")
            publishMediaCacheFile(staging, target, 3, 3)
            check(!old.exists() && active.readText() == "active" && target.readText() == "new")
        }
        test("current sent cache reuse restricted to exact cache directory and completed outbox name") {
            val dir = File(root, "sent").apply { mkdir() }
            val sent = File(dir, "outbox_123.jpg").apply { writeText("abc") }
            val legacy = File(dir, "t_m_0.jpg").apply { writeText("abc") }
            val temp = File(dir, "outbox_123.download").apply { writeText("abc") }
            val outside = File(root, "outbox_123.jpg").apply { writeText("abc") }
            check(currentSentCacheFile(dir, sent.absolutePath) == sent)
            for (bad in listOf(legacy, temp, outside)) check(currentSentCacheFile(dir, bad.absolutePath) == null)
        }
        test("actual media containers preserved and incompatible MIME refused") {
            for ((mime, type, extension) in listOf(Triple("video/webm", "video", "webm"), Triple("video/quicktime", "video", "mov"),
                Triple("video/ogg", "video", "ogv"), Triple("audio/webm", "audio", "weba"), Triple("audio/flac", "audio", "flac"),
                Triple("audio/aac", "audio", "aac"), Triple("video/mp4", "audio", "m4a"), Triple("image/avif", "image", "avif"),
                Triple("image/gif", "gif", "gif"), Triple("application/pdf", "media", "bin"))) {
                check(mediaDownloadExtension(mime, type) == extension)
                check(exportFormat("a.$extension", exportCategory(type, false, true)!!) != null)
            }
            refuse { mediaDownloadExtension("text/html", "image") }
            refuse { mediaDownloadExtension("image/jpeg", "video") }
        }
    } finally { root.deleteRecursively() }
    return passed
}
