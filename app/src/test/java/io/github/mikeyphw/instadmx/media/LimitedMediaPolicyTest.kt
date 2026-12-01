package io.github.mikeyphw.instadmx.media

import com.goldrift.instadm.data.*
import com.goldrift.instadm.data.db.AttachmentEntity
import com.goldrift.instadm.ui.chat.decodeMediaViewerRequest
import com.goldrift.instadm.ui.chat.isViewableChatMedia
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LimitedMediaPolicyTest {
    @Test fun unknownOrContradictoryWireFlagsAreRestrictedAndRedacted() {
        val variants = listOf(
            "\"view_mode\":\"future\"",
            "\"view_once\":false,\"view_mode\":\"replayed\"",
            "\"view_once\":true",
            "\"view_once\":null",
            "\"view_once\":\"false\"",
            "\"view_mode\":null",
        )
        for (fields in variants) {
            val source = JSONArray("""[null,{"type":"video","url":"https://example.invalid/secret.mp4","preview_url":"https://example.invalid/p.jpg","target_id":"42",$fields}]""")
            val parsed = parseMedia(source).single()
            assertTrue(fields, parsed.isRestricted)
            assertEquals(1, parsed.partIndex)
            assertEquals("", parsed.url)
            assertEquals("", parsed.previewUrl)
            assertEquals("", parsed.targetId)
            assertNull(parsed.exportCategory)
            assertFalse(isViewableChatMedia(parsed))
            val stored = attachments(JSONObject().put("media", source), "message").single()
            assertTrue(stored.viewOnce)
            assertEquals(1, stored.partIndex)
            assertEquals("", stored.url)
            assertEquals("", stored.previewUrl)
            assertEquals("", stored.targetId)
        }
    }

    @Test fun persistedAndCorrelatedDuplicateCacheCannotRestoreLimitedPayload() {
        val ordinary = AttachmentEntity("message", 2, "video", url = "https://example.invalid/video.mp4", localPath = "/cache/video", downloadState = AttachmentEntity.DOWNLOAD_READY)
        val limited = ordinary.copy(viewOnce = true, viewMode = "replayed", targetId = "42", waveform = "[0.5]")
        val notice = AttachmentEntity("message", 2, "video", viewOnce = true, viewMode = "replayed")
        assertEquals(notice, limited.restrictedNotice())
        assertEquals(notice, mergeAttachmentWithCache(limited, ordinary, ordinary))
        assertEquals(notice, mergeAttachmentWithCache(ordinary, limited, ordinary))
        assertEquals(notice, mergeAttachmentWithCache(ordinary, ordinary, limited))
        assertEquals(listOf(notice), reconcileAttachmentPolicies(emptyList(), mapOf(2 to limited), emptyMap()))
        assertEquals(ordinary, mergeAttachmentWithCache(ordinary, null, null))
    }

    @Test fun restoredViewerRejectsUnknownAndContradictoryPolicy() {
        for (fields in listOf("\"viewMode\":\"future\"", "\"view_once\":false,\"view_mode\":\"replayed\"", "\"viewOnce\":null")) {
            val encoded = """{"threadId":"thread","initialIndex":0,"items":[{"messageId":"message","type":"image","url":"https://example.invalid/secret.jpg",$fields}]}"""
            assertNull(decodeMediaViewerRequest(encoded))
        }
    }
}
