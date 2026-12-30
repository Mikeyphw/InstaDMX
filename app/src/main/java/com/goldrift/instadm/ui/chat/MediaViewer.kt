package com.goldrift.instadm.ui.chat

import io.github.mikeyphw.instadmx.media.openInstagramInbox
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.goldrift.instadm.R
import com.goldrift.instadm.data.MessageMedia
import io.github.mikeyphw.instadmx.media.usableCacheFile
import kotlinx.coroutines.CancellationException
import io.github.mikeyphw.instadmx.media.LimitedMediaPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Downloads one attachment and returns the local file. */
typealias MediaLoader =
    suspend (threadId: String, messageId: String, media: MessageMedia) -> File

/** Widest and tallest an inline visual renders; the height cap narrows portraits. */
internal val MediaVisualMaxWidth = 260.dp
internal val MediaVisualMaxHeight = 320.dp

/** Width [aspectRatio] needs under both caps above. */
internal fun naturalVisualWidth(aspectRatio: Float): Dp =
    minOf(MediaVisualMaxWidth, MediaVisualMaxHeight * aspectRatio)

/**
 * Inline bubble attachment. Images and videos use the signed CDN preview;
 * GIFs download and autoplay while their row is visible. Tapping any attachment
 * opens the full-screen viewer, which downloads through the Go client.
 */
@Composable
fun MediaThumbnail(
    media: MessageMedia,
    threadId: String,
    messageId: String,
    loadMedia: MediaLoader?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    processingProgress: Float? = null,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
) {
    if (media.isSticker) {
        StickerImage(
            media = media,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
        )
        return
    }
    val longClickLabel = stringResource(R.string.chat_message_actions)
    Box(
        modifier = modifier
            .widthIn(max = MediaVisualMaxWidth)
            .heightIn(max = MediaVisualMaxHeight)
            .aspectRatio(media.aspectRatio)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (media.type == "gif") {
            InlineGif(
                threadId = threadId,
                messageId = messageId,
                media = media,
                loadMedia = loadMedia,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            ThumbnailImage(media = media, modifier = Modifier.fillMaxSize())

            if (media.isVideo) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(72.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.36f)),
                            ),
                        ),
                )
                if (processingProgress == null) {
                    MediaPlayBadge(
                        contentDescription = stringResource(
                            if (media.isReel) R.string.chat_reel_play else R.string.chat_video_play,
                        ),
                    )
                }
                if (media.isReel) {
                    MediaOverlayPill(
                        text = stringResource(R.string.chat_reel_badge),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                    )
                }
                if (media.durationMs > 0) {
                    MediaOverlayPill(
                        text = formatMediaDuration(media.durationMs),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp),
                    )
                }
            }
            if (processingProgress != null) {
                MediaProcessingOverlay(
                    progress = processingProgress,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaProcessingOverlay(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val label = if (progress >= 0f) {
        val percent = (progress * 100f).toInt().coerceIn(0, 100)
        stringResource(R.string.chat_media_compressing_percent, percent)
    } else {
        stringResource(R.string.chat_media_compressing)
    }
    Box(
        modifier = modifier.background(Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.72f),
            contentColor = Color.White,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (progress >= 0f) {
                    val animatedProgress = animateFloatAsState(
                        targetValue = progress.coerceIn(0f, 1f),
                        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
                        label = "mediaCompressionProgress",
                    )
                    val density = LocalDensity.current
                    val stroke = remember(density) {
                        Stroke(
                            width = with(density) { 2.5.dp.toPx() },
                            cap = StrokeCap.Round,
                        )
                    }
                    CircularWavyProgressIndicator(
                        progress = { animatedProgress.value },
                        modifier = Modifier.size(24.dp),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.28f),
                        stroke = stroke,
                        trackStroke = stroke,
                        gapSize = 2.dp,
                        wavelength = 10.dp,
                    )
                } else {
                    LoadingIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Color.White,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
            }
        }
    }
}

private enum class ImageLoadState { Loading, Loaded, Error }

private fun AsyncImagePainter.State.toLoadState(): ImageLoadState = when (this) {
    is AsyncImagePainter.State.Empty,
    is AsyncImagePainter.State.Loading,
    -> ImageLoadState.Loading

    is AsyncImagePainter.State.Success -> ImageLoadState.Loaded
    is AsyncImagePainter.State.Error -> ImageLoadState.Error
}

