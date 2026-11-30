package com.goldrift.instadm.ui.theme

import androidx.compose.foundation.background
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.ChatWallpaper
import com.goldrift.instadm.data.appearanceUsesBlackText

val LocalChatAppearance = staticCompositionLocalOf { ChatAppearance() }

internal fun rgbColor(rgb: Int): Color = Color(0xff000000L or rgb.toLong())
private fun rgbText(rgb: Int): Color = if (appearanceUsesBlackText(rgb)) Color.Black else Color.White

internal fun applyAppearance(scheme: ColorScheme, dark: Boolean, appearance: ChatAppearance): ColorScheme {
    var result = scheme
    if (dark && appearance.amoled) {
        result = result.copy(
            background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
            surfaceTint = Color.Black, surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xff080808), surfaceContainer = Color(0xff101010),
            surfaceContainerHigh = Color(0xff1a1a1a), surfaceContainerHighest = Color(0xff262626),
        )
    }
    appearance.accentRgb?.let { rgb ->
        val accent = rgbColor(rgb)
        val contrast = rgbText(rgb)
        // A primary role is also used as text on neutral surfaces. Keep the
        // exact chosen fill in the container role, but move the primary tone
        // toward the neutral foreground until text is readable on both surfaces.
        fun ratio(a: Color, b: Color): Float =
            (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        val primary = (0..20).map { lerp(accent, result.onSurface, it / 20f) }
            .firstOrNull { ratio(it, result.surface) >= 4.5f && ratio(it, result.surfaceContainerHigh) >= 4.5f }
            ?: result.onSurface
        val onPrimary = if (ratio(primary, Color.Black) >= ratio(primary, Color.White)) Color.Black else Color.White
        result = result.copy(primary = primary, onPrimary = onPrimary,
            primaryContainer = accent, onPrimaryContainer = contrast)
    }
    return result
}

internal fun applyBubbleAppearance(colors: MessageBubbleColors, appearance: ChatAppearance): MessageBubbleColors {
    var result = colors
    appearance.outgoingRgb?.let { rgb ->
        result = result.copy(outgoing = rgbColor(rgb), onOutgoing = rgbText(rgb))
    }
    appearance.incomingRgb?.let { rgb ->
        result = result.copy(incoming = rgbColor(rgb), onIncoming = rgbText(rgb))
    }
    return result
}

internal fun Modifier.chatWallpaper(scheme: ColorScheme, appearance: ChatAppearance): Modifier {
    val tint = when (appearance.wallpaper) {
        ChatWallpaper.Default -> return this
        ChatWallpaper.Accent -> scheme.primary
        ChatWallpaper.Ocean -> Color(0xff087ca7)
        ChatWallpaper.Forest -> Color(0xff23864b)
    }
    return background(Brush.verticalGradient(listOf(
        lerp(scheme.surface, tint, 0.07f), lerp(scheme.surface, tint, 0.15f),
        lerp(scheme.surface, tint, 0.04f),
    )))
}

internal fun TextStyle.withChatFont(appearance: ChatAppearance): TextStyle {
    val scale = appearance.fontPercent / 100f
    return copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
}
