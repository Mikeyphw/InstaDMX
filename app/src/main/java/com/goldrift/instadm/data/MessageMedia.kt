package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.media.ExportCategory
import io.github.mikeyphw.instadmx.media.LimitedMediaPolicy
import io.github.mikeyphw.instadmx.media.exportCategory
import io.github.mikeyphw.instadmx.media.limitedMediaPolicy
import java.net.URI
import java.net.URLDecoder

/**
 * One inbound attachment from a normalized Go message. Download URLs are
 * signed and expire, so they are only used for inline thumbnails; opening a
 * full-size image or video goes through the Go downloader for a fresh URL.
 */
data class MessageMedia(
    val type: String,
    val url: String,
    val fallbackUrl: String = "",
    val previewUrl: String = "",
    val previewFallbackUrl: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Int = 0,
    val partIndex: Int = 0,
    /** Local file for a downloaded or just-sent attachment, when known. */
    val localPath: String = "",
    /** Voice-note amplitudes (0..1) for the waveform. */
    val waveform: List<Float> = emptyList(),
    val attachmentFbid: String = "",
    val transcript: String = "",
    /**
     * Instagram view-once media. The Go core deliberately exposes no URL for
     * it, because the one allowed view belongs to the official app.
     */
    val viewOnce: Boolean = false,
    /** Raven policy: `viewed`, `replayed` or `unknown`. Not a remaining-view count. */
    val viewMode: String = "",
    /**
     * Instagram media ID for a native reel share. The DM payload only has a
     * preview, so the Go core resolves the playable video from this ID.
     */
    val targetId: String = "",
    /** Reel shortcode from the share URL, used only as a media-info referer. */
    val shortcode: String = "",
    /**
     * Public URL of a shared item. Instagram sends it alongside a reel's media
     * ID; for posts, stories, and pages it matches [url].
     */
    val targetUrl: String = "",
    /** Instagram's accessibility description for a sticker. */
    val altText: String = "",
    /** Music track title, or the commenter when a reel is shared from a comment. */
    val title: String = "",
    /** Music artist, or the comment text when a reel is shared from a comment. */
    val subtitle: String = "",
) {
    internal val limitedPolicy: LimitedMediaPolicy
        get() = limitedMediaPolicy(viewOnce, viewMode)

    val isRestricted: Boolean
        get() = limitedPolicy.restricted

    val isAudio: Boolean
        get() = !isRestricted && type == "audio"

    internal val exportCategory: ExportCategory?
        get() = exportCategory(
            type = type,
            restricted = isRestricted,
            hasSource = localPath.isNotBlank() || url.isNotBlank() || fallbackUrl.isNotBlank() ||
                (isSharedMedia && targetId.isNotBlank()),
        )

    /** Instagram's store, cutout, avatar, AI, and animated stickers. */
    val isSticker: Boolean
        get() = !isRestricted && type == "sticker"

    /** Playable voice note: audio with a local file or a downloadable URL. */
    val isVoiceNote: Boolean
        get() = !isRestricted && isAudio && (localPath.isNotBlank() || fullUrl.isNotBlank())

    /** A music share: artwork plus a 30s preview, never a full track. */
    val isMusic: Boolean
        get() = !isRestricted && type == "music"

    /** The playable 30s preview of a music share; blank when Instagram sent only artwork. */
    val musicAudioUrl: String
        get() = if (isMusic) url.ifBlank { fallbackUrl } else ""

    /** A native reel share with a preview and a resolvable media ID. */
    val isReel: Boolean
        get() = !isRestricted && type == "reel"

    val isPost: Boolean get() = !isRestricted && type == "post"
    val isStory: Boolean get() = !isRestricted && type == "story"
    val isSharedMedia: Boolean get() = isReel || isPost || isStory

    /** Comment carried by a shared reel, unavailable for restricted attachments. */
    val shareComment: ShareComment?
        get() {
            if (!isSharedMedia) return null
            val author = title.trim()
            val text = subtitle.trim()
            if (author.isEmpty() && text.isEmpty()) return null
            return ShareComment(author, text)
        }

    /** An external or unresolvable XMA share rendered as a link card. */
    val isLink: Boolean
        get() = !isRestricted && type == "link"

    /** A live-location XMA share, whose URL is an `instagram://` deep link. */
    val isLiveLocation: Boolean
        get() = !isRestricted && type == "link" && parseLiveLocation(url.ifBlank { targetUrl }) != null

    val isVideo: Boolean
        get() = when (type) {
            "video", "gif", "reel" -> true
            // A link's URL is a web page, not a playable media file.
            "link", "post", "story" -> false
            // A music item's URL is the 30s preview, an mp4 carrying AAC audio.
            "music" -> false
            else -> type != "audio" && fullUrl.isVideoUrl()
        }

    /** Attachments the chat bubble can render inline. */
    val isVisual: Boolean
        get() = !isRestricted && (isVideo || type in VISUAL_TYPES)

    val thumbnailUrl: String
        get() = if (isRestricted) "" else previewUrl.ifBlank {
            previewFallbackUrl.ifBlank {
                // Video URLs cannot be decoded as images, a link's URL is an
                // HTML page, and a music URL is the preview mp4; show the card
                // instead of asking Coil to load any of them as an image.
                if (isVideo || isLink || isMusic || isSharedMedia) "" else url.ifBlank { fallbackUrl }
            }
        }

    val fullUrl: String
        get() = if (isRestricted) "" else url.ifBlank {
            fallbackUrl.ifBlank { previewUrl.ifBlank { previewFallbackUrl } }
        }

    /**
     * Sticker image to animate inline. The full URL is Instagram's animated
     * WebP; the preview is often a static JPEG used for normal thumbnails.
     */
    val stickerUrl: String
        get() {
            if (isRestricted) return ""
            if (url.isNotBlank() && !url.isVideoUrl()) return url
            if (fallbackUrl.isNotBlank() && !fallbackUrl.isVideoUrl()) return fallbackUrl
            return thumbnailUrl
        }

    /**
     * Link shown under a shared post, story, reel, or page. Older reel and post
     * rows only keep the shortcode, so the public URL is rebuilt from it.
     */
    val shareUrl: String
        get() = when {
            isRestricted -> ""
            targetUrl.isNotBlank() -> targetUrl
            isLink -> url.ifBlank { fallbackUrl }
            isReel && shortcode.isNotBlank() -> "$INSTAGRAM_REEL_URL$shortcode/"
            isPost && shortcode.isNotBlank() -> "$INSTAGRAM_POST_URL$shortcode/"
            else -> ""
        }

    val aspectRatio: Float
        get() {
            if ((isReel || isStory) && (width <= 0 || height <= 0)) return REEL_ASPECT_RATIO
            if (width <= 0 || height <= 0) return DEFAULT_ASPECT_RATIO
            return (width.toFloat() / height.toFloat())
                .coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        }

    private fun String.isVideoUrl(): Boolean {
        val path = substringBefore('?').lowercase()
        return path.endsWith(".mp4") || path.endsWith(".m4v")
    }

    private companion object {
        val VISUAL_TYPES = setOf("image", "gif", "sticker", "media")
        const val INSTAGRAM_REEL_URL = "https://www.instagram.com/reel/"
        const val INSTAGRAM_POST_URL = "https://www.instagram.com/p/"
        const val DEFAULT_ASPECT_RATIO = 1f
        const val REEL_ASPECT_RATIO = 9f / 16f
        const val MIN_ASPECT_RATIO = 0.6f
        const val MAX_ASPECT_RATIO = 1.8f
    }
}

