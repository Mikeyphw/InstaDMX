package com.goldrift.instadm.ui.theme

import androidx.compose.foundation.background
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import com.goldrift.instadm.data.AmoledSurfaceRgb
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.ChatWallpaper
import com.goldrift.instadm.data.appearanceReadableRgb
import com.goldrift.instadm.data.appearanceUsesBlackText

val LocalChatAppearance = staticCompositionLocalOf { ChatAppearance() }

internal fun rgbColor(rgb: Int): Color = Color(0xff000000L or rgb.toLong())
private fun rgbText(rgb: Int): Color = if (appearanceUsesBlackText(rgb)) Color.Black else Color.White

private fun Color.opaqueRgb(): Int = toArgb() and 0xffffff

private fun ColorScheme.neutralSurfaces(): List<Int> = listOf(
    background, surface, surfaceDim, surfaceBright, surfaceVariant,
    surfaceContainerLowest, surfaceContainerLow, surfaceContainer,
    surfaceContainerHigh, surfaceContainerHighest,
).map { it.opaqueRgb() }.distinct()

private fun readableColor(preferred: Color, backgrounds: List<Int>): Color {
    val rgb = preferred.opaqueRgb()
    val adjusted = appearanceReadableRgb(rgb, backgrounds)
    return if (rgb == adjusted) preferred else rgbColor(adjusted)
}

internal fun applyAppearance(scheme: ColorScheme, dark: Boolean, appearance: ChatAppearance): ColorScheme {
    val amoled = dark && appearance.amoled
    // Preserve the system (including dynamic/high contrast) or fallback scheme
    // byte-for-byte when the user has not requested a scheme customization.
    if (!amoled && appearance.accentRgb == null) return scheme
    var result = scheme
    if (amoled) {
        result = result.copy(
            background = rgbColor(AmoledSurfaceRgb.base), surface = rgbColor(AmoledSurfaceRgb.base),
            surfaceDim = rgbColor(AmoledSurfaceRgb.base), surfaceTint = rgbColor(AmoledSurfaceRgb.base),
            surfaceContainerLowest = rgbColor(AmoledSurfaceRgb.base),
            surfaceContainerLow = rgbColor(AmoledSurfaceRgb.low), surfaceContainer = rgbColor(AmoledSurfaceRgb.container),
            surfaceContainerHigh = rgbColor(AmoledSurfaceRgb.high), surfaceContainerHighest = rgbColor(AmoledSurfaceRgb.highest),
            surfaceBright = rgbColor(AmoledSurfaceRgb.bright), surfaceVariant = rgbColor(AmoledSurfaceRgb.variant),
        )
        val surfaces = result.neutralSurfaces()
        // Preserve existing foreground tones when they still meet contrast on
        // the replacement surfaces (including secondary text on raised cards).
        result = result.copy(
            onBackground = readableColor(result.onBackground, listOf(result.background.opaqueRgb())),
            onSurface = readableColor(result.onSurface, surfaces),
            onSurfaceVariant = readableColor(result.onSurfaceVariant, surfaces),
        )
    }
    val rgb = appearance.accentRgb
    val primary = readableColor(rgb?.let(::rgbColor) ?: result.primary, result.neutralSurfaces())
    val onPrimary = if (rgb != null) rgbText(primary.opaqueRgb()) else
        readableColor(result.onPrimary, listOf(primary.opaqueRgb()))
    result = result.copy(primary = primary, onPrimary = onPrimary)
    if (rgb != null) {
        // The chosen fill is exact; text/action roles adapt to their own
        // backgrounds. Snackbar actions use inversePrimary, not primary.
        result = result.copy(
            primaryContainer = rgbColor(rgb), onPrimaryContainer = rgbText(rgb),
            inversePrimary = readableColor(rgbColor(rgb), listOf(result.inverseSurface.opaqueRgb())),
        )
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
