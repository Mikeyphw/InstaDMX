package com.goldrift.instadm.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.goldrift.instadm.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** A picked or captured attachment, described before its bytes are uploaded. */
data class PickedMedia(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    /** Byte count reported by the provider, or -1 when unknown. */
    val sizeBytes: Long,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Int = 0,
) {
    val kind: String
        get() = MediaPolicy.kind(mimeType)

    val maxBytes: Long
        get() = MediaPolicy.maxBytes(mimeType)
}

/** A friendly, user-facing ingest failure. */
class MediaPickException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Streams a content URI into app-private storage for the outbox.
 *
 * Providers may not report a size, so [copyTo] enforces the limit while
 * streaming instead of trusting `OpenableColumns.SIZE`.
 */
class MediaReader(context: Context) {
    private val appContext = context.applicationContext

    suspend fun prepare(uri: Uri): PickedMedia = withContext(Dispatchers.IO) {
        CameraCapture.prune(appContext)
        try {
            val fileName = queryFileName(uri)
            val mimeType = MediaPolicy.normalizeMimeType(
                appContext.contentResolver.getType(uri),
                fileName,
            )
            if (!MediaPolicy.isPickable(mimeType)) {
                throw MediaPickException(
                    appContext.getString(R.string.chat_media_unsupported, mimeType),
                )
            }

            val sizeBytes = querySize(uri)
            val limit = MediaPolicy.maxBytes(mimeType)
            val canTransform = MediaPolicy.isCompressibleImage(mimeType) ||
                MediaPolicy.isTranscodableVideo(mimeType)
            if (sizeBytes > limit && !canTransform) {
                throw MediaPickException(
                    appContext.getString(
                        R.string.chat_media_too_large,
                        formatMediaBytes(sizeBytes),
                        formatMediaBytes(limit),
                    ),
                )
            }

            val metadata = probeMetadata(uri, mimeType)
            if (MediaPolicy.isTranscodableVideo(mimeType)) {
                val videoPlan = VideoTranscodePolicy.plan(
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    width = metadata.width,
                    height = metadata.height,
                    durationMs = metadata.durationMs,
                    maxBytes = limit,
                )
                if (videoPlan is VideoTranscodePlan.TooLong) {
                    throw MediaPickException(
                        appContext.getString(
                            R.string.chat_media_video_too_long,
                            formatMediaBytes(limit),
                        ),
                    )
                }
            }
            PickedMedia(
                uri = uri,
                fileName = fileName,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                width = metadata.width,
                height = metadata.height,
                durationMs = metadata.durationMs,
            )
        } catch (error: MediaPickException) {
            throw error
        } catch (error: Exception) {
            throw MediaPickException(
                appContext.getString(R.string.chat_media_unreadable),
                error,
            )
        }
    }

