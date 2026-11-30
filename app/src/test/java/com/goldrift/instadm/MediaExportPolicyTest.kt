package com.goldrift.instadm

import com.goldrift.instadm.data.ExportCategory
import com.goldrift.instadm.data.ExportOutcome
import com.goldrift.instadm.data.MediaExportDestination
import com.goldrift.instadm.data.exportVerifiedMedia
import com.goldrift.instadm.data.parseMedia
import com.goldrift.instadm.data.validExportPrefix
import com.goldrift.instadm.data.ExportFormat
import com.goldrift.instadm.data.MediaFingerprint
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.copyMediaFingerprint
import com.goldrift.instadm.data.exportFormat
import com.goldrift.instadm.data.exportName
import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.collectGalleryEntries
import com.goldrift.instadm.ui.chat.isViewableChatMedia
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class MediaExportPolicyTest {
    @Test fun restrictedMediaCannotBeViewedExportedOrExposeUrls() {
        for (type in listOf("image", "video", "reel", "audio", "sticker", "music", "link")) {
            val item = MessageMedia(type, "https://example.invalid/file.mp4", previewUrl = "https://example.invalid/preview.jpg", localPath = "/private/cache/file", targetId = "42", targetUrl = "https://example.invalid/share", viewOnce = true)
            assertNull(item.exportCategory)
            assertFalse(isViewableChatMedia(item))
            assertFalse(item.isVoiceNote)
            assertEquals("", item.fullUrl)
            assertEquals("", item.thumbnailUrl)
            assertEquals("", item.shareUrl)
            assertEquals("", item.stickerUrl)
            assertEquals("", item.musicAudioUrl)
        }
    }

    @Test fun parserDropsRestrictedAttachmentUrlsAndRetainsOriginalPartIndex() {
        val parsed = parseMedia(JSONArray("""[{"type":"image","url":"https://example.invalid/first.jpg"},{"type":"video","view_once":true,"view_mode":"replayed","url":"https://example.invalid/secret.mp4","preview_url":"https://example.invalid/secret.jpg","target_id":"123"}]"""))
        assertEquals(2, parsed.size)
        val limited = parsed[1]
        assertEquals(1, limited.partIndex)
        assertEquals("replayed", limited.viewMode)
        assertEquals("", limited.url)
        assertEquals("", limited.previewUrl)
        assertEquals("", limited.targetId)
        assertNull(limited.exportCategory)
    }

    @Test fun eligibleSourcesAndPreviewOnlyDistinction() {
        assertEquals(ExportCategory.Photo, MessageMedia("image", "https://example.invalid/a.jpg").exportCategory)
        assertEquals(ExportCategory.Video, MessageMedia("video", "", localPath = "/cache/a.mp4").exportCategory)
        assertEquals(ExportCategory.Voice, MessageMedia("audio", "", fallbackUrl = "https://example.invalid/a.m4a").exportCategory)
        assertEquals(ExportCategory.Reel, MessageMedia("reel", "", targetId = "42").exportCategory)
        assertNull(MessageMedia("video", "", previewUrl = "https://example.invalid/preview.jpg").exportCategory)
        assertNull(MessageMedia("music", "https://example.invalid/a.mp4").exportCategory)
    }

    @Test fun galleryUsesServerMessagesAndPreservesLimitedMarkers() {
        val photo = MessageMedia("image", "https://example.invalid/a.jpg", partIndex = 0)
        val limited = MessageMedia("video", "", partIndex = 1, viewOnce = true, viewMode = "replayed")
        fun msg(id: String, vararg items: MessageMedia, pending: Boolean = false, kind: String = "") =
            ChatMessage(id, "", MessageSender.Them, "12:00", media = items.toList(), pending = pending, kind = kind)
        val entries = collectGalleryEntries(listOf(msg("older", photo), msg("newer", photo, limited, photo), msg("local:pending", photo, pending = true), msg("admin", photo, kind = "admin")))
        assertEquals(listOf("newer" to 0, "newer" to 1, "older" to 0), entries.map { it.key })
        assertEquals(listOf(ExportCategory.Photo, null, ExportCategory.Photo), entries.map { it.category })
        assertEquals("replayed", entries[1].media.viewMode)
    }

    @Test fun exactByteCopyAndDeterministicFileName() {
        val output = ByteArrayOutputStream()
        val fingerprint = copyMediaFingerprint(ByteArrayInputStream("abc".toByteArray()), output, 3)
        assertEquals(MediaFingerprint(3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), fingerprint)
        assertArrayEquals("abc".toByteArray(), output.toByteArray())
        assertEquals("instadmx-ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad.jpg", exportName(fingerprint, ExportFormat("jpg", "image/jpeg")))
        assertTrue(runCatching { copyMediaFingerprint(ByteArrayInputStream("abc".toByteArray()), maxBytes = 2) }.isFailure)
        assertTrue(runCatching { copyMediaFingerprint(ByteArrayInputStream(byteArrayOf())) }.isFailure)
        assertTrue(runCatching { copyMediaFingerprint(ByteArrayInputStream("abc".toByteArray()), checkActive = { error("cancelled") }) }.isFailure)
        assertTrue(runCatching { exportName(fingerprint, ExportFormat("../bad", "image/jpeg")) }.isFailure)
    }

    @Test fun transactionVerifiesDuplicateAndRollsBackCorruption() {
        val bytes = "abc".toByteArray()
        val source = { ByteArrayInputStream(bytes) }
        val folder = MemoryFolder()
        assertEquals(ExportOutcome.Saved, exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder, "custom"))
        val name = "custom-ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad.jpg"
        assertArrayEquals(bytes, folder.files.getValue(name))
        assertEquals(ExportOutcome.Duplicate, exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder, "custom"))
        assertEquals(1, folder.creates)
        folder.files[name] = "different".toByteArray()
        assertTrue(runCatching { exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", folder, "custom") }.isFailure)
        assertEquals("different", folder.files.getValue(name).decodeToString())
        val corrupt = MemoryFolder(corrupt = true)
        assertTrue(runCatching { exportVerifiedMedia(source, ExportCategory.Photo, "a.jpg", corrupt) }.isFailure)
        assertTrue(corrupt.files.isEmpty())
        assertEquals(1, corrupt.removes)
        assertFalse(validExportPrefix("../escape"))
        assertFalse(validExportPrefix("a".repeat(33)))
        assertTrue(validExportPrefix("my-media_1"))
    }

    private class MemoryFolder(private val corrupt: Boolean = false) : MediaExportDestination<String> {
        val files = mutableMapOf<String, ByteArray>()
        var creates = 0
        var removes = 0
        override fun find(name: String) = files.keys.filter { it == name }
        override fun create(name: String, mime: String): String {
            check(mime == "image/jpeg")
            check(name !in files)
            creates++
            files[name] = byteArrayOf()
            return name
        }
        override fun read(entry: String) = ByteArrayInputStream(files.getValue(entry))
        override fun write(entry: String): OutputStream = object : ByteArrayOutputStream() {
            override fun close() { files[entry] = if (corrupt) "bad".toByteArray() else toByteArray() }
        }
        override fun remove(entry: String): Boolean {
            removes++
            return files.remove(entry) != null
        }
    }

    @Test fun formatMustMatchAttachmentCategory() {
        assertEquals(ExportFormat("m4a", "audio/mp4"), exportFormat("voice.M4A", ExportCategory.Voice))
        assertEquals(ExportFormat("mp4", "video/mp4"), exportFormat("video.mp4", ExportCategory.Video))
        assertNull(exportFormat("bad.html", ExportCategory.Photo))
        assertNull(exportFormat("photo.jpg", ExportCategory.Voice))
        assertNull(exportFormat("unknown.bin", ExportCategory.Video))
    }
}
