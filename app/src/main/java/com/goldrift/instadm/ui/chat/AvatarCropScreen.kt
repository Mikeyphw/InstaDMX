package com.goldrift.instadm.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.goldrift.instadm.R
import com.goldrift.instadm.data.ImageCompressor
import com.goldrift.instadm.ui.components.confirm
import com.goldrift.instadm.ui.components.reject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt

private const val AVATAR_CROP_DECODE_MAX_EDGE = 2048

// The cropped square only needs the resolution the upload keeps; InboxState
// then re-encodes it within the group avatar byte cap.
private const val AVATAR_CROP_OUTPUT_MAX_EDGE = 1024

private val AVATAR_CROP_HORIZONTAL_PADDING = 24.dp
private val AVATAR_CROP_VERTICAL_PADDING = 20.dp

private sealed interface AvatarCropSource {
    data object Loading : AvatarCropSource
    data class Ready(val bitmap: Bitmap) : AvatarCropSource
    data object Failed : AvatarCropSource
}

/**
 * Full-screen 1:1 editor for a group photo. The user drags and pinches the
 * decoded bitmap behind a fixed square window; confirming writes only the
 * square inside that window and hands it to the normal upload path.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun GroupAvatarCropDialog(
    source: Uri,
    onChangeGroupAvatar: suspend (Uri) -> String?,
    onCancel: () -> Unit,
    onChooseAnother: () -> Unit,
    onUploaded: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var content by remember(source) { mutableStateOf<AvatarCropSource>(AvatarCropSource.Loading) }
    var transform by remember(source) { mutableStateOf(AvatarCropTransform()) }
    var windowPx by remember(source) { mutableFloatStateOf(0f) }
    var uploading by remember(source) { mutableStateOf(false) }
    var uploadError by remember(source) { mutableStateOf<String?>(null) }
    val bitmapHolder = remember(source) { CropBitmapHolder() }
    val readFailedMessage = stringResource(R.string.group_avatar_failed)
    val cropFailedMessage = stringResource(R.string.group_avatar_crop_failed)

    LaunchedEffect(source) {
        val decoded = withContext(Dispatchers.IO) {
            try {
                ImageCompressor.decodeOrientedBitmap(context, source, AVATAR_CROP_DECODE_MAX_EDGE)
            } catch (error: OutOfMemoryError) {
                Log.w("AvatarCrop", "Ran out of memory decoding the picked photo", error)
                null
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Log.w("AvatarCrop", "Could not decode the picked photo", error)
                null
            }
        }
        bitmapHolder.bitmap = decoded
        content = if (decoded == null) {
            AvatarCropSource.Failed
        } else {
            AvatarCropSource.Ready(decoded)
        }
    }

    DisposableEffect(source) {
        onDispose {
            bitmapHolder.bitmap
                ?.takeUnless { it.isRecycled }
                ?.recycle()
            bitmapHolder.bitmap = null
        }
    }

    fun upload() {
        val ready = content as? AvatarCropSource.Ready ?: return
        if (uploading || windowPx <= 0f) return
        val rect = avatarCropRect(
            imageWidth = ready.bitmap.width,
            imageHeight = ready.bitmap.height,
            windowPx = windowPx,
            transform = transform,
        )
        uploading = true
        uploadError = null
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                writeAvatarCrop(context, ready.bitmap, rect)
            }
            if (file == null) {
                uploadError = cropFailedMessage
                uploading = false
                haptic.reject()
                return@launch
            }
            val result = try {
                onChangeGroupAvatar(Uri.fromFile(file))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (error !is Exception) throw error
                Log.w("AvatarCrop", "Group avatar upload failed", error)
                cropFailedMessage
            } finally {
                file.delete()
                uploading = false
            }
            if (result == null) {
                haptic.confirm()
                onUploaded()
            } else {
                uploadError = result
                haptic.reject()
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!uploading) onCancel() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                CropToolbar(
                    uploading = uploading,
                    confirmEnabled = content is AvatarCropSource.Ready &&
                        windowPx > 0f &&
                        !uploading,
                    onCancel = onCancel,
                    onConfirm = ::upload,
                )
                if (uploadError != null) {
                    CropErrorBanner(
                        message = uploadError.orEmpty(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                when (val current = content) {
                    AvatarCropSource.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingIndicator()
                        }
                    }

                    AvatarCropSource.Failed -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(32.dp),
                                )
                                Spacer(Modifier.size(12.dp))
                                Text(
                                    text = readFailedMessage,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.size(8.dp))
                                TextButton(onClick = onChooseAnother) {
                                    Text(stringResource(R.string.group_avatar_crop_choose_another))
                                }
                            }
                        }
                    }

                    is AvatarCropSource.Ready -> {
                        val density = LocalDensity.current
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = AVATAR_CROP_VERTICAL_PADDING),
                            contentAlignment = Alignment.Center,
                        ) {
                            val horizontalPaddingPx = with(density) {
                                (AVATAR_CROP_HORIZONTAL_PADDING * 2).toPx()
                            }
                            val availablePx = minOf(
                                constraints.maxWidth.toFloat(),
                                constraints.maxHeight.toFloat(),
                            )
                            val resolvedWindowPx = (availablePx - horizontalPaddingPx)
                                .coerceAtLeast(1f)
                            SideEffect { windowPx = resolvedWindowPx }
                            AvatarCropViewport(
                                bitmap = current.bitmap,
                                windowPx = resolvedWindowPx,
                                transform = transform,
                                onTransform = { transform = it },
                            )
                        }
                        Text(
                            text = stringResource(R.string.group_avatar_crop_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = AVATAR_CROP_HORIZONTAL_PADDING,
                                    end = AVATAR_CROP_HORIZONTAL_PADDING,
                                    bottom = AVATAR_CROP_VERTICAL_PADDING,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CropToolbar(
    uploading: Boolean,
    confirmEnabled: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(
            onClick = { if (!uploading) onCancel() },
            enabled = !uploading,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.chat_cancel),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.group_avatar_crop_title),
            style = MaterialTheme.typography.titleLargeEmphasized,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        Button(
            onClick = onConfirm,
            enabled = confirmEnabled,
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        ) {
            if (uploading) {
                LoadingIndicator(modifier = Modifier.size(18.dp))
            } else {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.group_avatar_crop_confirm))
            }
        }
    }
}

@Composable
private fun AvatarCropViewport(
    bitmap: Bitmap,
    windowPx: Float,
    transform: AvatarCropTransform,
    onTransform: (AvatarCropTransform) -> Unit,
) {
    val density = LocalDensity.current
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val baseScale = avatarCropBaseScale(bitmap.width, bitmap.height, windowPx)
    val effectiveTransform = clampAvatarCropTransform(
        transform = transform,
        imageWidth = bitmap.width,
        imageHeight = bitmap.height,
        windowPx = windowPx,
    )
    val windowDp = with(density) { windowPx.toDp() }
    val currentTransform by rememberUpdatedState(transform)
    val currentOnTransform by rememberUpdatedState(onTransform)
    val cropAreaLabel = stringResource(R.string.group_avatar_crop_area_cd)

    Box(
        modifier = Modifier
            .size(windowDp)
            .clipToBounds()
            .background(Color.Black)
            .semantics { contentDescription = cropAreaLabel }
            .pointerInput(bitmap, windowPx) {
                detectTransformGestures { centroid, pan, zoomChange, _ ->
                    currentOnTransform(
                        avatarCropTransformAfterGesture(
                            current = currentTransform,
                            panX = pan.x,
                            panY = pan.y,
                            zoomChange = zoomChange,
                            focusX = centroid.x,
                            focusY = centroid.y,
                            imageWidth = bitmap.width,
                            imageHeight = bitmap.height,
                            windowPx = windowPx,
                        ),
                    )
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val scale = baseScale * effectiveTransform.zoom
            if (scale <= 0f) return@Canvas
            val drawWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val drawHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            val drawLeft = ((windowPx - drawWidth) / 2f + effectiveTransform.offsetX).roundToInt()
            val drawTop = ((windowPx - drawHeight) / 2f + effectiveTransform.offsetY).roundToInt()
            drawImage(
                image = image,
                dstOffset = IntOffset(drawLeft, drawTop),
                dstSize = IntSize(drawWidth, drawHeight),
                filterQuality = FilterQuality.High,
            )

            val third = size.width / 3f
            val gridColor = Color.White.copy(alpha = 0.45f)
            for (index in 1..2) {
                val line = third * index
                drawLine(
                    color = gridColor,
                    start = Offset(line, 0f),
                    end = Offset(line, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = gridColor,
                    start = Offset(0f, line),
                    end = Offset(size.width, line),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            drawRect(
                color = Color.White.copy(alpha = 0.7f),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun CropErrorBanner(message: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private class CropBitmapHolder {
    var bitmap: Bitmap? = null
}

/**
 * Writes the square selected by [rect] as a lossless PNG. InboxState then
 * applies the existing group avatar JPEG cap before uploading, so the source is
 * encoded only once after cropping.
 */
