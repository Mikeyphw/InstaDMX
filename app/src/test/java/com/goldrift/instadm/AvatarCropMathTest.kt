package com.goldrift.instadm

import com.goldrift.instadm.ui.chat.AvatarCropBounds
import com.goldrift.instadm.ui.chat.AvatarCropRect
import com.goldrift.instadm.ui.chat.AvatarCropTransform
import com.goldrift.instadm.ui.chat.avatarCropBaseScale
import com.goldrift.instadm.ui.chat.avatarCropBounds
import com.goldrift.instadm.ui.chat.avatarCropRect
import com.goldrift.instadm.ui.chat.avatarCropTransformAfterGesture
import com.goldrift.instadm.ui.chat.clampAvatarCropTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarCropMathTest {
    @Test
    fun landscapeImageScalesSoTheShortEdgeCoversTheSquareWindow() {
        assertEquals(0.15f, avatarCropBaseScale(4000, 2000, 300f), 0.0001f)
        assertEquals(AvatarCropBounds(-150f, 150f, 0f, 0f), avatarCropBounds(4000, 2000, 300f, 1f))
    }

    @Test
    fun portraitImageLeavesVerticalSlackOnly() {
        assertEquals(0.15f, avatarCropBaseScale(2000, 4000, 300f), 0.0001f)
        assertEquals(AvatarCropBounds(0f, 0f, -150f, 150f), avatarCropBounds(2000, 4000, 300f, 1f))
    }

    @Test
    fun imageSmallerThanTheWindowIsScaledUpWithoutOffsetSlackOnTheShortEdge() {
        assertEquals(3f, avatarCropBaseScale(150, 100, 300f), 0.0001f)
        assertEquals(AvatarCropBounds(-75f, 75f, 0f, 0f), avatarCropBounds(150, 100, 300f, 1f))
    }

    @Test
    fun zoomDoublesTheSlackAndDragClampsToTheImageEdges() {
        assertEquals(AvatarCropBounds(-450f, 450f, -150f, 150f), avatarCropBounds(4000, 2000, 300f, 2f))

        val clamped = clampAvatarCropTransform(
            AvatarCropTransform(zoom = 2f, offsetX = 9_999f, offsetY = -9_999f),
            imageWidth = 4000,
            imageHeight = 2000,
            windowPx = 300f,
        )
        assertEquals(450f, clamped.offsetX, 0.0001f)
        assertEquals(-150f, clamped.offsetY, 0.0001f)
    }

    @Test
    fun zoomIsClampedToTheSupportedRange() {
        val clamped = clampAvatarCropTransform(
            AvatarCropTransform(zoom = 99f),
            imageWidth = 4000,
            imageHeight = 2000,
            windowPx = 300f,
        )
        assertEquals(4f, clamped.zoom, 0.0001f)
    }

    @Test
    fun centeredLandscapeCropTakesTheTallestSquareFromTheSource() {
        assertEquals(
            AvatarCropRect(left = 1000, top = 0, size = 2000),
            avatarCropRect(4000, 2000, 300f, AvatarCropTransform()),
        )
    }

    @Test
    fun centeredPortraitCropTakesTheWidestSquareFromTheSource() {
        assertEquals(
            AvatarCropRect(left = 0, top = 1000, size = 2000),
            avatarCropRect(2000, 4000, 300f, AvatarCropTransform()),
        )
    }

    @Test
    fun zoomHalvesTheSourceCropAndCentersIt() {
        assertEquals(
            AvatarCropRect(left = 1500, top = 500, size = 1000),
            avatarCropRect(4000, 2000, 300f, AvatarCropTransform(zoom = 2f)),
        )
    }

    @Test
    fun horizontalOffsetMovesTheCropWindowAcrossTheSource() {
        assertEquals(
            AvatarCropRect(left = 0, top = 0, size = 2000),
            avatarCropRect(
                4000,
                2000,
                300f,
                AvatarCropTransform(zoom = 1f, offsetX = 150f),
            ),
        )
        assertEquals(
            AvatarCropRect(left = 2000, top = 0, size = 2000),
            avatarCropRect(
                4000,
                2000,
                300f,
                AvatarCropTransform(zoom = 1f, offsetX = -150f),
            ),
        )
    }

    @Test
    fun zoomedHorizontalEdgeOffsetsSelectTheSourceEdges() {
        assertEquals(
            AvatarCropRect(left = 0, top = 500, size = 1000),
            avatarCropRect(
                4000,
                2000,
                300f,
                AvatarCropTransform(zoom = 2f, offsetX = 450f),
            ),
        )
        assertEquals(
            AvatarCropRect(left = 3000, top = 500, size = 1000),
            avatarCropRect(
                4000,
                2000,
                300f,
                AvatarCropTransform(zoom = 2f, offsetX = -450f),
            ),
        )
    }

    @Test
    fun smallImageCropUsesItsShortEdgeAndStaysCentered() {
        assertEquals(
            AvatarCropRect(left = 25, top = 0, size = 100),
            avatarCropRect(150, 100, 300f, AvatarCropTransform()),
        )
    }

    @Test
    fun pinchKeepsTheSourcePointUnderTheFingersInPlace() {
        val result = avatarCropTransformAfterGesture(
            current = AvatarCropTransform(),
            panX = 0f,
            panY = 0f,
            zoomChange = 2f,
            focusX = 75f,
            focusY = 150f,
            imageWidth = 4000,
            imageHeight = 2000,
            windowPx = 300f,
        )

        assertEquals(2f, result.zoom, 0.0001f)
        assertEquals(75f, result.offsetX, 0.0001f)
        assertEquals(0f, result.offsetY, 0.0001f)
    }

    @Test
    fun pinchAtTheCenterKeepsTheOffsetCentered() {
        val result = avatarCropTransformAfterGesture(
            current = AvatarCropTransform(),
            panX = 0f,
            panY = 0f,
            zoomChange = 2f,
            focusX = 150f,
            focusY = 150f,
            imageWidth = 4000,
            imageHeight = 2000,
            windowPx = 300f,
        )

        assertEquals(2f, result.zoom, 0.0001f)
        assertEquals(0f, result.offsetX, 0.0001f)
        assertEquals(0f, result.offsetY, 0.0001f)
    }
}
