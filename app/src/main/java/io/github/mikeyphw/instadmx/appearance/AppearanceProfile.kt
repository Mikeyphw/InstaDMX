package io.github.mikeyphw.instadmx.appearance

import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.ThemeMode
import kotlin.math.pow

enum class ChatWallpaper { Default, Accent, Ocean, Forest }
enum class MessageDensity(val joinedDp: Int, val separatedDp: Int) {
    Compact(1, 5), Standard(2, 10), Spacious(4, 16)
}

enum class InboxDensity(val minHeightDp: Int, val verticalPaddingDp: Int, val avatarDp: Int, val gapDp: Int) {
    Compact(56, 8, 36, 12), Standard(76, 12, 48, 16), Spacious(96, 16, 56, 20)
}

data class InboxAppearance(
    val density: InboxDensity = InboxDensity.Standard,
    val avatars: Boolean = true,
    val previews: Boolean = true,
    val timestamps: Boolean = true,
    val filterBar: Boolean = false,
)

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
    val inbox: InboxAppearance = InboxAppearance(),
) {
    init {
        require(listOf(accentRgb, outgoingRgb, incomingRgb).all { it == null || it in 0..0xffffff })
        require(bubbleRadius in 0..32 && fontPercent in 85..150)
    }
}

/** Shared transcript/preview geometry; retain upstream text and attachment insets. */
internal data class BubblePadding(val horizontalDp: Int, val topDp: Int, val bottomDp: Int, val quoteDp: Int)

internal fun appearanceBubblePadding(attachmentOrEmoji: Boolean, edited: Boolean): BubblePadding =
    if (attachmentOrEmoji) BubblePadding(4, 4, 4, 4)
    else BubblePadding(14, 9, if (edited) 14 else 9, 9)

internal fun appearanceAttachmentCorner(radius: Int): Int {
    require(radius in 0..32)
    return (radius - appearanceBubblePadding(true, false).horizontalDp).coerceAtLeast(0)
}

/** Keep the upstream 16 dp quote radius at the default 24 dp bubble radius. */
internal fun appearanceQuoteCorner(radius: Int): Int {
    require(radius in 0..32)
    return (radius - 8).coerceAtLeast(0)
}

