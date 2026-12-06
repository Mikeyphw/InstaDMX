package com.goldrift.instadm

import com.goldrift.instadm.data.ImageCompressionPlan
import com.goldrift.instadm.data.ImageCompressionPolicy
import com.goldrift.instadm.data.MediaPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageCompressionPolicyTest {
    @Test
    fun identifiesCompressibleAndPickableImages() {
        assertTrue(MediaPolicy.isCompressibleImage("image/jpeg"))
        assertTrue(MediaPolicy.isCompressibleImage("image/png"))
        assertTrue(MediaPolicy.isCompressibleImage("image/webp"))
        assertTrue(MediaPolicy.isCompressibleImage("image/heic"))
        assertTrue(MediaPolicy.isCompressibleImage("image/heif"))
        assertFalse(MediaPolicy.isCompressibleImage("image/gif"))
        assertFalse(MediaPolicy.isCompressibleImage("video/mp4"))

        assertTrue(MediaPolicy.isPickable("image/heic"))
        assertTrue(MediaPolicy.isPickable("image/heif"))
        assertTrue(MediaPolicy.isPickable("image/gif"))
        assertFalse(MediaPolicy.isPickable("audio/aac"))
    }

    @Test
    fun normalizesHeicAndHeifExtensions() {
        assertEquals("image/heic", MediaPolicy.normalizeMimeType(null, "IMG_1024.HEIC"))
        assertEquals("image/heif", MediaPolicy.normalizeMimeType("", "photo.heif"))
    }

    @Test
    fun passesThroughSmallBoundedStaticImagesAndAnimatedGifs() {
        assertEquals(
            ImageCompressionPlan.PassThrough,
            ImageCompressionPolicy.plan("image/jpeg", sizeBytes = 500_000L, width = 1200, height = 900),
        )
        assertEquals(
            ImageCompressionPlan.PassThrough,
            ImageCompressionPolicy.plan("image/png", sizeBytes = 1_500_000L, width = 1080, height = 1920),
        )
        assertEquals(
            ImageCompressionPlan.PassThrough,
            ImageCompressionPolicy.plan("image/gif", sizeBytes = 5_000_000L, width = 2400, height = 2400),
        )
    }

    @Test
    fun compressesOversizedOrHighResolutionOrHeicImages() {
        val largePhoto = ImageCompressionPolicy.plan(
            mimeType = "image/jpeg",
            sizeBytes = 12L * 1024 * 1024,
            width = 4096,
            height = 3072,
        )
        assertEquals(
            ImageCompressionPlan.Compress(targetWidth = 2048, targetHeight = 1536),
            largePhoto,
        )

        val highResSmall = ImageCompressionPolicy.plan(
            mimeType = "image/png",
            sizeBytes = 900_000L,
            width = 3000,
            height = 4000,
        )
        assertEquals(
            ImageCompressionPlan.Compress(targetWidth = 1536, targetHeight = 2048),
            highResSmall,
        )

        val smallHeic = ImageCompressionPolicy.plan(
            mimeType = "image/heic",
            sizeBytes = 600_000L,
            width = 1200,
            height = 900,
        )
        assertEquals(
            ImageCompressionPlan.Compress(targetWidth = 1200, targetHeight = 900),
            smallHeic,
        )
    }

    @Test
    fun scalesDimensionsWithoutUpscaling() {
        assertEquals(2048 to 1024, ImageCompressionPolicy.scaledDimensions(4096, 2048, 2048))
        assertEquals(1024 to 2048, ImageCompressionPolicy.scaledDimensions(2048, 4096, 2048))
        assertEquals(800 to 600, ImageCompressionPolicy.scaledDimensions(800, 600, 2048))
        assertEquals(0 to 0, ImageCompressionPolicy.scaledDimensions(0, 600, 2048))
    }

    @Test
    fun computesPowerOfTwoSampleSize() {
        assertEquals(1, ImageCompressionPolicy.calculateInSampleSize(1200, 900, 2048, 2048))
        assertEquals(2, ImageCompressionPolicy.calculateInSampleSize(4096, 3072, 2048, 1536))
        assertEquals(4, ImageCompressionPolicy.calculateInSampleSize(8192, 6144, 2048, 1536))
    }

    @Test
    fun rewritesFileNameToJpg() {
        assertEquals("IMG_001.jpg", ImageCompressionPolicy.jpegFileName("IMG_001.HEIC"))
        assertEquals("screenshot.jpg", ImageCompressionPolicy.jpegFileName("screenshot.png"))
        assertEquals("upload.jpg", ImageCompressionPolicy.jpegFileName("upload"))
        assertEquals("my.photo.v2.jpg", ImageCompressionPolicy.jpegFileName("my.photo.v2.webp"))
    }

    @Test
    fun stepsDownQualityUntilResultFitsLimit() {
        val tried = mutableListOf<Int>()
        val encoded = ImageCompressionPolicy.encodeWithinLimit(
            maxBytes = 1000L,
            qualitySteps = intArrayOf(85, 75, 65),
        ) { quality ->
            tried += quality
            when (quality) {
                85 -> ByteArray(1500)
                75 -> ByteArray(900)
                else -> ByteArray(500)
            }
        }
        assertEquals(listOf(85, 75), tried)
        assertEquals(900, encoded?.size)

        val neverFits = ImageCompressionPolicy.encodeWithinLimit(
            maxBytes = 100L,
            qualitySteps = intArrayOf(85, 50),
        ) { ByteArray(500) }
        assertNull(neverFits)
    }
}