@Composable
private fun StickerImage(
    media: MessageMedia,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val longClickLabel = stringResource(R.string.chat_message_actions)
    val description = media.altText.ifBlank { stringResource(R.string.chat_sticker) }
    val request = remember(context, media.stickerUrl) {
        ImageRequest.Builder(context)
            .data(media.stickerUrl)
            // A crossfade restarts the animation from frame zero.
            .crossfade(false)
            .build()
    }
    var failed by remember(media.stickerUrl) { mutableStateOf(false) }
    Box(
        modifier = modifier
            .sizeIn(maxWidth = 160.dp, maxHeight = 160.dp)
            .aspectRatio(media.aspectRatio)
            .combinedClickable(
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
            onState = { state -> failed = state is AsyncImagePainter.State.Error },
        )
        if (failed) {
            MediaPlaceholder(isLoading = false)
        }
    }
}

@Composable
private fun ThumbnailImage(
    media: MessageMedia,
    modifier: Modifier = Modifier,
) {
    if (media.thumbnailUrl.isBlank()) {
        // Videos and reels without a preview still get the play card; images
        // show a broken-attachment glyph.
        if (!media.isVideo) MediaPlaceholder(isLoading = false)
        return
    }
    var loadState by remember(media.thumbnailUrl) { mutableStateOf(ImageLoadState.Loading) }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        AsyncImage(
            model = media.thumbnailUrl,
            contentDescription = stringResource(R.string.chat_media_open),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onState = { state -> loadState = state.toLoadState() },
        )
        when (loadState) {
            ImageLoadState.Loading -> MediaPlaceholder(isLoading = true)
            // An expired preview should not cover the play card with a broken
            // image; the viewer can still resolve a fresh URL.
            ImageLoadState.Error -> if (!media.isVideo) MediaPlaceholder(isLoading = false)
            ImageLoadState.Loaded -> Unit
        }
    }
}

private const val DEFAULT_MAX_ACTIVE_INLINE_GIFS = 3
private const val INLINE_GIF_SETTLE_MS = 150L
private const val INLINE_GIF_MIN_VISIBLE_FRACTION = 0.1f

/**
 * Caps concurrent inline GIF ExoPlayer instances to the most recently visible
 * items so hardware video decoder pools are not exhausted in GIF-heavy chats.
 */
internal class InlineGifPool(
    private val maxActive: Int = DEFAULT_MAX_ACTIVE_INLINE_GIFS,
) {
    init {
        require(maxActive > 0) { "maxActive must be positive" }
    }

    private val visibleOrder = ArrayList<String>()

    var activeKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    fun isActive(key: String): Boolean = key in activeKeys

    fun setVisible(key: String, visible: Boolean) {
        if (visible) {
            visibleOrder.remove(key)
            visibleOrder.add(key)
        } else {
            if (!visibleOrder.remove(key)) return
        }
        val next = if (visibleOrder.size <= maxActive) {
            visibleOrder.toSet()
        } else {
            visibleOrder.subList(visibleOrder.size - maxActive, visibleOrder.size).toSet()
        }
        if (next != activeKeys) {
            activeKeys = next
        }
    }

    fun clear() {
        if (visibleOrder.isEmpty() && activeKeys.isEmpty()) return
        visibleOrder.clear()
        activeKeys = emptySet()
    }
}

internal val LocalInlineGifPool = staticCompositionLocalOf { InlineGifPool() }

internal fun resolveCachedMediaFile(localPath: String): File? {
    if (localPath.isBlank()) return null
    val candidate = File(localPath)
    return candidate.takeIf { usableCacheFile(it) && !it.name.endsWith(".download") }
}

private val IMAGE_MEDIA_EXTENSIONS = setOf("gif", "webp", "png", "jpg", "jpeg")
private val IMAGE_FTYP_BRANDS = setOf("avif", "heic", "heix", "mif1")

/**
 * Classifies whether a cached media file should be decoded as an image (GIF,
 * WebP, PNG, JPEG) rather than handed to ExoPlayer. Outgoing keyboard/gallery
 * GIFs stay cached as `.gif` files even after Instagram echoes them back as
 * `kind = "gif"` animated media, and ExoPlayer cannot play GIF containers.
 */
