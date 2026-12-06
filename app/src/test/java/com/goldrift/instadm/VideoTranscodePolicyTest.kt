package com.goldrift.instadm

import com.goldrift.instadm.data.MediaPolicy
import com.goldrift.instadm.data.VideoTranscodePlan
import com.goldrift.instadm.data.VideoTranscodePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTranscodePolicyTest {
    @Test
    fun identifiesTranscodableAndPickableVideos() {
        assertTrue(MediaPolicy.isTranscodableVideo("video/mp4"))
        assertTrue(MediaPolicy.isTranscodableVideo("video/quicktime"))
        assertTrue(MediaPolicy.isTranscodableVideo("video/webm"))
        assertTrue(MediaPolicy.isTranscodableVideo("video/3gpp"))
        assertTrue(MediaPolicy.isTranscodableVideo("video/x-matroska"))
        assertFalse(MediaPolicy.isTranscodableVideo("image/jpeg"))
        assertFalse(MediaPolicy.isTranscodableVideo("audio/mp4"))

        assertTrue(MediaPolicy.isPickable("video/3gpp"))
        assertTrue(MediaPolicy.isPickable("video/x-matroska"))
    }

    @Test
    fun normalizesExtraVideoExtensions() {
        assertEquals("video/3gpp", MediaPolicy.normalizeMimeType(null, "clip.3gp"))
        assertEquals("video/x-matroska", MediaPolicy.normalizeMimeType("", "movie.MKV"))
    }

    @Test
    fun passesThroughAllowedVideosWithinLimit() {
        val plan = VideoTranscodePolicy.plan(
            mimeType = "video/mp4",
            sizeBytes = 10L * 1024 * 1024,
            width = 1920,
            height = 1080,
            durationMs = 20_000,
        )
        assertEquals(VideoTranscodePlan.PassThrough, plan)
    }

    @Test
    fun transcodesOversizedShortVideoAt1080p() {
        val plan = VideoTranscodePolicy.plan(
            mimeType = "video/mp4",
            sizeBytes = 300L * 1024 * 1024,
            width = 3840,
            height = 2160,
            durationMs = 30_000,
        )
        assertTrue("expected Transcode, got $plan", plan is VideoTranscodePlan.Transcode)
        val transcode = plan as VideoTranscodePlan.Transcode
        assertEquals(1080, transcode.targetShortEdge)
        assertEquals(VideoTranscodePolicy.MAX_VIDEO_BITRATE_BPS, transcode.videoBitrateBps)
    }

    @Test
    fun scalesBitrateAndResolutionForLongerVideos() {
        val twoMinute = VideoTranscodePolicy.plan(
            mimeType = "video/mp4",
            sizeBytes = 120L * 1024 * 1024,
            width = 1920,
            height = 1080,
            durationMs = 120_000,
        ) as VideoTranscodePlan.Transcode
        assertEquals(720, twoMinute.targetShortEdge)
        assertTrue(twoMinute.videoBitrateBps in 1_000_000..2_000_000)

        val fiveMinute = VideoTranscodePolicy.plan(
            mimeType = "video/mp4",
            sizeBytes = 200L * 1024 * 1024,
            width = 1920,
            height = 1080,
            durationMs = 300_000,
        ) as VideoTranscodePlan.Transcode
        assertEquals(480, fiveMinute.targetShortEdge)
        assertTrue(fiveMinute.videoBitrateBps in VideoTranscodePolicy.MIN_VIDEO_BITRATE_BPS until 1_000_000)
    }

    @Test
    fun transcodesUnsupportedVideoContainerEvenWhenSmall() {
        val plan = VideoTranscodePolicy.plan(
            mimeType = "video/x-matroska",
            sizeBytes = 5L * 1024 * 1024,
            width = 1280,
            height = 720,
            durationMs = 15_000,
        )
        assertTrue("expected Transcode for mkv, got $plan", plan is VideoTranscodePlan.Transcode)
        assertEquals(720, (plan as VideoTranscodePlan.Transcode).targetShortEdge)
    }

    @Test
    fun rejectsVideosTooLongToFitMinimumBitrate() {
        val plan = VideoTranscodePolicy.plan(
            mimeType = "video/mp4",
            sizeBytes = 500L * 1024 * 1024,
            width = 1920,
            height = 1080,
            durationMs = 20 * 60 * 1000,
        )
        assertTrue("expected TooLong, got $plan", plan is VideoTranscodePlan.TooLong)
    }

    @Test
    fun neverUpscalesLowResolutionVideos() {
        val plan = VideoTranscodePolicy.plan(
            mimeType = "video/mp4",
            sizeBytes = 40L * 1024 * 1024,
            width = 640,
            height = 360,
            durationMs = 20_000,
        ) as VideoTranscodePlan.Transcode
        assertEquals(360, plan.targetShortEdge)
    }

    @Test
    fun rewritesFileNameToMp4() {
        assertEquals("clip.mp4", VideoTranscodePolicy.mp4FileName("clip.MOV"))
        assertEquals("movie.mp4", VideoTranscodePolicy.mp4FileName("movie.mkv"))
        assertEquals("upload.mp4", VideoTranscodePolicy.mp4FileName("upload"))
    }

    @Test
    fun retriesWithSoftwareDecoderOnlyOnFirstDecoderFailure() {
        assertTrue(
            VideoTranscodePolicy.shouldRetryWithSoftwareDecoder(
                isDecoderError = true,
                usedSoftwareDecoder = false,
            ),
        )
        assertFalse(
            VideoTranscodePolicy.shouldRetryWithSoftwareDecoder(
                isDecoderError = true,
                usedSoftwareDecoder = true,
            ),
        )
        assertFalse(
            VideoTranscodePolicy.shouldRetryWithSoftwareDecoder(
                isDecoderError = false,
                usedSoftwareDecoder = false,
            ),
        )
    }
}
