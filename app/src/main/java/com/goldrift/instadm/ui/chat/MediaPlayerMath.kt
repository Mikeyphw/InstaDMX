package com.goldrift.instadm.ui.chat

import com.goldrift.instadm.data.MessageMedia
import io.github.mikeyphw.instadmx.media.limitedMediaPolicy
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** One slideable media item inside the full-screen chat viewer. */
data class MediaViewerItem(
    val messageId: String,
    val media: MessageMedia,
    val senderName: String = "",
    val timestamp: String = "",
) {
    val key: String get() = "$messageId:${media.partIndex}"
}

/** Chat media gallery and starting position shown in the full-screen viewer. */
data class MediaViewerRequest(
    val threadId: String,
    val items: List<MediaViewerItem>,
    val initialIndex: Int = 0,
)

internal fun isViewableChatMedia(media: MessageMedia): Boolean =
    !media.isRestricted && (media.isVisual || media.isSharedMedia)

/**
 * Collects all openable visual media across a chat transcript in chronological
 * order and points [MediaViewerRequest.initialIndex] at the tapped attachment.
 */
internal fun buildChatMediaViewerRequest(
    threadId: String,
    messages: List<ChatMessage>,
    tappedMessageId: String,
    tappedMedia: MessageMedia,
    selfSenderName: String,
    fallbackSenderName: String,
    resolveSenderName: (ChatMessage) -> String = { it.senderName },
): MediaViewerRequest {
    require(isViewableChatMedia(tappedMedia)) { "Media is not viewable in the gallery" }
    val items = buildList {
        for (message in messages) {
            if (!message.isServerMessage() || message.isReactionLog() || message.isAdminNotice()) {
                continue
            }
            val senderName = when (message.sender) {
                MessageSender.Me -> selfSenderName
                MessageSender.Them -> resolveSenderName(message).ifBlank { fallbackSenderName }
            }
            for (attachment in message.media) {
                if (!isViewableChatMedia(attachment)) continue
                add(
                    MediaViewerItem(
                        messageId = message.id,
                        media = attachment,
                        senderName = senderName,
                        timestamp = message.timestamp,
                    ),
                )
            }
        }
    }

    val exactIndex = items.indexOfFirst {
        it.messageId == tappedMessageId && it.media == tappedMedia
    }.takeIf { it >= 0 } ?: items.indexOfFirst {
        it.messageId == tappedMessageId &&
            it.media.partIndex == tappedMedia.partIndex &&
            it.media.type == tappedMedia.type
    }

    if (exactIndex >= 0) {
        return MediaViewerRequest(
            threadId = threadId,
            items = items,
            initialIndex = exactIndex,
        )
    }

    val tappedMessage = messages.firstOrNull { it.id == tappedMessageId }
    val senderName = when {
        tappedMessage == null -> fallbackSenderName
        tappedMessage.sender == MessageSender.Me -> selfSenderName
        else -> resolveSenderName(tappedMessage).ifBlank { fallbackSenderName }
    }
    return MediaViewerRequest(
        threadId = threadId,
        items = listOf(
            MediaViewerItem(
                messageId = tappedMessageId,
                media = tappedMedia,
                senderName = senderName,
                timestamp = tappedMessage?.timestamp.orEmpty(),
            ),
        ),
        initialIndex = 0,
    )
}

internal val VideoPlaybackSpeeds = listOf(1f, 1.25f, 1.5f, 2f)
internal val VoicePlaybackSpeeds = listOf(1f, 1.5f, 2f)

internal data class MediaDismissTransform(
    val scale: Float,
    val cornerDp: Float,
    val backdropAlpha: Float,
    val chromeAlpha: Float,
)

internal data class ImageZoomState(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
)

internal fun canSwipeToDismiss(zoomScale: Float): Boolean = zoomScale <= ZOOM_DISMISS_EPSILON

internal fun shouldDismissMedia(
    offsetPx: Float,
    velocityPxPerSec: Float,
    thresholdPx: Float,
    flingVelocityPxPerSec: Float,
): Boolean {
    if (thresholdPx <= 0f) return false
    if (abs(offsetPx) >= thresholdPx) return true
    if (abs(velocityPxPerSec) < flingVelocityPxPerSec) return false
    // Ignore flings opposing the current pull direction so a quick snap-back does not dismiss.
    return offsetPx == 0f || sign(offsetPx) == sign(velocityPxPerSec)
}

internal fun shouldDismissDownward(
    offsetPx: Float,
    velocityPxPerSec: Float,
    thresholdPx: Float,
    flingVelocityPxPerSec: Float,
): Boolean {
    if (thresholdPx <= 0f || offsetPx < 0f) return false
    if (offsetPx >= thresholdPx) return true
    return velocityPxPerSec >= flingVelocityPxPerSec
}

