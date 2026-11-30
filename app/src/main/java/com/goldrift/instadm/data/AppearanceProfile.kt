package com.goldrift.instadm.data

import kotlin.math.pow

enum class ChatWallpaper { Default, Accent, Ocean, Forest }
enum class MessageDensity(val joinedDp: Int, val separatedDp: Int) {
    Compact(1, 5), Standard(2, 10), Spacious(4, 16)
}

/** Opaque RGB colors only. Bounded preferences remain safe to import from untrusted documents. */
data class ChatAppearance(
    val amoled: Boolean = false,
    val accentRgb: Int? = null,
    val outgoingRgb: Int? = null,
    val incomingRgb: Int? = null,
    val wallpaper: ChatWallpaper = ChatWallpaper.Default,
    val bubbleRadius: Int = 24,
    val fontPercent: Int = 100,
    val density: MessageDensity = MessageDensity.Standard,
    val swipeReply: Boolean = true,
    val doubleTapReaction: Boolean = true,
) {
    init {
        require(listOf(accentRgb, outgoingRgb, incomingRgb).all { it == null || it in 0..0xffffff })
        require(bubbleRadius in 0..32 && fontPercent in 85..150)
    }
}

data class BubbleCorners(val topStart: Int, val topEnd: Int, val bottomEnd: Int, val bottomStart: Int)

/** Preserve the upstream grouped-bubble topology even at square corners. */
fun appearanceBubbleCorners(radius: Int, mine: Boolean, joinsAbove: Boolean, joinsBelow: Boolean): BubbleCorners {
    require(radius in 0..32)
    val inner = minOf(radius, 6)
    return BubbleCorners(
        if (!mine && joinsAbove) inner else radius,
        if (mine && joinsAbove) inner else radius,
        if (mine && joinsBelow) inner else radius,
        if (!mine && joinsBelow) inner else radius,
    )
}

fun parseAppearanceRgb(text: String): Int? =
    text.removePrefix("#").takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.toInt(16)

fun appearanceRgbText(rgb: Int): String = "#" + rgb.toString(16).uppercase().padStart(6, '0')

/** Choose the more legible of opaque black/white (WCAG relative luminance). */
fun appearanceUsesBlackText(rgb: Int): Boolean {
    fun linear(channel: Int): Double {
        val s = channel / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
    val luminance = 0.2126 * linear(rgb shr 16 and 255) +
        0.7152 * linear(rgb shr 8 and 255) + 0.0722 * linear(rgb and 255)
    return (luminance + 0.05) / 0.05 >= 1.05 / (luminance + 0.05)
}

/** Versioned, appearance-only settings. Never exports account or privacy data. */
data class AppearanceProfile(
    val themeMode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val chat: ChatAppearance = ChatAppearance(),
) {
    fun encode(): String = if (chat == ChatAppearance()) {
        "instadmx-appearance-v1\n${themeMode.storedValue}\n$dynamicColor\n"
    } else with(chat) {
        listOf("instadmx-appearance-v2", themeMode.storedValue, dynamicColor.toString(),
            amoled.toString(), accentRgb?.let(::appearanceRgbText) ?: "-",
            outgoingRgb?.let(::appearanceRgbText) ?: "-", incomingRgb?.let(::appearanceRgbText) ?: "-",
            wallpaper.name, bubbleRadius.toString(), fontPercent.toString(), density.name,
            swipeReply.toString(), doubleTapReaction.toString(), "").joinToString("\n")
    }

    companion object {
        const val MAX_BYTES = 256

        fun decode(raw: String): AppearanceProfile? {
            if (raw.length > MAX_BYTES) return null
            val lines = raw.split('\n')
            if (lines.size !in setOf(4, 14) || lines.last().isNotEmpty()) return null
            val mode = ThemeMode.entries.firstOrNull { it.storedValue == lines[1] } ?: return null
            val dynamic = lines[2].toBooleanStrictOrNull() ?: return null
            if (lines[0] == "instadmx-appearance-v1" && lines.size == 4) return AppearanceProfile(mode, dynamic)
            if (lines[0] != "instadmx-appearance-v2" || lines.size != 14) return null
            return runCatching {
                fun rgb(index: Int): Int? = if (lines[index] == "-") null else requireNotNull(parseAppearanceRgb(lines[index]))
                AppearanceProfile(mode, dynamic, ChatAppearance(
                    amoled = requireNotNull(lines[3].toBooleanStrictOrNull()),
                    accentRgb = rgb(4), outgoingRgb = rgb(5), incomingRgb = rgb(6),
                    wallpaper = ChatWallpaper.valueOf(lines[7]), bubbleRadius = lines[8].toInt(),
                    fontPercent = lines[9].toInt(), density = MessageDensity.valueOf(lines[10]),
                    swipeReply = requireNotNull(lines[11].toBooleanStrictOrNull()),
                    doubleTapReaction = requireNotNull(lines[12].toBooleanStrictOrNull()),
                ))
            }.getOrNull()
        }
    }
}

fun AppSettings.appearanceProfile(): AppearanceProfile = AppearanceProfile(themeMode, dynamicColor, chatAppearance)

fun AppSettings.withAppearanceProfile(profile: AppearanceProfile): AppSettings =
    copy(themeMode = profile.themeMode, dynamicColor = profile.dynamicColor, chatAppearance = profile.chat)