internal fun isImageMediaFile(file: File): Boolean {
    val header = ByteArray(12)
    val read = runCatching {
        file.inputStream().use { it.read(header) }
    }.getOrDefault(0)

    if (read >= 6 &&
        header[0] == 'G'.code.toByte() &&
        header[1] == 'I'.code.toByte() &&
        header[2] == 'F'.code.toByte() &&
        header[3] == '8'.code.toByte() &&
        (header[4] == '7'.code.toByte() || header[4] == '9'.code.toByte()) &&
        header[5] == 'a'.code.toByte()
    ) {
        return true
    }
    if (read >= 12 &&
        header[0] == 'R'.code.toByte() &&
        header[1] == 'I'.code.toByte() &&
        header[2] == 'F'.code.toByte() &&
        header[3] == 'F'.code.toByte() &&
        header[8] == 'W'.code.toByte() &&
        header[9] == 'E'.code.toByte() &&
        header[10] == 'B'.code.toByte() &&
        header[11] == 'P'.code.toByte()
    ) {
        return true
    }
    if (read >= 8 &&
        header[0] == 0x89.toByte() &&
        header[1] == 0x50.toByte() &&
        header[2] == 0x4E.toByte() &&
        header[3] == 0x47.toByte() &&
        header[4] == 0x0D.toByte() &&
        header[5] == 0x0A.toByte() &&
        header[6] == 0x1A.toByte() &&
        header[7] == 0x0A.toByte()
    ) {
        return true
    }
    if (read >= 3 &&
        header[0] == 0xFF.toByte() &&
        header[1] == 0xD8.toByte() &&
        header[2] == 0xFF.toByte()
    ) {
        return true
    }
    if (read >= 12 &&
        header[4] == 'f'.code.toByte() &&
        header[5] == 't'.code.toByte() &&
        header[6] == 'y'.code.toByte() &&
        header[7] == 'p'.code.toByte()
    ) {
        val brand = String(header, 8, 4, Charsets.ISO_8859_1).lowercase(Locale.US)
        return brand in IMAGE_FTYP_BRANDS
    }
    return file.extension.lowercase(Locale.US) in IMAGE_MEDIA_EXTENSIONS
}

private data class ResolvedInlineGif(
    val file: File,
    val isImage: Boolean,
)