private fun writeAvatarCrop(context: Context, bitmap: Bitmap, rect: AvatarCropRect): File? {
    if (rect.size <= 0) return null
    val directory = File(context.cacheDir, "avatar-crops").apply { mkdirs() }
    val target = File(directory, "crop-${UUID.randomUUID()}.png")
    var square: Bitmap? = null
    var output: Bitmap? = null
    return try {
        square = Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.size, rect.size)
        output = if (rect.size > AVATAR_CROP_OUTPUT_MAX_EDGE) {
            Bitmap.createScaledBitmap(
                square,
                AVATAR_CROP_OUTPUT_MAX_EDGE,
                AVATAR_CROP_OUTPUT_MAX_EDGE,
                true,
            )
        } else {
            square
        }
        var completed = false
        try {
            FileOutputStream(target).use { stream ->
                if (!output.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    return null
                }
            }
            completed = true
        } finally {
            if (!completed) target.delete()
        }
        target
    } catch (error: OutOfMemoryError) {
        Log.w("AvatarCrop", "Ran out of memory cropping the group photo", error)
        target.delete()
        null
    } catch (cancellation: CancellationException) {
        target.delete()
        throw cancellation
    } catch (error: Exception) {
        Log.w("AvatarCrop", "Could not write the cropped group photo", error)
        target.delete()
        null
    } finally {
        if (output != null && output !== square) output.recycle()
        // createBitmap returns the source itself for a full-rect crop of an
        // immutable bitmap; that source is owned by the caller's holder.
        if (square != null && square !== bitmap) square.recycle()
    }
}
