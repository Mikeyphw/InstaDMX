package com.goldrift.instadm.ui.chat

import io.github.mikeyphw.instadmx.media.MediaExportRequest
import io.github.mikeyphw.instadmx.media.rememberMediaExporter
import android.app.Activity
import android.content.Context
import android.content.ClipData
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.IconToggleButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.state.rememberMuteButtonState
import androidx.media3.ui.compose.state.rememberPlayPauseButtonState
import androidx.media3.ui.compose.state.rememberPlaybackSpeedState
import androidx.media3.ui.compose.state.rememberProgressStateWithTickInterval
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.goldrift.instadm.R
import com.goldrift.instadm.data.MessageMedia
import io.github.mikeyphw.instadmx.media.exportFormat
import io.github.mikeyphw.instadmx.media.usableCacheFile
import com.goldrift.instadm.ui.components.segmentFrequentTick
import com.goldrift.instadm.ui.components.segmentTick
import com.goldrift.instadm.ui.components.thresholdActivated
import com.goldrift.instadm.ui.components.toggle
import com.goldrift.instadm.ui.theme.InstaDMTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.sign
import kotlin.time.Duration.Companion.milliseconds

internal val MediaViewerRequestSaver = Saver<MediaViewerRequest?, String>(
    save = { request -> request?.let(::encodeMediaViewerRequest) },
    restore = { encoded -> decodeMediaViewerRequest(encoded) },
)

/**
 * Full-screen in-window media viewer for photos, stickers, GIFs, videos, and
 * reels. Runs inside the host window rather than a separate Dialog so vertical
 * swipe-to-dismiss and system predictive back reveal the live chat underneath.
 */
