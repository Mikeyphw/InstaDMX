package com.goldrift.instadm.ui.chat

import kotlin.math.roundToInt

internal const val AVATAR_CROP_MIN_ZOOM = 1f
internal const val AVATAR_CROP_MAX_ZOOM = 4f

/** How the source image sits behind the fixed square crop window. */
internal data class AvatarCropTransform(
    val zoom: Float = AVATAR_CROP_MIN_ZOOM,
    /** Image translation inside the window, in viewport pixels. */
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/** Allowed translation so the image always covers the square window. */
internal data class AvatarCropBounds(
    val minOffsetX: Float,
    val maxOffsetX: Float,
    val minOffsetY: Float,
    val maxOffsetY: Float,
)

/** The square region of the oriented source bitmap that fills the window. */
internal data class AvatarCropRect(
    val left: Int,
    val top: Int,
    val size: Int,
)

/**
 * Viewport pixels per source pixel at zoom 1. Using the short edge makes the
 * image cover the square window; longer edges extend past it.
 */
internal fun avatarCropBaseScale(imageWidth: Int, imageHeight: Int, windowPx: Float): Float {
    val shortEdge = minOf(imageWidth, imageHeight)
    if (shortEdge <= 0 || windowPx <= 0f) return 0f
    return windowPx / shortEdge.toFloat()
}

internal fun avatarCropBounds(
    imageWidth: Int,
    imageHeight: Int,
    windowPx: Float,
    zoom: Float,
): AvatarCropBounds {
    val baseScale = avatarCropBaseScale(imageWidth, imageHeight, windowPx)
    if (baseScale <= 0f) return AvatarCropBounds(0f, 0f, 0f, 0f)
    val scale = baseScale * zoom.coerceIn(AVATAR_CROP_MIN_ZOOM, AVATAR_CROP_MAX_ZOOM)
    val slackX = ((imageWidth * scale - windowPx) / 2f).coerceAtLeast(0f)
    val slackY = ((imageHeight * scale - windowPx) / 2f).coerceAtLeast(0f)
    return AvatarCropBounds(
        minOffsetX = if (slackX > 0f) -slackX else 0f,
        maxOffsetX = slackX,
        minOffsetY = if (slackY > 0f) -slackY else 0f,
        maxOffsetY = slackY,
    )
}

internal fun clampAvatarCropTransform(
    transform: AvatarCropTransform,
    imageWidth: Int,
    imageHeight: Int,
    windowPx: Float,
): AvatarCropTransform {
    val zoom = transform.zoom.coerceIn(AVATAR_CROP_MIN_ZOOM, AVATAR_CROP_MAX_ZOOM)
    val bounds = avatarCropBounds(imageWidth, imageHeight, windowPx, zoom)
    return AvatarCropTransform(
        zoom = zoom,
        offsetX = transform.offsetX.coerceIn(bounds.minOffsetX, bounds.maxOffsetX),
        offsetY = transform.offsetY.coerceIn(bounds.minOffsetY, bounds.maxOffsetY),
    )
}

internal fun avatarCropRect(
    imageWidth: Int,
    imageHeight: Int,
    windowPx: Float,
    transform: AvatarCropTransform,
): AvatarCropRect {
    val clamped = clampAvatarCropTransform(transform, imageWidth, imageHeight, windowPx)
    val scale = avatarCropBaseScale(imageWidth, imageHeight, windowPx) * clamped.zoom
    if (scale <= 0f) return AvatarCropRect(left = 0, top = 0, size = 0)

    val windowInSource = windowPx / scale
    val size = windowInSource.roundToInt()
        .coerceAtMost(minOf(imageWidth, imageHeight))
        .coerceAtLeast(1)
    val scaledWidth = imageWidth * scale
    val scaledHeight = imageHeight * scale
    val imageLeft = (windowPx - scaledWidth) / 2f + clamped.offsetX
    val imageTop = (windowPx - scaledHeight) / 2f + clamped.offsetY
    val left = (-imageLeft / scale).roundToInt().coerceIn(0, imageWidth - size)
    val top = (-imageTop / scale).roundToInt().coerceIn(0, imageHeight - size)
    return AvatarCropRect(left = left, top = top, size = size)
}

/**
 * Applies one gesture update. Zooming around [focusX]/[focusY] keeps the source
 * point under the fingers in place before the pan is added and clamped.
 */
internal fun avatarCropTransformAfterGesture(
    current: AvatarCropTransform,
    panX: Float,
    panY: Float,
    zoomChange: Float,
    focusX: Float,
    focusY: Float,
    imageWidth: Int,
    imageHeight: Int,
    windowPx: Float,
): AvatarCropTransform {
    val baseScale = avatarCropBaseScale(imageWidth, imageHeight, windowPx)
    if (baseScale <= 0f) return AvatarCropTransform()
    val currentZoom = current.zoom.coerceIn(AVATAR_CROP_MIN_ZOOM, AVATAR_CROP_MAX_ZOOM)
    val nextZoom = (currentZoom * zoomChange).coerceIn(AVATAR_CROP_MIN_ZOOM, AVATAR_CROP_MAX_ZOOM)
    val currentScale = baseScale * currentZoom
    val nextScale = baseScale * nextZoom

    val currentLeft = (windowPx - imageWidth * currentScale) / 2f + current.offsetX
    val currentTop = (windowPx - imageHeight * currentScale) / 2f + current.offsetY
    val focusSourceX = (focusX - currentLeft) / currentScale
    val focusSourceY = (focusY - currentTop) / currentScale

    val nextLeft = focusX - focusSourceX * nextScale + panX
    val nextTop = focusY - focusSourceY * nextScale + panY
    val nextOffsetX = nextLeft - (windowPx - imageWidth * nextScale) / 2f
    val nextOffsetY = nextTop - (windowPx - imageHeight * nextScale) / 2f

    return clampAvatarCropTransform(
        AvatarCropTransform(zoom = nextZoom, offsetX = nextOffsetX, offsetY = nextOffsetY),
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        windowPx = windowPx,
    )
}