/** A single pointer gesture; cancellation and release always discard this state. */
internal data class SwipeReplyDrag(val active: Boolean = false, val offsetPx: Float = 0f) {
    fun start() = SwipeReplyDrag(active = true)
    fun move(deltaPx: Float, maxPx: Float): SwipeReplyDrag =
        if (!active || !deltaPx.isFinite()) this else copy(offsetPx = (offsetPx + deltaPx).coerceIn(0f, maxPx))
    fun armed(thresholdPx: Float): Boolean = active && offsetPx >= thresholdPx
    fun shouldReply(thresholdPx: Float, enabled: Boolean): Boolean = enabled && armed(thresholdPx)
    fun reset() = SwipeReplyDrag()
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

// WCAG contrast is evaluated in opaque, quantized sRGB: these are the
// colors actually stored in profiles and passed to the Material scheme.
private val srgbLinear = DoubleArray(256) { channel ->
    val s = channel / 255.0
    if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
}

private fun appearanceLuminance(rgb: Int): Double {
    require(rgb in 0..0xffffff)
    return 0.2126 * srgbLinear[rgb shr 16 and 255] +
        0.7152 * srgbLinear[rgb shr 8 and 255] + 0.0722 * srgbLinear[rgb and 255]
}

private fun luminanceContrast(a: Double, b: Double): Double =
    (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

internal fun appearanceContrastRatio(a: Int, b: Int): Double =
    luminanceContrast(appearanceLuminance(a), appearanceLuminance(b))

/** Choose the more legible of opaque black/white (WCAG relative luminance). */
fun appearanceUsesBlackText(rgb: Int): Boolean =
    appearanceContrastRatio(rgb, 0) >= appearanceContrastRatio(rgb, 0xffffff)

/**
 * Keep the requested tone if it is readable on every supplied surface. Otherwise
 * move it toward black or white by the smallest quantized step that meets 4.5:1.
 * For incompatible input surfaces (e.g. equal black and mid-gray requirements
 * with no common valid tone), return the best worst-case candidate, not a false
 * guarantee. Real light/dark surface families have a common readable tone.
 */
internal fun appearanceReadableRgb(preferred: Int, backgrounds: List<Int>): Int {
    require(preferred in 0..0xffffff && backgrounds.isNotEmpty())
    val levels = backgrounds.map(::appearanceLuminance)
    fun score(rgb: Int): Double {
        val luminance = appearanceLuminance(rgb)
        return levels.minOf { luminanceContrast(luminance, it) }
    }
    var best = preferred
    var bestScore = score(best)
    if (bestScore >= 4.5) return best
    fun mix(endpoint: Int, step: Int): Int {
        fun channel(shift: Int): Int =
            (((preferred shr shift and 255) * (255 - step) + endpoint * step + 127) / 255)
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
    for (step in 1..255) {
        val darker = mix(0, step)
        val lighter = mix(255, step)
        val darkScore = score(darker)
        val lightScore = score(lighter)
        val candidate = if (darkScore >= lightScore) darker else lighter
        val contrast = maxOf(darkScore, lightScore)
        if (contrast >= 4.5) return candidate
        if (contrast > bestScore) {
            best = candidate
            bestScore = contrast
        }
    }
    return best
}

/** True-black base with ordered, neutral elevation and variant surfaces. */
internal object AmoledSurfaceRgb {
    const val base = 0x000000
    const val low = 0x080808
    const val container = 0x101010
    const val high = 0x1a1a1a
    const val highest = 0x262626
    const val bright = 0x303030
    const val variant = 0x262626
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
        listOf(if (inbox == InboxAppearance()) "instadmx-appearance-v2" else "instadmx-appearance-v3", themeMode.storedValue, dynamicColor.toString(),
            amoled.toString(), accentRgb?.let(::appearanceRgbText) ?: "-",
            outgoingRgb?.let(::appearanceRgbText) ?: "-", incomingRgb?.let(::appearanceRgbText) ?: "-",
            wallpaper.name, bubbleRadius.toString(), fontPercent.toString(), density.name,
            swipeReply.toString(), doubleTapReaction.toString()).let { fields ->
            if (inbox == InboxAppearance()) fields else fields + listOf(inbox.density.name,
                inbox.avatars.toString(), inbox.previews.toString(), inbox.timestamps.toString(), inbox.filterBar.toString())
        }.plus("").joinToString("\n")
    }

    companion object {
        const val MAX_BYTES = 256

        fun decode(raw: String): AppearanceProfile? {
            if (raw.length > MAX_BYTES || raw.any { it.code > 127 }) return null
            val lines = raw.split('\n')
            if (lines.size !in setOf(4, 14, 19) || lines.last().isNotEmpty()) return null
            val mode = ThemeMode.entries.firstOrNull { it.storedValue == lines[1] } ?: return null
            val dynamic = lines[2].toBooleanStrictOrNull() ?: return null
            if (lines[0] == "instadmx-appearance-v1" && lines.size == 4) return AppearanceProfile(mode, dynamic)
            val v3 = lines[0] == "instadmx-appearance-v3" && lines.size == 19
            if (!v3 && (lines[0] != "instadmx-appearance-v2" || lines.size != 14)) return null
            return runCatching {
                fun rgb(index: Int): Int? = if (lines[index] == "-") null else requireNotNull(parseAppearanceRgb(lines[index]))
                AppearanceProfile(mode, dynamic, ChatAppearance(
                    amoled = requireNotNull(lines[3].toBooleanStrictOrNull()),
                    accentRgb = rgb(4), outgoingRgb = rgb(5), incomingRgb = rgb(6),
                    wallpaper = ChatWallpaper.valueOf(lines[7]), bubbleRadius = lines[8].toInt(),
                    fontPercent = lines[9].toInt(), density = MessageDensity.valueOf(lines[10]),
                    swipeReply = requireNotNull(lines[11].toBooleanStrictOrNull()),
                    doubleTapReaction = requireNotNull(lines[12].toBooleanStrictOrNull()),
                    inbox = if (v3) InboxAppearance(
                        density = InboxDensity.valueOf(lines[13]),
                        avatars = requireNotNull(lines[14].toBooleanStrictOrNull()),
                        previews = requireNotNull(lines[15].toBooleanStrictOrNull()),
                        timestamps = requireNotNull(lines[16].toBooleanStrictOrNull()),
                        filterBar = requireNotNull(lines[17].toBooleanStrictOrNull()),
                    ) else InboxAppearance(),
                ))
            }.getOrNull()
        }
    }
}

fun AppSettings.appearanceProfile(): AppearanceProfile = AppearanceProfile(themeMode, dynamicColor, chatAppearance)

fun AppSettings.withAppearanceProfile(profile: AppearanceProfile): AppSettings =
    copy(themeMode = profile.themeMode, dynamicColor = profile.dynamicColor, chatAppearance = profile.chat)
