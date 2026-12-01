package com.goldrift.instadm

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.goldrift.instadm.data.AppearanceProfile
import com.goldrift.instadm.data.BubblePadding
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.ChatWallpaper
import com.goldrift.instadm.data.MessageDensity
import com.goldrift.instadm.data.SwipeReplyDrag
import com.goldrift.instadm.data.appearanceAttachmentCorner
import com.goldrift.instadm.data.appearanceBubblePadding
import com.goldrift.instadm.data.appearanceQuoteCorner
import com.goldrift.instadm.ui.theme.withChatFont
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationAppearanceTest {
    @Test fun nestedShapesAndInsetsRetainDefaultsAndRespectBounds() {
        assertEquals(BubblePadding(14, 9, 9, 9), appearanceBubblePadding(false, false))
        assertEquals(BubblePadding(14, 9, 14, 9), appearanceBubblePadding(false, true))
        assertEquals(BubblePadding(4, 4, 4, 4), appearanceBubblePadding(true, true))
        for (radius in 0..32) {
            assertEquals((radius - 4).coerceAtLeast(0), appearanceAttachmentCorner(radius))
            assertEquals((radius - 8).coerceAtLeast(0), appearanceQuoteCorner(radius))
        }
        assertEquals(20, appearanceAttachmentCorner(24))
        assertEquals(16, appearanceQuoteCorner(24))
    }

    @Test fun fontScalingPreservesDefaultAndScalesLineHeight() {
        val style = TextStyle(fontSize = 20.sp, lineHeight = 24.sp)
        assertEquals(style, style.withChatFont(ChatAppearance()))
        for (percent in listOf(85, 100, 125, 150)) {
            val scaled = style.withChatFont(ChatAppearance(fontPercent = percent))
            assertEquals(20f * percent / 100f, scaled.fontSize.value, 0.001f)
            assertEquals(24f * percent / 100f, scaled.lineHeight.value, 0.001f)
        }
    }

    @Test fun cancelledOrDisabledSwipeCannotReplyAndNewGestureStartsAtZero() {
        for (scale in listOf(0.75f, 1f, 2f, 3f, 4f)) {
            val threshold = 56f * scale
            val max = 88f * scale
            val idle = SwipeReplyDrag()
            assertEquals(idle, idle.move(max, max))
            val start = idle.start()
            assertEquals(0f, start.move(-max, max).offsetPx, 0f)
            assertFalse(start.move(threshold - 1f, max).shouldReply(threshold, true))
            val armed = start.move(max * 2, max)
            assertEquals(max, armed.offsetPx, 0f)
            assertTrue(armed.shouldReply(threshold, true))
            assertFalse(armed.shouldReply(threshold, false))
            assertFalse(armed.move(-max, max).shouldReply(threshold, true))
            assertFalse(armed.reset().shouldReply(threshold, true))
            assertEquals(0f, armed.start().offsetPx, 0f)
        }
    }

    @Test fun gestureFlagsRemainIndependentInAllWallpaperAndDensityProfiles() {
        for (wallpaper in ChatWallpaper.entries) for (density in MessageDensity.entries) {
            for (swipe in listOf(false, true)) for (tap in listOf(false, true)) {
                val profile = AppearanceProfile(chat = ChatAppearance(wallpaper = wallpaper, density = density,
                    swipeReply = swipe, doubleTapReaction = tap, fontPercent = 150, bubbleRadius = 0))
                assertEquals(profile, AppearanceProfile.decode(profile.encode()))
            }
        }
    }
}
