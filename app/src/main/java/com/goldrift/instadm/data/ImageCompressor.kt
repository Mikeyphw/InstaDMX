package com.goldrift.instadm.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

sealed interface ImageCompressionPlan {
    data object PassThrough : ImageCompressionPlan
    data class Compress(val targetWidth: Int, val targetHeight: Int) : ImageCompressionPlan
}

object ImageCompressionPolicy {
    const val MAX_EDGE_PX = 2048
    const val COMPRESS_SIZE_THRESHOLD_BYTES = 2L * 1024 * 1024
    val QUALITY_STEPS = intArrayOf(85, 75, 65, 50, 35)

    fun plan(mimeType: String, sizeBytes: Long, width: Int, height: Int): ImageCompressionPlan {
        if (!MediaPolicy.isCompressibleImage(mimeType)) {
            return ImageCompressionPlan.PassThrough
        }
        val mustConvert = !MediaPolicy.isAllowed(mimeType)
        val tooLarge = sizeBytes > COMPRESS_SIZE_THRESHOLD_BYTES
        val tooWide = maxOf(width, height) > MAX_EDGE_PX
        if (!mustConvert && !tooLarge && !tooWide) {
            return ImageCompressionPlan.PassThrough
        }
        val (targetWidth, targetHeight) = scaledDimensions(width, height, MAX_EDGE_PX)
        return ImageCompressionPlan.Compress(targetWidth, targetHeight)
    }

    fun scaledDimensions(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxEdge <= 0) return 0 to 0
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        val scale = maxEdge.toDouble() / longest.toDouble()
        val outWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val outHeight = (height * scale).roundToInt().coerceAtLeast(1)
        return outWidth to outHeight
    }

    fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        if (width <= 0 || height <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var inSampleSize = 1
        val halfHeight = height / 2
        val halfWidth = width / 2
        while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    fun jpegFileName(originalName: String): String {
        val trimmed = originalName.trim().ifEmpty { "upload" }
        val dot = trimmed.lastIndexOf('.')
        val stem = if (dot > 0) trimmed.substring(0, dot) else trimmed
        return "$stem.jpg"
    }

    fun encodeWithinLimit(
        maxBytes: Long,
        qualitySteps: IntArray = QUALITY_STEPS,
        encodeAtQuality: (Int) -> ByteArray?,
    ): ByteArray? {
        for (quality in qualitySteps) {
            val encoded = encodeAtQuality(quality) ?: continue
            if (encoded.isNotEmpty() && encoded.size <= maxBytes) {
                return encoded
            }
        }
        return null
    }
}

internal data class CompressedImageResult(
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

internal object ImageCompressor {
    fun compressToJpeg(
        context: Context,
        uri: Uri,
        target: File,
        maxBytes: Long = MediaPolicy.MAX_IMAGE_BYTES,
        maxEdge: Int = ImageCompressionPolicy.MAX_EDGE_PX,
    ): CompressedImageResult? {
        val bitmap = decodeOrientedBitmap(context, uri, maxEdge) ?: return null
        return try {
            val encoded = ImageCompressionPolicy.encodeWithinLimit(maxBytes) { quality ->
                val out = ByteArrayOutputStream()
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                    out.toByteArray()
                } else {
                    null
                }
            } ?: return null

            target.parentFile?.mkdirs()
            var completed = false
            try {
                FileOutputStream(target).use { it.write(encoded) }
                completed = true
            } finally {
                if (!completed) target.delete()
            }
            CompressedImageResult(
                width = bitmap.width,
                height = bitmap.height,
                sizeBytes = encoded.size.toLong(),
            )
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Decodes [uri] with EXIF rotation applied, scaled so the longest edge is at
     * most [maxEdge]. Small images stay at their native size. Returns null when
     * the source cannot be decoded.
     */
    internal fun decodeOrientedBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoder(context, uri, maxEdge)
        } else {
            decodeWithBitmapFactory(context, uri, maxEdge)
        }
    }

    private fun decodeWithImageDecoder(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (targetW, targetH) = ImageCompressionPolicy.scaledDimensions(
                info.size.width,
                info.size.height,
                maxEdge,
            )
            if (targetW > 0 && targetH > 0) {
                decoder.setTargetSize(targetW, targetH)
            }
        }
    }

    private fun decodeWithBitmapFactory(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val rawWidth = bounds.outWidth
        val rawHeight = bounds.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) return null

        val (targetW, targetH) = ImageCompressionPolicy.scaledDimensions(rawWidth, rawHeight, maxEdge)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageCompressionPolicy.calculateInSampleSize(rawWidth, rawHeight, targetW, targetH)
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: return null

        val oriented = applyExifOrientation(context, uri, decoded)
        val (finalW, finalH) = ImageCompressionPolicy.scaledDimensions(oriented.width, oriented.height, maxEdge)
        if (finalW <= 0 || finalH <= 0 || (oriented.width == finalW && oriented.height == finalH)) {
            return oriented
        }
        val scaled = Bitmap.createScaledBitmap(oriented, finalW, finalH, true)
        if (scaled !== oriented) {
            oriented.recycle()
        }
        return scaled
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) {
            bitmap.recycle()
        }
        return transformed
    }
}