/**
 * Resolves a GIF from its local cache or the Go client once its row settles in
 * the viewport, then animates it inline (via Coil for `.gif`/image files or
 * ExoPlayer while it holds a slot in [InlineGifPool] for `.mp4` clips).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun InlineGif(
    threadId: String,
    messageId: String,
    media: MessageMedia,
    loadMedia: MediaLoader?,
    modifier: Modifier = Modifier,
) {
    val pool = LocalInlineGifPool.current
    val gifKey = remember(messageId, media.partIndex) { "$messageId:${media.partIndex}" }
    var visible by remember(gifKey) { mutableStateOf(false) }
    var resolved by remember(gifKey, media) { mutableStateOf<ResolvedInlineGif?>(null) }
    var failed by remember(gifKey, media) { mutableStateOf(false) }
    var playbackFailed by remember(gifKey, media) { mutableStateOf(false) }
    val needsVideoSlot = !media.isRestricted && visible && resolved?.isImage != true && !playbackFailed
    val canPlay by remember(pool, gifKey) {
        derivedStateOf { pool.isActive(gifKey) }
    }

    DisposableEffect(pool, gifKey) {
        onDispose { pool.setVisible(gifKey, false) }
    }

    LaunchedEffect(pool, gifKey, needsVideoSlot) {
        pool.setVisible(gifKey, needsVideoSlot)
    }

    LaunchedEffect(gifKey, threadId, media, visible) {
        resolved = null
        failed = false
        playbackFailed = false
        if (!visible || media.isRestricted) return@LaunchedEffect
        try {
            val file = if (messageId.startsWith("local:")) {
                withContext(Dispatchers.IO) { resolveCachedMediaFile(media.localPath) }
            } else {
                loadMedia?.invoke(threadId, messageId, media)
            }
            if (file != null) {
                resolved = ResolvedInlineGif(file, withContext(Dispatchers.IO) { isImageMediaFile(file) })
            } else {
                failed = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    Box(
        modifier = modifier.onVisibilityChanged(
            minDurationMs = INLINE_GIF_SETTLE_MS,
            minFractionVisible = INLINE_GIF_MIN_VISIBLE_FRACTION,
        ) { visible = it },
        contentAlignment = Alignment.Center,
    ) {
        val loaded = resolved
        when {
            loaded != null && loaded.isImage -> {
                AnimatedGifImage(
                    file = loaded.file,
                    media = media,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            loaded != null && canPlay && !playbackFailed -> {
                LoopingVideo(
                    file = loaded.file,
                    shutter = { ThumbnailImage(media = media, modifier = Modifier.fillMaxSize()) },
                    onPlaybackError = { playbackFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                ThumbnailImage(media = media, modifier = Modifier.fillMaxSize())
                if (loaded == null && visible && !failed) {
                    ContainedLoadingIndicator(modifier = Modifier.size(52.dp))
                }
            }
        }
    }
}

@Composable
private fun AnimatedGifImage(
    file: File,
    media: MessageMedia,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val request = remember(context, file) {
        ImageRequest.Builder(context)
            .data(file)
            // A crossfade restarts the animation from frame zero.
            .crossfade(false)
            .build()
    }
    var failed by remember(file) { mutableStateOf(false) }
    if (failed) {
        ThumbnailImage(media = media, modifier = modifier)
        return
    }
    AsyncImage(
        model = request,
        contentDescription = stringResource(R.string.chat_media_open),
        contentScale = ContentScale.Crop,
        modifier = modifier,
        onState = { state -> failed = state is AsyncImagePainter.State.Error },
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun createExoPlayer(
    context: Context,
    preferSoftwareDecoder: Boolean,
    audioAttributes: AudioAttributes,
    handleAudioFocus: Boolean,
): ExoPlayer {
    val renderersFactory = DefaultRenderersFactory(context)
        .setEnableDecoderFallback(true)
        .apply {
            if (preferSoftwareDecoder) {
                setMediaCodecSelector(MediaCodecSelector.PREFER_SOFTWARE)
            }
        }
    return ExoPlayer.Builder(context, renderersFactory)
        .setAudioAttributes(audioAttributes, handleAudioFocus)
        .build()
}

internal fun isDecoderFailureCode(errorCode: Int): Boolean =
    errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED

internal fun PlaybackException.isDecoderFailure(): Boolean = isDecoderFailureCode(errorCode)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun LoopingVideo(
    file: File,
    shutter: @Composable () -> Unit,
    onPlaybackError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnPlaybackError by rememberUpdatedState(onPlaybackError)
    var preferSoftwareDecoder by remember(file) { mutableStateOf(false) }
    val exoPlayer = remember(file, preferSoftwareDecoder) {
        createExoPlayer(
            context = context,
            preferSoftwareDecoder = preferSoftwareDecoder,
            audioAttributes = AudioAttributes.DEFAULT,
            handleAudioFocus = false,
        ).apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
        }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val playerListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (!preferSoftwareDecoder && error.isDecoderFailure()) {
                    preferSoftwareDecoder = true
                } else {
                    latestOnPlaybackError()
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> exoPlayer.playWhenReady = false
                Lifecycle.Event.ON_START -> exoPlayer.playWhenReady = true
                else -> Unit
            }
        }
        exoPlayer.addListener(playerListener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            exoPlayer.removeListener(playerListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    ContentFrame(
        player = exoPlayer,
        modifier = modifier,
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
        contentScale = ContentScale.Crop,
        shutter = shutter,
    )
}

@Composable
internal fun MediaPlayBadge(
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(56.dp),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC141318),
        contentColor = Color.White,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        shadowElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = contentDescription,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
internal fun MediaOverlayPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = Color(0xB8141318),
        contentColor = Color.White,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaPlaceholder(isLoading: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            LoadingIndicator()
        } else {
            Icon(
                imageVector = Icons.Rounded.BrokenImage,
                contentDescription = stringResource(R.string.chat_media_unavailable),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

/**
 * Placeholder for Instagram view-once media. The Go core deliberately exposes
 * no URL for it: the one allowed view belongs to the official app, so the
 * bubble explains why the attachment cannot be opened here.
 */