    /**
     * Streams [picked] directly into [target] in bounded chunks while enforcing
     * [PickedMedia.maxBytes], or compresses oversized/HEIC images to JPEG.
     * Returns the effective metadata for the staged file.
     */
    suspend fun copyTo(
        picked: PickedMedia,
        target: File,
        onProgress: (Float) -> Unit = {},
    ): PickedMedia = withContext(Dispatchers.IO) {
        val limit = picked.maxBytes
        val imagePlan = ImageCompressionPolicy.plan(
            mimeType = picked.mimeType,
            sizeBytes = picked.sizeBytes,
            width = picked.width,
            height = picked.height,
        )
        if (imagePlan is ImageCompressionPlan.Compress) {
            onProgress(-1f)
            return@withContext compressImageTo(picked, target, limit)
        }
        val videoPlan = VideoTranscodePolicy.plan(
            mimeType = picked.mimeType,
            sizeBytes = picked.sizeBytes,
            width = picked.width,
            height = picked.height,
            durationMs = picked.durationMs,
            maxBytes = limit,
        )
        when (videoPlan) {
            is VideoTranscodePlan.TooLong -> throw MediaPickException(
                appContext.getString(R.string.chat_media_video_too_long, formatMediaBytes(limit)),
            )
            is VideoTranscodePlan.Transcode -> {
                onProgress(-1f)
                return@withContext transcodeVideoTo(picked, target, videoPlan, limit, onProgress)
            }
            is VideoTranscodePlan.PassThrough -> Unit
        }
        try {
            val input = appContext.contentResolver.openInputStream(picked.uri)
                ?: throw MediaPickException(appContext.getString(R.string.chat_media_unreadable))

            input.use { stream ->
                when (val result = copyStreamWithLimit(stream, target, limit)) {
                    is StreamCopyResult.Success -> picked.copy(sizeBytes = result.bytesWritten)
                    is StreamCopyResult.Empty -> throw MediaPickException(
                        appContext.getString(R.string.chat_media_empty),
                    )
                    is StreamCopyResult.TooLarge -> {
                        when {
                            MediaPolicy.isCompressibleImage(picked.mimeType) -> {
                                onProgress(-1f)
                                compressImageTo(picked, target, limit)
                            }
                            MediaPolicy.isTranscodableVideo(picked.mimeType) -> {
                                val fallbackPlan = VideoTranscodePolicy.plan(
                                    mimeType = picked.mimeType,
                                    sizeBytes = result.bytesRead,
                                    width = picked.width,
                                    height = picked.height,
                                    durationMs = picked.durationMs,
                                    maxBytes = limit,
                                )
                                when (fallbackPlan) {
                                    is VideoTranscodePlan.Transcode -> {
                                        onProgress(-1f)
                                        transcodeVideoTo(picked, target, fallbackPlan, limit, onProgress)
                                    }
                                    is VideoTranscodePlan.TooLong -> throw MediaPickException(
                                        appContext.getString(
                                            R.string.chat_media_video_too_long,
                                            formatMediaBytes(limit),
                                        ),
                                    )
                                    is VideoTranscodePlan.PassThrough -> throw MediaPickException(
                                        appContext.getString(
                                            R.string.chat_media_too_large,
                                            formatMediaBytes(result.bytesRead),
                                            formatMediaBytes(limit),
                                        ),
                                    )
                                }
                            }
                            else -> throw MediaPickException(
                                appContext.getString(
                                    R.string.chat_media_too_large,
                                    formatMediaBytes(result.bytesRead),
                                    formatMediaBytes(limit),
                                ),
                            )
                        }
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            target.delete()
            throw cancellation
        } catch (error: MediaPickException) {
            throw error
        } catch (error: Exception) {
            target.delete()
            throw MediaPickException(
                appContext.getString(R.string.chat_media_unreadable),
                error,
            )
        }
    }

    private suspend fun transcodeVideoTo(
        picked: PickedMedia,
        target: File,
        plan: VideoTranscodePlan.Transcode,
        limit: Long,
        onProgress: (Float) -> Unit,
    ): PickedMedia {
        val transcoded = try {
            VideoTranscoder.transcodeToMp4(
                context = appContext,
                uri = picked.uri,
                target = target,
                plan = plan,
                maxBytes = limit,
                onProgress = onProgress,
            )
        } catch (cancellation: CancellationException) {
            target.delete()
            throw cancellation
        } catch (error: Exception) {
            AppLog.w("MediaReader", "Video transcoding failed for ${picked.mimeType}", error)
            target.delete()
            throw MediaPickException(
                appContext.getString(R.string.chat_media_video_transcode_failed),
                error,
            )
        } ?: throw MediaPickException(
            appContext.getString(
                R.string.chat_media_too_large,
                formatMediaBytes(picked.sizeBytes.coerceAtLeast(limit + 1)),
                formatMediaBytes(limit),
            ),
        )
        return picked.copy(
            fileName = VideoTranscodePolicy.mp4FileName(picked.fileName),
            mimeType = "video/mp4",
            sizeBytes = transcoded.sizeBytes,
            width = if (transcoded.width > 0) transcoded.width else picked.width,
            height = if (transcoded.height > 0) transcoded.height else picked.height,
            durationMs = if (transcoded.durationMs > 0) transcoded.durationMs else picked.durationMs,
        )
    }

    private fun compressImageTo(picked: PickedMedia, target: File, limit: Long): PickedMedia {
        val compressed = try {
            ImageCompressor.compressToJpeg(
                context = appContext,
                uri = picked.uri,
                target = target,
                maxBytes = limit,
            )
        } catch (error: Exception) {
            target.delete()
            throw MediaPickException(
                appContext.getString(R.string.chat_media_unreadable),
                error,
            )
        } ?: throw MediaPickException(
            appContext.getString(
                R.string.chat_media_too_large,
                formatMediaBytes(picked.sizeBytes.coerceAtLeast(limit + 1)),
                formatMediaBytes(limit),
            ),
        )
        return picked.copy(
            fileName = ImageCompressionPolicy.jpegFileName(picked.fileName),
            mimeType = "image/jpeg",
            sizeBytes = compressed.sizeBytes,
            width = compressed.width,
            height = compressed.height,
        )
    }

    private fun queryFileName(uri: Uri): String {
        var displayName: String? = null
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    displayName = cursor.getString(0)
                }
            }
        }

        val name = displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "upload"
        return name.replace('/', '_').replace('\\', '_').take(120)
    }

