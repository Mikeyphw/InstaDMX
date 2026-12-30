package com.goldrift.instadm.ui.theme

import io.github.mikeyphw.instadmx.appearance.LocalChatAppearance
import io.github.mikeyphw.instadmx.appearance.applyAppearance
import io.github.mikeyphw.instadmx.appearance.applyBubbleAppearance
import android.os.Build
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Expressive shapes lean into larger, softer corners than the baseline M3 scale.
 * Bubbles and the composer override these with their own asymmetric shapes.
 */
val InstaDMShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
    largeIncreased = RoundedCornerShape(28.dp),
    extraLargeIncreased = RoundedCornerShape(36.dp),
    extraExtraLarge = RoundedCornerShape(44.dp),
)

/** Whether the active [InstaDMTheme] is rendering in dark mode, including in-app overrides. */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * Dynamic color is on by default: on Android 12+ the OS generates the scheme
 * from the user's wallpaper, so the app shares the exact palette every other
 * Material app on the device is using. Previews and screenshots pass
 * `dynamicColor = false` to stay on the seeded fallback.
 */
@Composable
fun InstaDMTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    chatAppearance: ChatAppearance = ChatAppearance(),
    content: @Composable () -> Unit,
) {
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val colorScheme = remember(baseScheme, darkTheme, chatAppearance.amoled, chatAppearance.accentRgb) {
        applyAppearance(baseScheme, darkTheme, chatAppearance)
    }
    val bubbles = remember(colorScheme, darkTheme, chatAppearance.incomingRgb, chatAppearance.outgoingRgb) {
        applyBubbleAppearance(messageBubbleColors(colorScheme, darkTheme), chatAppearance)
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = InstaDMShapes,
        typography = Typography,
    ) {
        CompositionLocalProvider(
            LocalDarkTheme provides darkTheme,
            LocalChatAppearance provides chatAppearance,
            LocalMessageBubbleColors provides bubbles,
            content = content,
        )
    }
}