@Composable
fun ViewOnceNotice(
    media: MessageMedia,
    onLongClick: (() -> Unit)? = null,
    fillWidth: Boolean = false,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    NoticeCard(
        icon = Icons.Rounded.VisibilityOff,
        text = stringResource(viewOnceNoticeText(media)),
        onLongClick = onLongClick,
        onClick = { openInstagramInbox(context) },
        fillWidth = fillWidth,
        shape = shape,
        modifier = modifier,
    )
}

/**
 * Notice for an expired share (for example a story Instagram no longer has).
 * It uses the same card as the view-once notice: the media cannot be opened,
 * and the text explains why.
 */
@Composable
fun UnavailableShareNotice(
    text: String,
    onLongClick: (() -> Unit)? = null,
    fillWidth: Boolean = false,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
) {
    NoticeCard(
        icon = Icons.Rounded.VisibilityOff,
        text = text,
        onLongClick = onLongClick,
        fillWidth = fillWidth,
        shape = shape,
        modifier = modifier,
    )
}

@Composable
private fun NoticeCard(
    icon: ImageVector,
    text: String,
    onLongClick: (() -> Unit)? = null,
    fillWidth: Boolean = false,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val longClickLabel = stringResource(R.string.chat_message_actions)
    val palette = LocalChatThemePalette.current
    Row(
        modifier = modifier
            .then(
                if (fillWidth) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier.widthIn(max = 260.dp)
                },
            )
            .clip(shape)
            .background(palette.nestedCardContainer)
            .combinedClickable(
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = { onClick?.invoke() },
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.nestedCardSecondary,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.nestedCardContent,
        )
    }
}

/** Notice copy for a view-once attachment, honouring Instagram's replay policy. */
@StringRes
internal fun viewOnceNoticeText(media: MessageMedia): Int {
    val video = media.type == "video"
    return when (media.limitedPolicy) {
        LimitedMediaPolicy.Once -> if (video) R.string.chat_view_once_video else R.string.chat_view_once_photo
        LimitedMediaPolicy.Replay -> if (video) R.string.chat_view_twice_video else R.string.chat_view_twice_photo
        else -> R.string.idmx_limited_unknown
    }
}

/**
 * Optimistic preview for an attachment that is still uploading. Images load
 * straight from the picked content URI; videos show a play card until the
 * server representation replaces the bubble.
 */
@Composable
fun LocalMediaThumbnail(
    media: PendingMedia,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
) {
    when (media.kind) {
        "image", "video" -> LocalVisualThumbnail(
            media = media,
            onLongClick = onLongClick,
            shape = shape,
            modifier = modifier,
        )

        else -> LocalFileCard(
            media = media,
            onLongClick = onLongClick,
            modifier = modifier,
        )
    }
}

@Composable
private fun LocalVisualThumbnail(
    media: PendingMedia,
    onLongClick: (() -> Unit)?,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
) {
    val longClickLabel = stringResource(R.string.chat_message_actions)
    Box(
        modifier = modifier
            .widthIn(max = MediaVisualMaxWidth)
            .heightIn(max = MediaVisualMaxHeight)
            .aspectRatio(media.aspectRatio)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (media.kind == "image") {
            val uri = remember(media.uri) { media.uri.toUri() }
            var loadState by remember(media.uri) { mutableStateOf(ImageLoadState.Loading) }
            AsyncImage(
                model = uri,
                contentDescription = stringResource(R.string.chat_media_open),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onState = { state -> loadState = state.toLoadState() },
            )
            when (loadState) {
                ImageLoadState.Loading -> MediaPlaceholder(isLoading = true)
                ImageLoadState.Error -> MediaPlaceholder(isLoading = false)
                ImageLoadState.Loaded -> Unit
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center,
            ) {
                MediaPlayBadge(
                    contentDescription = stringResource(R.string.chat_video_play),
                )
                if (media.durationMs > 0) {
                    MediaOverlayPill(
                        text = formatMediaDuration(media.durationMs),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalFileCard(
    media: PendingMedia,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val longClickLabel = stringResource(R.string.chat_message_actions)
    Row(
        modifier = modifier
            .widthIn(min = 170.dp, max = 260.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = {},
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (media.kind == "audio") {
                Icons.Rounded.MusicNote
            } else {
                Icons.Rounded.AttachFile
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = media.fileName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (media.durationMs > 0) {
                Text(
                    text = formatMediaDuration(media.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun formatMediaDuration(milliseconds: Int): String {
    val totalSeconds = milliseconds / 1000
    return String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
}