    private fun querySize(uri: Uri): Long {
        var size = -1L
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    size = cursor.getLong(0)
                }
            }
        }
        return size
    }

    private fun probeMetadata(uri: Uri, mimeType: String): MediaMetadata {
        return when (MediaPolicy.kind(mimeType)) {
            "image" -> probeImage(uri)
            "video", "audio" -> probeAv(uri)
            else -> MediaMetadata()
        }
    }

    private fun probeImage(uri: Uri): MediaMetadata {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        }
        var width = options.outWidth.coerceAtLeast(0)
        var height = options.outHeight.coerceAtLeast(0)
        val orientation = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull()
        if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        ) {
            val tmp = width
            width = height
            height = tmp
        }
        return MediaMetadata(width = width, height = height)
    }

    private fun probeAv(uri: Uri): MediaMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            MediaMetadata(
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull()
                    ?.coerceAtLeast(0)
                    ?: 0,
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()
                    ?.coerceAtLeast(0)
                    ?: 0,
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toIntOrNull()
                    ?.coerceAtLeast(0)
                    ?: 0,
            )
        } catch (error: Exception) {
            MediaMetadata()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private data class MediaMetadata(
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Int = 0,
    )
}

/** Camera captures are written here and shared through the app's FileProvider. */
data class CaptureTarget(val uri: Uri, val file: File)

object CameraCapture {
    private const val CAPTURE_DIR = "outgoing"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    fun newTarget(context: Context): CaptureTarget =
        newTarget(context, extension = "jpg")

    fun newVideoTarget(context: Context): CaptureTarget =
        newTarget(context, extension = "mp4")

    private fun newTarget(context: Context, extension: String): CaptureTarget {
        val directory = File(context.cacheDir, CAPTURE_DIR).apply { mkdirs() }
        val file = File(directory, "capture-${UUID.randomUUID()}.$extension")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return CaptureTarget(uri, file)
    }

    /** Clears captured photos that a pending-send retry no longer needs. */
    fun prune(context: Context) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        File(context.cacheDir, CAPTURE_DIR)
            .listFiles()
            ?.forEach { file ->
                if (file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
    }
}

internal sealed interface StreamCopyResult {
    data class Success(val bytesWritten: Long) : StreamCopyResult
    data object Empty : StreamCopyResult
    data class TooLarge(val bytesRead: Long) : StreamCopyResult
}

internal fun copyStreamWithLimit(
    input: InputStream,
    target: File,
    maxBytes: Long,
    bufferSize: Int = 64 * 1024,
): StreamCopyResult {
    target.parentFile?.mkdirs()
    val buffer = ByteArray(bufferSize)
    var total = 0L
    var completed = false
    try {
        FileOutputStream(target).use { output ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) {
                    return StreamCopyResult.TooLarge(total)
                }
                output.write(buffer, 0, count)
            }
        }
        if (total == 0L) return StreamCopyResult.Empty
        completed = true
        return StreamCopyResult.Success(total)
    } finally {
        if (!completed) {
            target.delete()
        }
    }
}
