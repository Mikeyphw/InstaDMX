package com.goldrift.instadm

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.ui.theme.applyAppearance
import com.goldrift.instadm.ui.theme.applyBubbleAppearance
import com.goldrift.instadm.ui.theme.DarkColorScheme
import com.goldrift.instadm.ui.theme.LightColorScheme
import com.goldrift.instadm.ui.theme.Typography
import com.goldrift.instadm.ui.theme.messageBubbleColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bubble palette is derived from whatever scheme is active, so every
 * wallpaper palette (and every system contrast level) keeps the same role
 * relationships. These checks pin that contract to the static schemes.
 */
class ThemeColorsTest {
    private fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun assertPairContrast(fill: Color, onFill: Color, label: String) {
        val ratio = contrastRatio(fill, onFill)
        assertTrue("$label contrast was $ratio", ratio >= 4.5f)
    }

    @Test
    fun lightBubblesUseFilledAccentRoles() {
        val bubbles = messageBubbleColors(LightColorScheme, darkTheme = false)
        assertEquals(LightColorScheme.primary, bubbles.outgoing)
        assertEquals(LightColorScheme.onPrimary, bubbles.onOutgoing)
        assertEquals(LightColorScheme.surfaceContainerHigh, bubbles.incoming)
        assertEquals(LightColorScheme.onSurface, bubbles.onIncoming)
        assertEquals(LightColorScheme.primary, bubbles.composerAccent)
        assertEquals(LightColorScheme.onPrimary, bubbles.onComposerAccent)
    }

    @Test
    fun darkBubblesUseMutedContainerRoles() {
        val bubbles = messageBubbleColors(DarkColorScheme, darkTheme = true)
        assertEquals(DarkColorScheme.primaryContainer, bubbles.outgoing)
        assertEquals(DarkColorScheme.onPrimaryContainer, bubbles.onOutgoing)
        assertEquals(DarkColorScheme.surfaceContainerHigh, bubbles.incoming)
        assertEquals(DarkColorScheme.onSurface, bubbles.onIncoming)
        assertEquals(DarkColorScheme.primaryContainer, bubbles.composerAccent)
        assertEquals(DarkColorScheme.onPrimaryContainer, bubbles.onComposerAccent)
    }

    @Test
    fun bubbleTextStaysReadableInBothSchemes() {
        listOf(LightColorScheme to false, DarkColorScheme to true).forEach { (scheme, dark) ->
            val bubbles = messageBubbleColors(scheme, dark)
            val mode = if (dark) "dark" else "light"
            assertPairContrast(bubbles.outgoing, bubbles.onOutgoing, "$mode outgoing")
            assertPairContrast(bubbles.incoming, bubbles.onIncoming, "$mode incoming")
            assertPairContrast(bubbles.composerAccent, bubbles.onComposerAccent, "$mode composer")
            assertPairContrast(
                bubbles.quoteFromViewer,
                bubbles.onQuoteFromViewer,
                "$mode quote of the viewer",
            )
            assertPairContrast(
                bubbles.quoteFromThem,
                bubbles.onQuoteFromThem,
                "$mode quote of the other sender",
            )
        }
    }

    @Test
    fun quoteTintFollowsTheQuotedAuthor() {
        val light = messageBubbleColors(LightColorScheme, darkTheme = false)
        assertEquals(LightColorScheme.primaryContainer, light.quoteFromViewer)
        assertEquals(LightColorScheme.onPrimaryContainer, light.onQuoteFromViewer)
        assertEquals(LightColorScheme.surfaceContainerLowest, light.quoteFromThem)
        assertEquals(LightColorScheme.onSurface, light.onQuoteFromThem)

        val dark = messageBubbleColors(DarkColorScheme, darkTheme = true)
        // Dark outgoing bubbles already use primaryContainer, so the viewer's
        // quote keeps the filled primary role to stay distinct inside them.
        assertEquals(DarkColorScheme.primary, dark.quoteFromViewer)
        assertEquals(DarkColorScheme.onPrimary, dark.onQuoteFromViewer)
        assertEquals(DarkColorScheme.surfaceContainerLowest, dark.quoteFromThem)
        assertEquals(DarkColorScheme.onSurface, dark.onQuoteFromThem)
    }

    @Test
    fun surfaceContainersFormAStrictOrdering() {
        assertOrdered(LightColorScheme, listOf(
            LightColorScheme.surfaceContainerLowest,
            LightColorScheme.surfaceContainerLow,
            LightColorScheme.surfaceContainer,
            LightColorScheme.surfaceContainerHigh,
            LightColorScheme.surfaceContainerHighest,
        ), ascending = false)
        assertOrdered(DarkColorScheme, listOf(
            DarkColorScheme.surfaceContainerLowest,
            DarkColorScheme.surfaceContainerLow,
            DarkColorScheme.surfaceContainer,
            DarkColorScheme.surfaceContainerHigh,
            DarkColorScheme.surfaceContainerHighest,
        ), ascending = true)
    }

    private fun assertOrdered(scheme: ColorScheme, containers: List<Color>, ascending: Boolean) {
        containers.zipWithNext { lower, higher ->
            val lowerIsDarker = lower.luminance() < higher.luminance()
            assertTrue(
                "container sequence broke around ${scheme.primary}",
                lowerIsDarker == ascending,
            )
        }
    }

