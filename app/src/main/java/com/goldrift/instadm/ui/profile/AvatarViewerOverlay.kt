package com.goldrift.instadm.ui.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.chat.canSwipeToDismiss
import com.goldrift.instadm.ui.chat.clampImagePan
import com.goldrift.instadm.ui.chat.clampImageScale
import com.goldrift.instadm.ui.chat.doubleTapZoomTarget
import kotlinx.coroutines.launch

/** One remote avatar handed to the zoomable popup. */
data class AvatarViewerRequest(
    val url: String,
    val contentDescription: String = "",
)

internal val AvatarViewerRequestSaver: Saver<AvatarViewerRequest?, Any> = mapSaver(
    save = { request ->
        if (request == null) {
            emptyMap()
        } else {
            mapOf("url" to request.url, "description" to request.contentDescription)
        }
    },
    restore = { values ->
        if (values.isEmpty()) {
            null
        } else {
            AvatarViewerRequest(
                url = values["url"] as String,
                contentDescription = values["description"] as String,
            )
        }
    },
)

/**
 * Full-screen avatar popup. It uses its own dialog window so it sits above the
 * profile sheet and its back press dismisses only the image, leaving the sheet
 * and the inbox selection underneath untouched.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AvatarViewerOverlay(
    request: AvatarViewerRequest?,
    onDismiss: () -> Unit,
) {
    if (request == null) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            key(request.url) {
                ZoomableAvatar(
                    url = request.url,
                    avatarDescription = request.contentDescription,
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .padding(top = 8.dp, end = 12.dp),
            ) {
                FilledTonalIconButton(
                    onClick = onDismiss,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.avatar_viewer_close),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ZoomableAvatar(
    url: String,
    avatarDescription: String,
) {
    val context = LocalContext.current
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()
    val scale = remember(url) { Animatable(1f) }
    val offsetX = remember(url) { Animatable(0f) }
    val offsetY = remember(url) { Animatable(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val label = avatarDescription.ifBlank { stringResource(R.string.profile_photo) }

    LaunchedEffect(viewportSize) {
        if (viewportSize.width > 0 && viewportSize.height > 0 && !canSwipeToDismiss(scale.value)) {
            val (clampedX, clampedY) = clampImagePan(
                offsetX = offsetX.value,
                offsetY = offsetY.value,
                scale = scale.value,
                viewportWidth = viewportSize.width.toFloat(),
                viewportHeight = viewportSize.height.toFloat(),
            )
            offsetX.snapTo(clampedX)
            offsetY.snapTo(clampedY)
        }
    }

    val latestLabel by rememberUpdatedState(label)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(url) {
                detectTapGestures(
                    onDoubleTap = { tap ->
                        val target = doubleTapZoomTarget(
                            currentScale = scale.value,
                            tapX = tap.x,
                            tapY = tap.y,
                            viewportWidth = viewportSize.width.toFloat(),
                            viewportHeight = viewportSize.height.toFloat(),
                        )
                        scope.launch {
                            launch { scale.animateTo(target.scale, motion.defaultSpatialSpec()) }
                            launch { offsetX.animateTo(target.offsetX, motion.defaultSpatialSpec()) }
                            launch { offsetY.animateTo(target.offsetY, motion.defaultSpatialSpec()) }
                        }
                    },
                )
            }
            .pointerInput(url) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var hadPinch = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        val zoomChange = if (pressed.size >= 2) event.calculateZoom() else 1f
                        val panChange = event.calculatePan()
                        val zoomedIn = !canSwipeToDismiss(scale.value)

                        if (pressed.size >= 2 || zoomedIn) {
                            if (pressed.size >= 2) hadPinch = true
                            val nextScale = clampImageScale(scale.value * zoomChange)
                            val centroid = event.calculateCentroid(useCurrent = false)
                            val width = viewportSize.width.toFloat()
                            val height = viewportSize.height.toFloat()
                            val scaleFactor = if (scale.value > 0f) nextScale / scale.value else 1f
                            val rawX = if (pressed.size >= 2 && centroid != Offset.Unspecified) {
                                (offsetX.value + panChange.x) * scaleFactor +
                                    (width / 2f - centroid.x) * (scaleFactor - 1f)
                            } else {
                                offsetX.value + panChange.x
                            }
                            val rawY = if (pressed.size >= 2 && centroid != Offset.Unspecified) {
                                (offsetY.value + panChange.y) * scaleFactor +
                                    (height / 2f - centroid.y) * (scaleFactor - 1f)
                            } else {
                                offsetY.value + panChange.y
                            }
                            val (clampedX, clampedY) = clampImagePan(
                                offsetX = rawX,
                                offsetY = rawY,
                                scale = nextScale,
                                viewportWidth = width,
                                viewportHeight = height,
                            )
                            scope.launch {
                                scale.snapTo(nextScale)
                                offsetX.snapTo(clampedX)
                                offsetY.snapTo(clampedY)
                            }
                            event.changes.forEach { change ->
                                if (change.positionChange() != Offset.Zero) change.consume()
                            }
                        }
                    }
                    if (hadPinch && canSwipeToDismiss(scale.value)) {
                        scope.launch {
                            launch { scale.animateTo(1f, motion.fastSpatialSpec()) }
                            launch { offsetX.animateTo(0f, motion.fastSpatialSpec()) }
                            launch { offsetY.animateTo(0f, motion.fastSpatialSpec()) }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (url.isBlank()) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = latestLabel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(120.dp),
            )
        } else {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
                    .build(),
                contentDescription = latestLabel,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                        translationX = offsetX.value
                        translationY = offsetY.value
                    },
                loading = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val loading = stringResource(R.string.avatar_viewer_loading)
                        LoadingIndicator(
                            modifier = Modifier.semantics { contentDescription = loading },
                        )
                    }
                },
                error = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.avatar_viewer_error),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                },
            )
        }
    }
}