/** Author and text of a reel shared from a comment. */
data class ShareComment(val author: String, val text: String)

/** Coordinates of an Instagram live-location share. */
data class LiveLocation(val latitude: Double, val longitude: Double)

/** Parses `instagram://live_location/?latitude=..&longitude=..`; null otherwise. */
internal fun parseLiveLocation(raw: String): LiveLocation? = runCatching {
    val uri = URI(raw.trim())
    if (!uri.scheme.equals("instagram", ignoreCase = true)) return@runCatching null
    // URI leaves host null when the authority is not a valid hostname, and
    // `live_location` has an underscore, so fall back to the raw authority.
    val host = uri.host ?: uri.rawAuthority
    if (!host.equals("live_location", ignoreCase = true)) return@runCatching null
    val query = uri.rawQuery ?: return@runCatching null
    val params = HashMap<String, String>()
    for (pair in query.split('&')) {
        val separator = pair.indexOf('=')
        if (separator <= 0) continue
        // A malformed escape throws and the whole link is rejected.
        params[pair.substring(0, separator)] =
            URLDecoder.decode(pair.substring(separator + 1), "UTF-8")
    }
    val latitude = params["latitude"]?.toDoubleOrNull() ?: return@runCatching null
    val longitude = params["longitude"]?.toDoubleOrNull() ?: return@runCatching null
    if (!latitude.isFinite() || !longitude.isFinite()) return@runCatching null
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return@runCatching null
    LiveLocation(latitude, longitude)
}.getOrNull()