    @Test
    fun elevatedSurfacesAreNotTinted() {
        assertEquals(LightColorScheme.surface, LightColorScheme.surfaceTint)
        assertEquals(DarkColorScheme.surface, DarkColorScheme.surfaceTint)
        assertEquals(LightColorScheme.surface, LightColorScheme.background)
        assertEquals(DarkColorScheme.surface, DarkColorScheme.background)
    }

    @Test
    fun emphasizedTitleIsHeavierThanStandardAndHeadlineMediumIsBold() {
        val standardWeight = checkNotNull(Typography.titleLarge.fontWeight)
        val emphasizedWeight = checkNotNull(Typography.titleLargeEmphasized.fontWeight)
        assertTrue(emphasizedWeight > standardWeight)
        assertEquals(FontWeight.Bold, Typography.headlineMedium.fontWeight)
    }
    @Test fun customColorsKeepContrastAndDefaultPaletteUnchanged() {
        for ((scheme, dark) in listOf(LightColorScheme to false, DarkColorScheme to true)) {
            assertEquals(scheme, applyAppearance(scheme, dark, ChatAppearance()))
            val original = messageBubbleColors(scheme, dark)
            assertEquals(original, applyBubbleAppearance(original, ChatAppearance()))
            for (rgb in listOf(0, 0xffffff, 0x777777, 0xff0066, 0x123456)) {
                val appearance = ChatAppearance(amoled = true, accentRgb = rgb, incomingRgb = rgb, outgoingRgb = rgb)
                val customized = applyAppearance(scheme, dark, appearance)
                val bubbles = applyBubbleAppearance(messageBubbleColors(customized, dark), appearance)
                assertPairContrast(customized.primary, customized.onPrimary, "custom accent")
                assertPairContrast(customized.primaryContainer, customized.onPrimaryContainer, "custom accent container")
                assertPairContrast(customized.primary, customized.surface, "accent on surface")
                assertPairContrast(bubbles.incoming, bubbles.onIncoming, "custom incoming")
                assertPairContrast(bubbles.outgoing, bubbles.onOutgoing, "custom outgoing")
                assertEquals(if (dark) Color.Black else scheme.surface, customized.surface)
                assertEquals(scheme.error, customized.error)
            }
        }
    }
    @Test
    fun customizedAccentMeetsContrastAcrossNeutralAndInverseRoles() {
        for ((scheme, dark) in listOf(LightColorScheme to false, DarkColorScheme to true)) {
            for (amoled in listOf(false, true)) {
                for (rgb in listOf(0, 0xffffff, 0x919191, 0x606060, 0xff0066, 0x123456, 0x0056d2)) {
                    val result = applyAppearance(scheme, dark, ChatAppearance(amoled = amoled, accentRgb = rgb))
                    val surfaces = listOf(result.background, result.surface, result.surfaceDim,
                        result.surfaceBright, result.surfaceVariant, result.surfaceContainerLowest,
                        result.surfaceContainerLow, result.surfaceContainer, result.surfaceContainerHigh,
                        result.surfaceContainerHighest)
                    surfaces.forEach { assertPairContrast(it, result.primary, "primary on neutral surface") }
                    assertPairContrast(result.inverseSurface, result.inversePrimary, "inverse accent")
                    assertPairContrast(result.primary, result.onPrimary, "primary fill")
                    assertEquals(Color(0xff000000L or rgb.toLong()), result.primaryContainer)
                    assertPairContrast(result.primaryContainer, result.onPrimaryContainer, "exact accent fill")
                    assertEquals(scheme.error, result.error)
                    assertEquals(scheme.onError, result.onError)
                    assertEquals(scheme.secondary, result.secondary)
                    assertEquals(scheme.tertiary, result.tertiary)
                }
            }
        }
    }

    @Test
    fun amoledSurfacesAreNeutralIncludingBrightAndVariant() {
        val base = DarkColorScheme.copy(surfaceBright = Color(0xff884466),
            surfaceVariant = Color(0xff315567), onSurface = Color(0xff333333),
            onSurfaceVariant = Color(0xff555555), primary = Color(0xff171717))
        val result = applyAppearance(base, true, ChatAppearance(amoled = true))
        assertEquals(Color.Black, result.surface)
        assertEquals(Color.Black, result.background)
        assertEquals(Color.Black, result.surfaceDim)
        assertEquals(Color.Black, result.surfaceTint)
        assertEquals(Color.Black, result.surfaceContainerLowest)
        assertEquals(Color(0xff303030), result.surfaceBright)
        assertEquals(Color(0xff262626), result.surfaceVariant)
        assertOrdered(result, listOf(result.surfaceContainerLowest, result.surfaceContainerLow,
            result.surfaceContainer, result.surfaceContainerHigh, result.surfaceContainerHighest,
            result.surfaceBright), ascending = true)
        for (surface in listOf(result.surface, result.surfaceVariant, result.surfaceBright, result.surfaceContainerHighest)) {
            assertPairContrast(surface, result.onSurface, "AMOLED foreground")
            assertPairContrast(surface, result.onSurfaceVariant, "AMOLED supporting foreground")
            assertPairContrast(surface, result.primary, "AMOLED primary")
        }
        assertPairContrast(result.primary, result.onPrimary, "AMOLED primary fill")
        assertEquals(base.inverseSurface, result.inverseSurface)
        assertEquals(base.inversePrimary, result.inversePrimary)
        assertEquals(base, applyAppearance(base, false, ChatAppearance(amoled = true)))
        org.junit.Assert.assertSame(base, applyAppearance(base, true, ChatAppearance()))
    }

}