@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MediaViewerOverlay(
    request: MediaViewerRequest?,
    loadMedia: MediaLoader?,
    voicePlayer: VoicePlayer,
    dynamicColor: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onPageChanged: (Int) -> Unit = {},
    observeRestrictedParts: ((String) -> Flow<Set<Pair<String, Int>>>)? = null,
) {
    var shownRequest by remember { mutableStateOf<MediaViewerRequest?>(null) }
    // Keep generation and open state saveable so configuration changes preserve the
    // key(openGeneration) scope instead of resetting pager and video playback state.
    var openGeneration by rememberSaveable { mutableIntStateOf(0) }
    var wasOpen by rememberSaveable { mutableStateOf(false) }
    if (request != null) {
        if (shouldStartNewViewerSession(wasOpen = wasOpen, previous = shownRequest, current = request)) {
            openGeneration++
        }
        wasOpen = true
        shownRequest = request
    } else {
        wasOpen = false
    }

    // Do not render a restored viewer until the persisted policy is known.
    // When an observed restriction arrives, remove the viewer content before dismissing it.
    val activeRequest = request ?: shownRequest
    var policyAllowed by remember(activeRequest?.threadId, activeRequest?.items, openGeneration, observeRestrictedParts) {
        mutableStateOf(observeRestrictedParts == null)
    }
    val latestDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(request?.threadId, request?.items, openGeneration, observeRestrictedParts) {
        val active = request ?: return@LaunchedEffect
        val observer = observeRestrictedParts ?: return@LaunchedEffect
        try {
            observer(active.threadId).collect { restricted ->
                policyAllowed = active.items.none { it.media.isRestricted || (it.messageId to it.media.partIndex) in restricted }
                if (!policyAllowed) latestDismiss()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            policyAllowed = false
            latestDismiss()
        }
    }
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = request != null && policyAllowed,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(motion.fastEffectsSpec()) +
            scaleIn(initialScale = 0.94f, animationSpec = motion.defaultSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) +
            scaleOut(targetScale = 0.94f, animationSpec = motion.fastSpatialSpec()),
        label = "mediaViewerOverlay",
    ) {
        val active = shownRequest ?: return@AnimatedVisibility
        if (!policyAllowed) return@AnimatedVisibility
        key(openGeneration) {
            InstaDMTheme(darkTheme = true, dynamicColor = dynamicColor) {
                MediaViewerContent(
                    request = active,
                    loadMedia = loadMedia,
                    voicePlayer = voicePlayer,
                    onPageChanged = onPageChanged,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaViewerContent(
    request: MediaViewerRequest,
    loadMedia: MediaLoader?,
    voicePlayer: VoicePlayer,
    onPageChanged: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (request.items.isEmpty() || request.items.any { !isViewableChatMedia(it.media) }) {
        LaunchedEffect(request) { onDismiss() }
        return
    }
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme

    // Force light-on-dark system bar icons over the dark viewer regardless of app theme.
    DisposableEffect(view) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousLightStatus = controller?.isAppearanceLightStatusBars
        val previousLightNav = controller?.isAppearanceLightNavigationBars
        if (controller != null) {
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
        onDispose {
            if (controller != null) {
                if (previousLightStatus != null) {
                    controller.isAppearanceLightStatusBars = previousLightStatus
                }
                if (previousLightNav != null) {
                    controller.isAppearanceLightNavigationBars = previousLightNav
                }
            }
        }
    }

    val safeInitial = request.initialIndex.coerceIn(0, (request.items.size - 1).coerceAtLeast(0))
    // Key the pager state on the window shape so an oversized gallery sliced during
    // state restoration starts at the rebased initialIndex instead of the pre-slice index.
    val pagerState = key(request.items.firstOrNull()?.key, request.items.size) {
        rememberPagerState(
            initialPage = safeInitial,
            pageCount = { request.items.size },
        )
    }
    val latestOnPageChanged by rememberUpdatedState(onPageChanged)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page -> latestOnPageChanged(page) }
    }
    val currentItem = request.items.getOrElse(pagerState.currentPage) { request.items.first() }
    val readyFiles = remember { mutableStateMapOf<String, File>() }
    val loopOverrides = remember { mutableStateMapOf<String, Boolean>() }
    val currentLoop = loopOverrides[currentItem.key] ?: (currentItem.media.isReel || currentItem.media.type == "gif")
    val currentReadyFile = readyFiles[currentItem.key]
    val exporter = rememberMediaExporter(loadMedia)

    var chromeVisible by rememberSaveable { mutableStateOf(false) }
    var activePageZoomed by remember { mutableStateOf(false) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(pagerState.settledPage) {
        activePageZoomed = false
    }

    // Predictive back gesture state.
    val navigationState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = navigationState,
        isBackEnabled = true,
        onBackCompleted = onDismiss,
    )
    val backEvent = (navigationState.transitionState as? NavigationEventTransitionState.InProgress)
        ?.latestEvent
    val rawBackProgress = backEvent?.progress ?: 0f
    val backEdge = backEvent?.swipeEdge ?: NavigationEvent.EDGE_LEFT
    val backProgress by animateFloatAsState(
        targetValue = rawBackProgress,
        animationSpec = motion.fastSpatialSpec(),
        label = "viewerBackProgress",
    )

    // Vertical swipe-to-dismiss state.
    val dragOffsetY = remember { Animatable(0f) }
    var dismissing by remember { mutableStateOf(false) }

    val latestZoomed = rememberUpdatedState(activePageZoomed)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    val containerHeightPx = containerSize.height.toFloat().coerceAtLeast(1f)
    val containerWidthPx = containerSize.width.toFloat().coerceAtLeast(1f)
    val dragTransform = mediaDismissTransform(
        offsetPx = dragOffsetY.value,
        containerHeightPx = containerHeightPx,
    )

    val backScale = 1f - 0.14f * backProgress
    val backShiftX = (if (backEdge == NavigationEvent.EDGE_LEFT) 1f else -1f) *
        backProgress * (containerWidthPx * 0.08f)
    val backCornerDp = 28f * backProgress
    val backBackdropAlpha = (1f - 0.65f * backProgress).coerceIn(0f, 1f)
    val backChromeAlpha = (1f - backProgress * 4f).coerceIn(0f, 1f)

    val combinedScale = (dragTransform.scale * backScale).coerceIn(0.72f, 1f)
    val combinedCornerDp = maxOf(dragTransform.cornerDp, backCornerDp).dp
    val combinedBackdropAlpha = (dragTransform.backdropAlpha * backBackdropAlpha).coerceIn(0f, 1f)
    val combinedChromeAlpha = (dragTransform.chromeAlpha * backChromeAlpha).coerceIn(0f, 1f)

    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val flingVelocityPx = with(density) { 900.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            // Absorb stray touches so nothing reaches the underlying chat screen.
            .pointerInput(Unit) {
                detectTapGestures(onTap = { chromeVisible = !chromeVisible })
            },
    ) {
        // Dark tonal backdrop that fades smoothly to reveal the live chat behind.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = combinedBackdropAlpha }
                .background(ViewerBackdropColor),
        )

        // Media canvas with vertical swipe-to-dismiss and predictive back transform.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = backShiftX
                    translationY = dragOffsetY.value
                    scaleX = combinedScale
                    scaleY = combinedScale
                    clip = combinedCornerDp > 0.dp
                    shape = RoundedCornerShape(combinedCornerDp)
                }
                .pointerInput(dismissThresholdPx, flingVelocityPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (dismissing || latestZoomed.value) return@awaitEachGesture
                        val touchSlop = viewConfiguration.touchSlop
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)
                        var totalDx = 0f
                        var totalDy = 0f
                        var lockedVertical = false
                        var armedHaptic = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.isEmpty()) break
                            if (activeChanges.size > 1 || latestZoomed.value) {
                                // Yield immediately to multi-touch pinch or zoomed pan.
                                if (lockedVertical) {
                                    scope.launch {
                                        dragOffsetY.animateTo(0f, motion.defaultSpatialSpec())
                                    }
                                }
                                return@awaitEachGesture
                            }
                            val change = activeChanges.firstOrNull { it.id == down.id }
                                ?: activeChanges.first()
                            if (change.isConsumed) {
                                if (lockedVertical) {
                                    scope.launch {
                                        dragOffsetY.animateTo(0f, motion.defaultSpatialSpec())
                                    }
                                }
                                return@awaitEachGesture
                            }
                            val delta = change.positionChange()
                            if (!lockedVertical) {
                                totalDx += delta.x
                                totalDy += delta.y
                                val absDx = abs(totalDx)
                                val absDy = abs(totalDy)
                                if (absDx > touchSlop || absDy > touchSlop) {
                                    if (absDy > absDx * 1.15f) {
                                        lockedVertical = true
                                    } else {
                                        // Let HorizontalPager or system edge gestures handle horizontal swipes.
                                        return@awaitEachGesture
                                    }
                                }
                            }
                            if (lockedVertical) {
                                change.consume()
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val nextOffset = dragOffsetY.value + delta.y
                                if (!armedHaptic && abs(nextOffset) >= dismissThresholdPx) {
                                    armedHaptic = true
                                    haptic.thresholdActivated()
                                }
                                scope.launch { dragOffsetY.snapTo(nextOffset) }
                            }
                        }

                        if (lockedVertical) {
                            val velocityY = velocityTracker.calculateVelocity().y
                            val currentOffset = dragOffsetY.value
                            if (
                                shouldDismissMedia(
                                    offsetPx = currentOffset,
                                    velocityPxPerSec = velocityY,
                                    thresholdPx = dismissThresholdPx,
                                    flingVelocityPxPerSec = flingVelocityPx,
                                )
                            ) {
                                dismissing = true
                                val direction = if (currentOffset != 0f) {
                                    sign(currentOffset)
                                } else if (velocityY != 0f) {
                                    sign(velocityY)
                                } else {
                                    1f
                                }
                                scope.launch {
                                    dragOffsetY.animateTo(
                                        targetValue = direction * containerHeightPx * 0.65f,
                                        animationSpec = motion.fastSpatialSpec(),
                                    )
                                    latestOnDismiss()
                                }
                            } else {
                                scope.launch {
                                    dragOffsetY.animateTo(0f, motion.defaultSpatialSpec())
                                }
                            }
                        }
                    }
                },
        ) {
            HorizontalPager(
                state = pagerState,
                key = { pageIndex -> request.items[pageIndex].key },
                pageSpacing = 16.dp,
                userScrollEnabled = request.items.size > 1 && !activePageZoomed,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { pageIndex ->
                val item = request.items[pageIndex]
                val isCurrentPage = pagerState.currentPage == pageIndex
                MediaViewerPage(
                    threadId = request.threadId,
                    messageId = item.messageId,
                    media = item.media,
                    loopVideo = loopOverrides[item.key] ?: (item.media.isReel || item.media.type == "gif"),
                    isActivePage = isCurrentPage,
                    chromeVisible = chromeVisible,
                    chromeAlpha = combinedChromeAlpha,
                    loadMedia = loadMedia,
                    voicePlayer = voicePlayer,
                    onToggleChrome = { chromeVisible = !chromeVisible },
                    onSetChromeVisible = { chromeVisible = it },
                    onZoomedChange = { zoomed ->
                        if (isCurrentPage) activePageZoomed = zoomed
                    },
                    onReadyFile = { file ->
                        if (file != null) {
                            readyFiles[item.key] = file
                        } else {
                            readyFiles.remove(item.key)
                        }
                    },
                )
            }
        }

        // Top floating expressive header (Close, sender/time/type metadata, Share / Open in IG).
        AnimatedVisibility(
            visible = chromeVisible,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .alpha(combinedChromeAlpha),
            enter = fadeIn(motion.fastEffectsSpec()) +
                slideInVertically(motion.fastSpatialSpec()) { -it / 2 },
            exit = fadeOut(motion.fastEffectsSpec()) +
                slideOutVertically(motion.fastSpatialSpec()) { -it / 2 },
            label = "viewerTopBar",
        ) {
            ViewerTopBar(
                senderName = currentItem.senderName,
                timestamp = currentItem.timestamp,
                media = currentItem.media,
                readyFile = currentReadyFile,
                onClose = onDismiss,
                onShare = {
                    scope.launch {
                        try {
                            val file = requireNotNull(loadMedia)(request.threadId, currentItem.messageId, currentItem.media)
                            shareMediaFile(context, file, currentItem.media)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.media_viewer_share_error, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                exportBusy = exporter.busy,
                loopVideo = currentLoop,
                onToggleLoop = { loopOverrides[currentItem.key] = !currentLoop },
                onSave = { exporter.choose(listOf(MediaExportRequest(request.threadId, currentItem.messageId, currentItem.media))) },
                onOpenFile = {
                    scope.launch {
                        try {
                            val file = requireNotNull(loadMedia)(request.threadId, currentItem.messageId, currentItem.media)
                            shareMediaFile(context, file, currentItem.media, open = true)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.media_viewer_share_error, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ViewerTopBar(
    senderName: String,
    timestamp: String,
    media: MessageMedia,
    readyFile: File?,
    onClose: () -> Unit,
    onShare: (File) -> Unit,
    exportBusy: Boolean,
    loopVideo: Boolean,
    onToggleLoop: () -> Unit,
    onSave: (File) -> Unit,
    onOpenFile: (File) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val shareUrl = media.shareUrl
    val canOpenExternal = media.isSharedMedia && isOpenableLink(shareUrl)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.72f),
                        Color.Black.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
                ),
            )
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                ),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val topBarButtonShapes = IconButtonShapes(
                shape = CircleShape,
                pressedShape = RoundedCornerShape(14.dp),
            )
            FilledTonalIconButton(
                onClick = onClose,
                shapes = topBarButtonShapes,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.chat_media_close),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                if (senderName.isNotBlank()) {
                    Text(
                        text = senderName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (timestamp.isNotBlank()) {
                        Text(
                            text = timestamp,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                        )
                    }
                    val badge = when {
                        media.isReel -> stringResource(R.string.chat_reel_badge)
                        media.isPost -> stringResource(R.string.chat_post_badge)
                        media.isStory -> stringResource(R.string.chat_story_badge)
                        media.type == "gif" -> stringResource(R.string.media_viewer_gif_badge)
                        else -> null
                    }
                    if (badge != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            if (canOpenExternal) {
                FilledTonalIconButton(
                    onClick = {
                        runCatching { uriHandler.openUri(shareUrl) }
                            .onFailure {
                                Toast.makeText(
                                    context,
                                    R.string.chat_link_error,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                    },
                    shapes = topBarButtonShapes,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = stringResource(R.string.media_viewer_open_instagram),
                    )
                }
            }

            if (readyFile != null && media.exportCategory != null) {
                var expanded by remember(media) { mutableStateOf(false) }
                Box {
                    FilledTonalIconButton(
                        onClick = { expanded = true },
                        enabled = !exportBusy,
                        shapes = topBarButtonShapes,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.instadmx_media_actions))
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.instadmx_export_save)) }, onClick = {
                            expanded = false
                            onSave(readyFile)
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.instadmx_media_open_file)) }, onClick = {
                            expanded = false
                            onOpenFile(readyFile)
                        })
                        if (media.isVideo && media.type != "gif") {
                            DropdownMenuItem(text = { Text(stringResource(if (loopVideo) R.string.instadmx_loop_off else R.string.instadmx_loop_on)) }, onClick = {
                                expanded = false
                                onToggleLoop()
                            })
                        }
                    }
                }
                FilledTonalIconButton(
                    onClick = { onShare(readyFile) },
                    shapes = topBarButtonShapes,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.media_viewer_share),
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaViewerPage(
    threadId: String,
    messageId: String,
    media: MessageMedia,
    loopVideo: Boolean,
    isActivePage: Boolean,
    chromeVisible: Boolean,
    chromeAlpha: Float,
    loadMedia: MediaLoader?,
    voicePlayer: VoicePlayer,
    onToggleChrome: () -> Unit,
    onSetChromeVisible: (Boolean) -> Unit,
    onZoomedChange: (Boolean) -> Unit,
    onReadyFile: (File?) -> Unit,
) {
    var retryToken by remember(messageId, media.partIndex) { mutableIntStateOf(0) }
    var state by remember(messageId, media.partIndex, media) {
        mutableStateOf<ViewerLoadState>(ViewerLoadState.Loading)
    }

    LaunchedEffect(messageId, media.partIndex, media, retryToken, isActivePage) {
        if (media.isSharedMedia && !isActivePage) return@LaunchedEffect
        state = ViewerLoadState.Loading
        onReadyFile(null)
        val loader = loadMedia
        if (loader == null || media.isRestricted) {
            state = ViewerLoadState.Failed
            return@LaunchedEffect
        }
        state = try {
            val file = loader(threadId, messageId, media)
            ViewerLoadState.Ready(file, withContext(Dispatchers.IO) { isImageMediaFile(file) })
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ViewerLoadState.Failed
        }
    }

    LaunchedEffect(state) {
        onReadyFile((state as? ViewerLoadState.Ready)?.file)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (val current = state) {
            ViewerLoadState.Loading -> {
                MediaLoadingPlaceholder(media = media)
            }

            ViewerLoadState.Failed -> {
                MediaErrorCard(
                    message = stringResource(mediaErrorStringRes(media)),
                    onRetry = { retryToken++ },
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            is ViewerLoadState.Ready -> {
                if ((media.isVideo || media.isSharedMedia) && !current.isImage) {
                    ExpressiveVideoPlayer(
                        file = current.file,
                        media = media,
                        loopVideo = loopVideo,
                        isActivePage = isActivePage,
                        chromeVisible = chromeVisible,
                        chromeAlpha = chromeAlpha,
                        voicePlayer = voicePlayer,
                        onToggleChrome = onToggleChrome,
                        onSetChromeVisible = onSetChromeVisible,
                    )
                } else {
                    ZoomableImagePage(
                        file = current.file,
                        media = media,
                        isActivePage = isActivePage,
                        onToggleChrome = onToggleChrome,
                        onZoomedChange = onZoomedChange,
                    )
                }
            }
        }
    }
}

private fun mediaErrorStringRes(media: MessageMedia): Int = when {
    media.isReel -> R.string.chat_reel_error
    media.isPost -> R.string.chat_post_error
    media.isStory -> R.string.chat_story_error
    else -> R.string.chat_media_error
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaLoadingPlaceholder(media: MessageMedia) {
    val context = LocalContext.current
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (media.thumbnailUrl.isNotBlank()) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(media.thumbnailUrl)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.45f),
            )
        }
        ContainedLoadingIndicator(modifier = Modifier.size(56.dp))
    }
}

@Composable
private fun MediaErrorCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 320.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.BrokenImage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onRetry,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(text = stringResource(R.string.media_viewer_retry))
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ZoomableImagePage(
    file: File,
    media: MessageMedia,
    isActivePage: Boolean,
    onToggleChrome: () -> Unit,
    onZoomedChange: (Boolean) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()
    val scale = remember(file) { Animatable(1f) }
    val offsetX = remember(file) { Animatable(0f) }
    val offsetY = remember(file) { Animatable(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isActivePage) {
        if (!isActivePage && scale.value != 1f) {
            scale.snapTo(1f)
            offsetX.snapTo(0f)
            offsetY.snapTo(0f)
        }
    }

    val latestOnZoomedChange by rememberUpdatedState(onZoomedChange)
    LaunchedEffect(scale) {
        snapshotFlow { !canSwipeToDismiss(scale.value) }
            .distinctUntilChanged()
            .collect { zoomed -> latestOnZoomedChange(zoomed) }
    }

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

    val contentDescription = media.altText.ifBlank {
        stringResource(R.string.chat_media_photo)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(file) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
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
            .pointerInput(file) {
                // Only consume multi-touch pinch or zoomed panning so unzoomed
                // single-finger drags stay free for vertical dismiss and paging.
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
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(file)
                .crossfade(false)
                .build(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    translationX = offsetX.value
                    translationY = offsetY.value
                },
            loading = { MediaLoadingPlaceholder(media = media) },
            error = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.chat_media_error),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            },
        )
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ExpressiveVideoPlayer(
    file: File,
    media: MessageMedia,
    loopVideo: Boolean,
    isActivePage: Boolean,
    chromeVisible: Boolean,
    chromeAlpha: Float,
    voicePlayer: VoicePlayer,
    onToggleChrome: () -> Unit,
    onSetChromeVisible: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val motion = MaterialTheme.motionScheme
    val isGif = media.type == "gif"
    val loop = isGif || loopVideo

    var preferSoftwareDecoder by rememberSaveable(file.absolutePath) { mutableStateOf(false) }
    var resumePositionMs by rememberSaveable(file.absolutePath) { mutableLongStateOf(0L) }
    var savedPlayWhenReady by rememberSaveable(file.absolutePath) { mutableStateOf(true) }
    var savedMuted by rememberSaveable(file.absolutePath) { mutableStateOf(isGif) }
    var savedPlaybackSpeed by rememberSaveable(file.absolutePath) { mutableFloatStateOf(1f) }
    val exoPlayer = remember(file, preferSoftwareDecoder) {
        createExoPlayer(
            context = context,
            preferSoftwareDecoder = preferSoftwareDecoder,
            audioAttributes = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            handleAudioFocus = !isGif,
        ).apply {
            repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            if (isGif || savedMuted) mute()
            if (savedPlaybackSpeed != 1f) setPlaybackSpeed(savedPlaybackSpeed)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            if (resumePositionMs > 0L) seekTo(resumePositionMs)
            playWhenReady = isActivePage && savedPlayWhenReady
            prepare()
        }
    }

    LaunchedEffect(exoPlayer, loop) {
        exoPlayer.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    var isBuffering by remember(exoPlayer) { mutableStateOf(true) }
    var isEnded by remember(exoPlayer) { mutableStateOf(false) }
    var playbackError by remember(exoPlayer) { mutableStateOf(false) }
    var isScrubbing by remember(exoPlayer) { mutableStateOf(false) }
    var scrubPositionMs by remember(exoPlayer) { mutableStateOf<Long?>(null) }
    var interactionTick by remember(exoPlayer) { mutableIntStateOf(0) }
    var seekFeedback by remember(exoPlayer) { mutableStateOf<SeekFeedback?>(null) }

    val latestIsActivePage by rememberUpdatedState(isActivePage)
    val latestContext by rememberUpdatedState(context)
    var ignorePlayWhenReadyChange by remember(exoPlayer) { mutableStateOf(false) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isEnded = playbackState == Player.STATE_ENDED
                if (playbackState == Player.STATE_READY) playbackError = false
                if (playbackState == Player.STATE_ENDED && latestIsActivePage) {
                    onSetChromeVisible(true)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !isGif && exoPlayer.volume > 0f) {
                    voicePlayer.pause()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!ignorePlayWhenReadyChange && latestIsActivePage) {
                    savedPlayWhenReady = playWhenReady
                    resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (latestIsActivePage) {
                    resumePositionMs = newPosition.positionMs.coerceAtLeast(0L)
                }
            }

            override fun onVolumeChanged(volume: Float) {
                if (!isGif) {
                    savedMuted = volume == 0f
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                savedPlaybackSpeed = playbackParameters.speed
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!preferSoftwareDecoder && error.isDecoderFailure()) {
                    resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    preferSoftwareDecoder = true
                    return
                }
                playbackError = true
                isBuffering = false
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            if (latestIsActivePage) {
                resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer, isActivePage) {
        ignorePlayWhenReadyChange = true
        try {
            if (isActivePage) {
                exoPlayer.playWhenReady = savedPlayWhenReady
            } else {
                exoPlayer.playWhenReady = false
                exoPlayer.pause()
            }
        } finally {
            ignorePlayWhenReadyChange = false
        }
    }

    // Keep position saved continuously so recreation on any API level resumes accurately.
    LaunchedEffect(exoPlayer, isActivePage) {
        if (!isActivePage) return@LaunchedEffect
        while (true) {
            resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            delay(200.milliseconds)
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                val changingConfigs = latestContext.findActivity()?.isChangingConfigurations == true
                val wasPlaying = exoPlayer.playWhenReady
                if (latestIsActivePage) {
                    resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                }
                ignorePlayWhenReadyChange = true
                try {
                    exoPlayer.pause()
                } finally {
                    ignorePlayWhenReadyChange = false
                }
                if (latestIsActivePage) {
                    savedPlayWhenReady = resolveVideoPlayWhenReadyOnStop(
                        isChangingConfigurations = changingConfigs,
                        wasPlaying = wasPlaying,
                    )
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val playPauseState = rememberPlayPauseButtonState(exoPlayer)
    val muteState = rememberMuteButtonState(exoPlayer)
    val speedState = rememberPlaybackSpeedState(exoPlayer)
    val progressState = rememberProgressStateWithTickInterval(exoPlayer, tickIntervalMs = 100L)

    val isPlaying = !playPauseState.showPlay
    val durationMs = when {
        progressState.durationMs != C.TIME_UNSET && progressState.durationMs > 0L ->
            progressState.durationMs
        media.durationMs > 0 -> media.durationMs.toLong()
        else -> 0L
    }
    val displayPositionMs = (scrubPositionMs ?: progressState.currentPositionMs)
        .coerceIn(0L, durationMs.coerceAtLeast(1L))

    // Auto-hide controls during steady playback; stay pinned when paused, buffering, or scrubbing.
    LaunchedEffect(
        isActivePage,
        chromeVisible,
        isPlaying,
        isScrubbing,
        isBuffering,
        interactionTick,
    ) {
        if (
            isActivePage &&
            shouldAutoHidePlayerChrome(
                chromeVisible = chromeVisible,
                isVideo = true,
                isPlaying = isPlaying,
                isScrubbing = isScrubbing,
                isBuffering = isBuffering,
            )
        ) {
            delay(CONTROLS_AUTO_HIDE_MS.milliseconds)
            onSetChromeVisible(false)
        }
    }

    LaunchedEffect(seekFeedback) {
        if (seekFeedback != null) {
            delay(650.milliseconds)
            seekFeedback = null
        }
    }

    fun seekBy(deltaMs: Long) {
        if (durationMs <= 0L) return
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, durationMs)
        exoPlayer.seekTo(target)
        haptic.segmentTick()
        interactionTick++
        seekFeedback = SeekFeedback(forward = deltaMs > 0L, token = interactionTick)
    }

    val keepScreenOn = shouldKeepMediaScreenOn(
        isActivePage = isActivePage,
        isPlaying = isPlaying,
        isEnded = isEnded,
        playbackError = playbackError,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(exoPlayer, isGif) {
                detectTapGestures(
                    onTap = {
                        interactionTick++
                        onToggleChrome()
                    },
                    onDoubleTap = { tap ->
                        if (isGif || durationMs <= 0L) {
                            playPauseState.onClick()
                            haptic.toggle(playPauseState.showPlay)
                            return@detectTapGestures
                        }
                        val third = size.width / 3f
                        when {
                            tap.x < third -> seekBy(-SEEK_STEP_MS)
                            tap.x > third * 2f -> seekBy(SEEK_STEP_MS)
                            else -> {
                                playPauseState.onClick()
                                haptic.toggle(playPauseState.showPlay)
                                interactionTick++
                            }
                        }
                    },
                )
            }
            .then(if (keepScreenOn) Modifier.keepScreenOn() else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        ContentFrame(
            player = exoPlayer,
            modifier = Modifier.fillMaxSize(),
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            contentScale = ContentScale.Fit,
            shutter = { MediaLoadingPlaceholder(media = media) },
        )

        if (isBuffering && !playbackError) {
            ContainedLoadingIndicator(modifier = Modifier.size(56.dp))
        }

        if (playbackError) {
            MediaErrorCard(
                message = stringResource(mediaErrorStringRes(media)),
                onRetry = {
                    playbackError = false
                    isBuffering = true
                    exoPlayer.prepare()
                    exoPlayer.play()
                },
            )
        }

        // Double-tap seek feedback pill.
        AnimatedVisibility(
            visible = seekFeedback != null,
            modifier = Modifier
                .align(
                    if (seekFeedback?.forward == true) {
                        Alignment.CenterEnd
                    } else {
                        Alignment.CenterStart
                    },
                )
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 28.dp),
            enter = fadeIn(motion.fastEffectsSpec()) +
                scaleIn(initialScale = 0.8f, animationSpec = motion.fastSpatialSpec()),
            exit = fadeOut(motion.fastEffectsSpec()) +
                scaleOut(targetScale = 0.85f, animationSpec = motion.fastSpatialSpec()),
            label = "videoSeekFeedback",
        ) {
            val forward = seekFeedback?.forward ?: true
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (forward) Icons.Rounded.Forward5 else Icons.Rounded.Replay5,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = if (forward) "+5s" else "-5s",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        // Bottom expressive transport dock.
        AnimatedVisibility(
            visible = chromeVisible && !playbackError,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .alpha(chromeAlpha),
            enter = fadeIn(motion.fastEffectsSpec()) +
                slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
            exit = fadeOut(motion.fastEffectsSpec()) +
                slideOutVertically(motion.fastSpatialSpec()) { it / 2 },
            label = "viewerVideoControls",
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.78f),
                            ),
                        ),
                    )
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isGif) {
                    GifTransportPill(
                        isPlaying = isPlaying,
                        onTogglePlay = {
                            haptic.toggle(!isPlaying)
                            playPauseState.onClick()
                            interactionTick++
                        },
                    )
                } else {
                    VideoTransportDock(
                        isPlaying = isPlaying,
                        isEnded = isEnded,
                        isMuted = muteState.showMuted,
                        playbackSpeed = speedState.playbackSpeed,
                        positionMs = displayPositionMs,
                        durationMs = durationMs,
                        onTogglePlay = {
                            if (isEnded) {
                                exoPlayer.seekTo(0L)
                                exoPlayer.play()
                                haptic.toggle(true)
                            } else {
                                haptic.toggle(!isPlaying)
                                playPauseState.onClick()
                            }
                            interactionTick++
                        },
                        onSeekBack = { seekBy(-SEEK_STEP_MS) },
                        onSeekForward = { seekBy(SEEK_STEP_MS) },
                        onToggleMute = {
                            val nextMuted = !muteState.showMuted
                            haptic.toggle(!nextMuted)
                            muteState.onClick()
                            if (!nextMuted && isPlaying) voicePlayer.pause()
                            interactionTick++
                        },
                        onCycleSpeed = {
                            val next = nextPlaybackSpeed(
                                speedState.playbackSpeed,
                                VideoPlaybackSpeeds,
                            )
                            speedState.updatePlaybackSpeed(next)
                            haptic.segmentTick()
                            interactionTick++
                        },
                        onScrubChange = { fraction ->
                            isScrubbing = true
                            scrubPositionMs = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
                            interactionTick++
                        },
                        onScrubFinish = {
                            val target = scrubPositionMs
                            if (target != null) {
                                exoPlayer.seekTo(target)
                            }
                            scrubPositionMs = null
                            isScrubbing = false
                            interactionTick++
                        },
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GifTransportPill(
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
) {
    Box(
        modifier = Modifier.pointerInput(Unit) {
            // Keep vertical drags on the control from pulling the media into dismiss.
            detectVerticalDragGestures { change, _ -> change.consume() }
        },
        contentAlignment = Alignment.Center,
    ) {
        MorphingPlayPauseButton(
            isPlaying = isPlaying,
            isEnded = false,
            onClick = onTogglePlay,
            size = 56.dp,
        )
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun VideoTransportDock(
    isPlaying: Boolean,
    isEnded: Boolean,
    isMuted: Boolean,
    playbackSpeed: Float,
    positionMs: Long,
    durationMs: Long,
    onTogglePlay: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onToggleMute: () -> Unit,
    onCycleSpeed: () -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubFinish: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val motion = MaterialTheme.motionScheme
    val scrubberLabel = stringResource(R.string.media_viewer_scrubber)
    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val sliderInteraction = remember { MutableInteractionSource() }
    val sliderState = remember { SliderState(value = progress) }
    var lastTickStep by remember { mutableIntStateOf(-1) }

    LaunchedEffect(progress) {
        if (lastTickStep == -1) {
            sliderState.value = progress
        }
    }

    val scope = rememberCoroutineScope()
    val rewindKick = remember { Animatable(0f) }
    val forwardKick = remember { Animatable(0f) }
    val rewindInteraction = remember { MutableInteractionSource() }
    val playInteraction = remember { MutableInteractionSource() }
    val forwardInteraction = remember { MutableInteractionSource() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
            .pointerInput(Unit) {
                // Keep vertical drags on the scrubber and controls from triggering dismiss.
                detectVerticalDragGestures { change, _ -> change.consume() }
            },
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (durationMs > 0L) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = formatMediaDuration(positionMs.toInt()),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Slider(
                        state = sliderState,
                        onValueChange = { fraction ->
                            sliderState.value = fraction
                            val step = scrubTickStep(fraction, steps = 24)
                            if (step != lastTickStep) {
                                lastTickStep = step
                                haptic.segmentFrequentTick()
                            }
                            onScrubChange(fraction)
                        },
                        onValueChangeFinished = {
                            lastTickStep = -1
                            onScrubFinish()
                        },
                        interactionSource = sliderInteraction,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = scrubberLabel },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                        ),
                    )
                    Text(
                        text = formatMediaDuration(durationMs.toInt()),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FilledTonalIconToggleButton(
                    checked = isMuted,
                    onCheckedChange = { onToggleMute() },
                    shapes = IconToggleButtonShapes(
                        shape = CircleShape,
                        pressedShape = RoundedCornerShape(10.dp),
                        checkedShape = RoundedCornerShape(14.dp),
                    ),
                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier.size(44.dp),
                ) {
                    AnimatedContent(
                        targetState = isMuted,
                        transitionSpec = {
                            (scaleIn(initialScale = 0.7f, animationSpec = motion.fastSpatialSpec()) +
                                fadeIn(motion.fastEffectsSpec()))
                                .togetherWith(
                                    scaleOut(targetScale = 0.7f, animationSpec = motion.fastSpatialSpec()) +
                                        fadeOut(motion.fastEffectsSpec()),
                                )
                        },
                        label = "muteGlyph",
                    ) { muted ->
                        Icon(
                            imageVector = if (muted) {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeUp
                            },
                            contentDescription = stringResource(
                                if (muted) R.string.media_viewer_unmute else R.string.media_viewer_mute,
                            ),
                        )
                    }
                }

                val seekButtonShapes = IconButtonShapes(
                    shape = CircleShape,
                    pressedShape = RoundedCornerShape(12.dp),
                )
                ButtonGroup(
                    overflowIndicator = {},
                    expandedRatio = 0.18f,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    customItem(
                        buttonGroupContent = {
                            FilledTonalIconButton(
                                onClick = {
                                    onSeekBack()
                                    scope.launch {
                                        rewindKick.snapTo(-28f)
                                        rewindKick.animateTo(0f, motion.fastSpatialSpec())
                                    }
                                },
                                shapes = seekButtonShapes,
                                enabled = durationMs > 0L,
                                interactionSource = rewindInteraction,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier
                                    .animateWidth(rewindInteraction, compressionLimit = 8.dp)
                                    .size(44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay5,
                                    contentDescription = stringResource(R.string.media_viewer_seek_back),
                                    modifier = Modifier.graphicsLayer {
                                        rotationZ = rewindKick.value
                                    },
                                )
                            }
                        },
                        menuContent = {},
                    )

                    customItem(
                        buttonGroupContent = {
                            MorphingPlayPauseButton(
                                isPlaying = isPlaying,
                                isEnded = isEnded,
                                onClick = onTogglePlay,
                                size = 56.dp,
                                interactionSource = playInteraction,
                                modifier = Modifier.animateWidth(
                                    playInteraction,
                                    compressionLimit = 8.dp,
                                ),
                            )
                        },
                        menuContent = {},
                    )

                    customItem(
                        buttonGroupContent = {
                            FilledTonalIconButton(
                                onClick = {
                                    onSeekForward()
                                    scope.launch {
                                        forwardKick.snapTo(28f)
                                        forwardKick.animateTo(0f, motion.fastSpatialSpec())
                                    }
                                },
                                shapes = seekButtonShapes,
                                enabled = durationMs > 0L,
                                interactionSource = forwardInteraction,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier
                                    .animateWidth(forwardInteraction, compressionLimit = 8.dp)
                                    .size(44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Forward5,
                                    contentDescription = stringResource(R.string.media_viewer_seek_forward),
                                    modifier = Modifier.graphicsLayer {
                                        rotationZ = forwardKick.value
                                    },
                                )
                            }
                        },
                        menuContent = {},
                    )
                }

                val speedLabel = formatPlaybackSpeed(playbackSpeed)
                val speedDescription = stringResource(R.string.media_viewer_speed, speedLabel)
                val speedActive = abs(playbackSpeed - 1f) > 0.01f
                ToggleButton(
                    checked = speedActive,
                    onCheckedChange = { onCycleSpeed() },
                    shapes = ToggleButtonShapes(
                        shape = CircleShape,
                        pressedShape = RoundedCornerShape(10.dp),
                        checkedShape = RoundedCornerShape(14.dp),
                    ),
                    colors = ToggleButtonDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(44.dp)
                        .widthIn(min = 54.dp)
                        .semantics { contentDescription = speedDescription },
                ) {
                    AnimatedContent(
                        targetState = speedLabel,
                        transitionSpec = {
                            (scaleIn(initialScale = 0.8f, animationSpec = motion.fastSpatialSpec()) +
                                fadeIn(motion.fastEffectsSpec()))
                                .togetherWith(
                                    scaleOut(targetScale = 0.8f, animationSpec = motion.fastSpatialSpec()) +
                                        fadeOut(motion.fastEffectsSpec()),
                                )
                        },
                        label = "videoSpeedLabel",
                    ) { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFeatureSettings = "tnum",
                            ),
                        )
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MorphingPlayPauseButton(
    isPlaying: Boolean,
    isEnded: Boolean,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource? = null,
) {
    val motion = MaterialTheme.motionScheme
    val actionLabel = stringResource(
        when {
            isEnded -> R.string.media_viewer_replay
            isPlaying -> R.string.media_viewer_pause
            else -> R.string.media_viewer_play
        },
    )
    val iconState = when {
        isEnded -> PlayGlyphState.Replay
        isPlaying -> PlayGlyphState.Pause
        else -> PlayGlyphState.Play
    }

    FilledIconToggleButton(
        checked = isPlaying,
        onCheckedChange = { onClick() },
        shapes = IconToggleButtonShapes(
            shape = CircleShape,
            pressedShape = RoundedCornerShape(12.dp),
            checkedShape = RoundedCornerShape(18.dp),
        ),
        colors = IconButtonDefaults.filledIconToggleButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        interactionSource = interactionSource,
        modifier = modifier
            .size(size)
            .semantics { contentDescription = actionLabel },
    ) {
        AnimatedContent(
            targetState = iconState,
            transitionSpec = {
                (scaleIn(initialScale = 0.65f, animationSpec = motion.fastSpatialSpec()) +
                    fadeIn(motion.fastEffectsSpec()))
                    .togetherWith(
                        scaleOut(targetScale = 0.65f, animationSpec = motion.fastSpatialSpec()) +
                            fadeOut(motion.fastEffectsSpec()),
                    )
            },
            label = "videoPlayPauseGlyph",
        ) { glyph ->
            Icon(
                imageVector = when (glyph) {
                    PlayGlyphState.Play -> Icons.Rounded.PlayArrow
                    PlayGlyphState.Pause -> Icons.Rounded.Pause
                    PlayGlyphState.Replay -> Icons.Rounded.Replay
                },
                contentDescription = null,
                modifier = Modifier.size(if (size >= 52.dp) 30.dp else 24.dp),
            )
        }
    }
}

private enum class PlayGlyphState { Play, Pause, Replay }

private data class SeekFeedback(
    val forward: Boolean,
    val token: Int,
)

private sealed interface ViewerLoadState {
    data object Loading : ViewerLoadState
    data class Ready(val file: File, val isImage: Boolean) : ViewerLoadState
    data object Failed : ViewerLoadState
}

internal fun shareMediaFile(
    context: Context,
    file: File,
    media: MessageMedia,
    open: Boolean = false,
) {
    runCatching {
        require(usableCacheFile(file)) { "Media file is unavailable" }
        val category = requireNotNull(media.exportCategory)
        val format = requireNotNull(exportFormat(file.name, category))
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = if (open) Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, format.mime)
        } else Intent(Intent.ACTION_SEND).apply {
            type = format.mime
            putExtra(Intent.EXTRA_STREAM, uri)
        }
        intent.clipData = ClipData.newRawUri("media", uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, context.getString(
            if (open) R.string.instadmx_media_open_file else R.string.media_viewer_share,
        )))
    }.onFailure {
        Toast.makeText(context, R.string.media_viewer_share_error, Toast.LENGTH_SHORT).show()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val ViewerBackdropColor = Color(0xFF0A0C10)
private const val CONTROLS_AUTO_HIDE_MS = 3_000L
private const val SEEK_STEP_MS = 5_000L