internal fun mediaDismissTransform(
    offsetPx: Float,
    containerHeightPx: Float,
): MediaDismissTransform {
    if (containerHeightPx <= 0f) {
        return MediaDismissTransform(
            scale = 1f,
            cornerDp = 0f,
            backdropAlpha = 1f,
            chromeAlpha = 1f,
        )
    }
    val progress = (abs(offsetPx) / (containerHeightPx * DISMISS_TRAVEL_FRACTION)).coerceIn(0f, 1f)
    val chromeProgress = (progress / CHROME_FADE_END_PROGRESS).coerceIn(0f, 1f)
    return MediaDismissTransform(
        scale = 1f - (1f - MIN_DISMISS_SCALE) * progress,
        cornerDp = MAX_DISMISS_CORNER_DP * progress,
        backdropAlpha = (1f - progress).coerceIn(0f, 1f),
        chromeAlpha = (1f - chromeProgress).coerceIn(0f, 1f),
    )
}

internal fun clampImageScale(scale: Float): Float =
    scale.coerceIn(MIN_IMAGE_SCALE, MAX_IMAGE_SCALE)

internal fun clampImagePan(
    offsetX: Float,
    offsetY: Float,
    scale: Float,
    viewportWidth: Float,
    viewportHeight: Float,
): Pair<Float, Float> {
    val clampedScale = clampImageScale(scale)
    if (clampedScale <= 1f || viewportWidth <= 0f || viewportHeight <= 0f) {
        return 0f to 0f
    }
    val maxX = viewportWidth * (clampedScale - 1f) / 2f
    val maxY = viewportHeight * (clampedScale - 1f) / 2f
    return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
}

internal fun doubleTapZoomTarget(
    currentScale: Float,
    tapX: Float,
    tapY: Float,
    viewportWidth: Float,
    viewportHeight: Float,
): ImageZoomState {
    if (!canSwipeToDismiss(currentScale)) {
        return ImageZoomState(scale = 1f, offsetX = 0f, offsetY = 0f)
    }
    val targetScale = DOUBLE_TAP_ZOOM_SCALE
    val rawOffsetX = (viewportWidth / 2f - tapX) * (targetScale - 1f)
    val rawOffsetY = (viewportHeight / 2f - tapY) * (targetScale - 1f)
    val (clampedX, clampedY) = clampImagePan(
        offsetX = rawOffsetX,
        offsetY = rawOffsetY,
        scale = targetScale,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
    )
    return ImageZoomState(scale = targetScale, offsetX = clampedX, offsetY = clampedY)
}

internal fun nextPlaybackSpeed(current: Float, steps: List<Float>): Float {
    if (steps.isEmpty()) return 1f
    val index = steps.indexOfFirst { abs(it - current) < 0.01f }
    return if (index == -1) steps.first() else steps[(index + 1) % steps.size]
}

internal fun formatPlaybackSpeed(speed: Float): String {
    val hundredths = (speed * 100f).roundToInt()
    val formatted = when {
        hundredths % 100 == 0 -> "${hundredths / 100}"
        hundredths % 10 == 0 -> "${hundredths / 100}.${(hundredths % 100) / 10}"
        else -> "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
    }
    return "${formatted}×"
}

internal fun shouldAutoHidePlayerChrome(
    chromeVisible: Boolean,
    isVideo: Boolean,
    isPlaying: Boolean,
    isScrubbing: Boolean,
    isBuffering: Boolean,
): Boolean = chromeVisible && isVideo && isPlaying && !isScrubbing && !isBuffering

internal fun shouldKeepMediaScreenOn(
    isActivePage: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    playbackError: Boolean,
): Boolean = isActivePage && isPlaying && !isEnded && !playbackError

internal fun MediaViewerRequest.withCurrentPage(page: Int): MediaViewerRequest {
    if (items.isEmpty()) return this
    val clamped = page.coerceIn(0, items.lastIndex)
    return if (clamped == initialIndex) this else copy(initialIndex = clamped)
}

internal fun shouldStartNewViewerSession(
    wasOpen: Boolean,
    previous: MediaViewerRequest?,
    current: MediaViewerRequest,
): Boolean {
    if (!wasOpen) return true
    if (previous == null) return false
    if (previous.threadId != current.threadId) return true
    return previous.items !== current.items && previous.items != current.items
}

internal fun resolveVideoPlayWhenReadyOnStop(
    isChangingConfigurations: Boolean,
    wasPlaying: Boolean,
): Boolean = isChangingConfigurations && wasPlaying

/**
 * Serializes [request] for SavedInstanceState, windowing around [MediaViewerRequest.initialIndex]
 * so threads with hundreds of attachments stay well under Android's Binder transaction limit.
 */
internal fun encodeMediaViewerRequest(
    request: MediaViewerRequest,
    maxItems: Int = MAX_SAVED_MEDIA_VIEWER_ITEMS,
): String {
    if (request.items.isEmpty()) return ""
    val limit = maxItems.coerceAtLeast(1)
    if (request.items.any { !isViewableChatMedia(it.media) }) return ""
    val activeIndex = request.initialIndex.coerceIn(0, request.items.lastIndex)
    val startIndex = if (request.items.size <= limit) {
        0
    } else {
        (activeIndex - limit / 2).coerceIn(0, request.items.size - limit)
    }
    val endIndex = minOf(request.items.size, startIndex + limit)
    val savedIndex = activeIndex - startIndex

    val itemsJson = JSONArray()
    for (index in startIndex until endIndex) {
        val item = request.items[index]
        val media = item.media
        val itemJson = JSONObject()
            .put("messageId", item.messageId)
            .put("type", media.type)
        if (item.senderName.isNotEmpty()) itemJson.put("senderName", item.senderName)
        if (item.timestamp.isNotEmpty()) itemJson.put("timestamp", item.timestamp)
        if (media.url.isNotEmpty()) itemJson.put("url", media.url)
        if (media.fallbackUrl.isNotEmpty()) itemJson.put("fallbackUrl", media.fallbackUrl)
        if (media.previewUrl.isNotEmpty()) itemJson.put("previewUrl", media.previewUrl)
        if (media.previewFallbackUrl.isNotEmpty()) itemJson.put("previewFallbackUrl", media.previewFallbackUrl)
        if (media.width != 0) itemJson.put("width", media.width)
        if (media.height != 0) itemJson.put("height", media.height)
        if (media.durationMs != 0) itemJson.put("durationMs", media.durationMs)
        if (media.partIndex != 0) itemJson.put("partIndex", media.partIndex)
        if (media.localPath.isNotEmpty()) itemJson.put("localPath", media.localPath)
        if (media.targetId.isNotEmpty()) itemJson.put("targetId", media.targetId)
        if (media.shortcode.isNotEmpty()) itemJson.put("shortcode", media.shortcode)
        if (media.targetUrl.isNotEmpty()) itemJson.put("targetUrl", media.targetUrl)
        if (media.altText.isNotEmpty()) itemJson.put("altText", media.altText)
        itemsJson.put(itemJson)
    }

    return JSONObject()
        .put("threadId", request.threadId)
        .put("initialIndex", savedIndex)
        .put("items", itemsJson)
        .toString()
}

internal fun decodeMediaViewerRequest(encoded: String): MediaViewerRequest? {
    if (encoded.isBlank()) return null
    return runCatching {
        val root = JSONObject(encoded)
        val itemsJson = root.optJSONArray("items") ?: return@runCatching null
        if (itemsJson.length() == 0) return@runCatching null
        val items = ArrayList<MediaViewerItem>(itemsJson.length())
        for (index in 0 until itemsJson.length()) {
            val itemJson = itemsJson.optJSONObject(index) ?: continue
            val messageId = itemJson.optString("messageId")
            val type = itemJson.optString("type")
            if (limitedMediaPolicy(itemJson.opt("viewOnce"), itemJson.opt("viewMode")).restricted ||
                limitedMediaPolicy(itemJson.opt("view_once"), itemJson.opt("view_mode")).restricted
            ) return@runCatching null
            if (messageId.isEmpty() || type.isEmpty()) continue
            items += MediaViewerItem(
                messageId = messageId,
                media = MessageMedia(
                    type = type,
                    url = itemJson.optString("url"),
                    fallbackUrl = itemJson.optString("fallbackUrl"),
                    previewUrl = itemJson.optString("previewUrl"),
                    previewFallbackUrl = itemJson.optString("previewFallbackUrl"),
                    width = itemJson.optInt("width", 0),
                    height = itemJson.optInt("height", 0),
                    durationMs = itemJson.optInt("durationMs", 0),
                    partIndex = itemJson.optInt("partIndex", 0),
                    localPath = itemJson.optString("localPath"),
                    targetId = itemJson.optString("targetId"),
                    shortcode = itemJson.optString("shortcode"),
                    targetUrl = itemJson.optString("targetUrl"),
                    altText = itemJson.optString("altText"),
                ),
                senderName = itemJson.optString("senderName"),
                timestamp = itemJson.optString("timestamp"),
            )
        }
        if (items.isEmpty() || items.any { !isViewableChatMedia(it.media) }) return@runCatching null
        MediaViewerRequest(
            threadId = root.optString("threadId"),
            items = items,
            initialIndex = root.optInt("initialIndex", 0).coerceIn(0, items.lastIndex),
        )
    }.getOrNull()
}

private const val ZOOM_DISMISS_EPSILON = 1.01f
private const val DISMISS_TRAVEL_FRACTION = 0.5f
private const val MIN_DISMISS_SCALE = 0.8f
private const val MAX_DISMISS_CORNER_DP = 28f
private const val CHROME_FADE_END_PROGRESS = 0.25f
private const val MIN_IMAGE_SCALE = 1f
private const val MAX_IMAGE_SCALE = 5f
private const val DOUBLE_TAP_ZOOM_SCALE = 2.5f
private const val MAX_SAVED_MEDIA_VIEWER_ITEMS = 60
