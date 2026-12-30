package com.goldrift.instadm.ui.chat

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.ui.theme.LightColorScheme
import com.goldrift.instadm.ui.theme.MessageBubbleColors
import com.goldrift.instadm.ui.theme.messageBubbleColors
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

const val DefaultChatThemeID = "3259963564026002"

/** Background image URLs for a theme, as signed CDN links. */
data class ChatThemeAsset(
    val url1024: String = "",
    val url480: String = "",
) {
    val preferredUrl: String get() = url1024.ifBlank { url480 }
}

/** A compact alternate variant attached to a catalog entry. */
data class ChatThemeAlternative(
    val gradientColors: List<String> = emptyList(),
    val iconUrl: String = "",
    val backgroundAsset: ChatThemeAsset? = null,
)

/** One selectable theme from Instagram's chat theme catalog. */
data class ChatThemeOption(
    val id: String,
    val name: String,
    val subtitle: String = "",
    val isDeprecated: Boolean = false,
    val gradientColors: List<String> = emptyList(),
    val iconUrl: String = "",
    val backgroundAsset: ChatThemeAsset? = null,
    val alternativeThemes: List<ChatThemeAlternative> = emptyList(),
) {
    /** Picks the dark preview variant when available; root holds the light preview. */
    fun forColorMode(darkTheme: Boolean): ChatThemeOption {
        if (!darkTheme || alternativeThemes.isEmpty()) return this
        val alt = alternativeThemes.first()
        return copy(
            gradientColors = alt.gradientColors.ifEmpty { gradientColors },
            iconUrl = alt.iconUrl.ifBlank { iconUrl },
            backgroundAsset = alt.backgroundAsset ?: backgroundAsset,
        )
    }
}

/** Filters catalog entries down to unique, active non-default options for the picker. */
fun selectableThemeOptions(options: List<ChatThemeOption>): List<ChatThemeOption> {
    val seen = HashSet<String>(options.size)
    return options.filter { option ->
        option.id.isNotBlank() &&
            !option.isDeprecated &&
            option.id != DefaultChatThemeID &&
            seen.add(option.id)
    }
}

/** Resolved colors and background for a conversation's active theme. */
data class ChatTheme(
    val themeId: String,
    val appColorMode: String = "",
    val fallbackColor: String = "",
    val gradientColors: List<String> = emptyList(),
    val bottomGradientColor: String = "",
    val threadBackgroundColor: String = "",
    val threadBackgroundAsset: ChatThemeAsset? = null,
    val incomingMessageBubbleColor: String = "",
    val inboundMessageTextColor: String = "",
    val outboundMessageTextColor: String = "",
    val secondaryTextColor: String = "",
    val navigationBarColor: String = "",
    val navigationBarIconColor: String = "",
    val navigationBarTitleColor: String = "",
    val navigationBarSubtitleColor: String = "",
    val composerInputBackgroundColor: String = "",
    val composerPlaceholderTextColor: String = "",
    val composerSecondaryButtonColor: String = "",
    val composerSendButtonColors: List<String> = emptyList(),
    val solidComposerBackgroundColor: String = "",
    val solidComposerBorderColor: String = "",
    val emphasisColors: List<String> = emptyList(),
    val emphasizedActionColor: String = "",
    val reactionPillColor: String = "",
    val quotedIncomingMessageBubbleColor: String = "",
    val shouldShowIncomingMessageBubbleBorder: Boolean = false,
    val solidSeparatorColor: String = "",
    val cornerRadius: Int = 0,
    val alternativeThemes: List<ChatTheme> = emptyList(),
) {
    /** Picks the variant matching [darkTheme]; Instagram tags light mode as NORMAL or LIGHT. */
    fun forColorMode(darkTheme: Boolean): ChatTheme {
        if (matchesColorMode(appColorMode, darkTheme)) return this
        return alternativeThemes.firstOrNull { matchesColorMode(it.appColorMode, darkTheme) }
            ?: this
    }
}

private fun matchesColorMode(mode: String, darkTheme: Boolean): Boolean = if (darkTheme) {
    mode.equals("dark", ignoreCase = true)
} else {
    mode.equals("normal", ignoreCase = true) || mode.equals("light", ignoreCase = true)
}

/** Complete resolved color roles for rendering every surface inside a chat screen. */
@Immutable
data class ChatThemePalette(
    val isThemed: Boolean,
    val topBarContainer: Color,
    val topBarTitle: Color,
    val topBarSubtitle: Color,
    val topBarTypingSubtitle: Color,
    val topBarIcon: Color,
    val topBarChipContainer: Color,
    val topBarChipContent: Color,
    val canvasBackground: Color,
    val canvasImageUrl: String?,
    val canvasSecondaryText: Color,
    val canvasTextShadow: Color?,
    val dayPillContainer: Color,
    val dayPillContent: Color,
    val accentOnDayPill: Color,
    val accentOnCanvas: Color,
    val bubbles: MessageBubbleColors,
    val outgoingGradient: List<Color>,
    val incomingBorder: Color?,
    val bubbleCornerRadius: Dp,
    val accentOnIncoming: Color,
    val nestedCardContainer: Color,
    val nestedCardContent: Color,
    val nestedCardSecondary: Color,
    val reactionPill: Color,
    val onReactionPill: Color,
    val reactionPillSelected: Color,
    val onReactionPillSelected: Color,
    val reactionPillBorder: Color?,
    val floatingSurface: Color,
    val onFloatingSurface: Color,
    val accent: Color,
    val onAccent: Color,
    val separator: Color,
    val composerContainer: Color,
    val composerInputContainer: Color,
    val composerInputBorder: Color?,
    val composerInputText: Color,
    val composerPlaceholder: Color,
    val composerSecondaryButton: Color,
    val composerCursor: Color,
    val accentOnComposerInput: Color,
    val composerSendColors: List<Color>,
    val onComposerSend: Color,
)

val LocalChatThemePalette = staticCompositionLocalOf {
    resolveChatThemePalette(
        theme = null,
        scheme = LightColorScheme,
        baseBubbles = messageBubbleColors(LightColorScheme, darkTheme = false),
    )
}

/**
 * Maps an optional [ChatTheme] onto every chat surface, falling back to the
 * Material scheme and verifying contrast whenever Instagram omits a color role.
 */
fun resolveChatThemePalette(
    theme: ChatTheme?,
    scheme: ColorScheme,
    baseBubbles: MessageBubbleColors,
): ChatThemePalette {
    if (theme == null) {
        return ChatThemePalette(
            isThemed = false,
            topBarContainer = scheme.surfaceContainer,
            topBarTitle = scheme.onSurface,
            topBarSubtitle = scheme.onSurfaceVariant,
            topBarTypingSubtitle = scheme.primary,
            topBarIcon = scheme.onSurfaceVariant,
            topBarChipContainer = scheme.secondaryContainer,
            topBarChipContent = scheme.onSecondaryContainer,
            canvasBackground = scheme.surface,
            canvasImageUrl = null,
            canvasSecondaryText = scheme.onSurfaceVariant,
            canvasTextShadow = null,
            dayPillContainer = scheme.surfaceContainerHigh,
            dayPillContent = scheme.onSurfaceVariant,
            accentOnDayPill = scheme.primary,
            accentOnCanvas = scheme.primary,
            bubbles = baseBubbles,
            outgoingGradient = emptyList(),
            incomingBorder = null,
            bubbleCornerRadius = BubbleCornerRadius,
            accentOnIncoming = scheme.primary,
            nestedCardContainer = scheme.surfaceContainerHighest,
            nestedCardContent = scheme.onSurface,
            nestedCardSecondary = scheme.onSurfaceVariant,
            reactionPill = scheme.surfaceContainerHigh,
            onReactionPill = scheme.onSurface,
            reactionPillSelected = scheme.primaryContainer,
            onReactionPillSelected = scheme.onPrimaryContainer,
            reactionPillBorder = null,
            floatingSurface = scheme.surfaceContainerHigh,
            onFloatingSurface = scheme.onSurfaceVariant,
            accent = baseBubbles.accent,
            onAccent = scheme.onPrimary,
            separator = scheme.outlineVariant,
            composerContainer = scheme.surface,
            composerInputContainer = scheme.surfaceContainerHigh,
            composerInputBorder = null,
            composerInputText = scheme.onSurface,
            composerPlaceholder = scheme.onSurfaceVariant,
            composerSecondaryButton = scheme.onSurfaceVariant,
            composerCursor = scheme.primary,
            accentOnComposerInput = scheme.primary,
            composerSendColors = listOf(baseBubbles.composerAccent),
            onComposerSend = baseBubbles.onComposerAccent,
        )
    }

    val fallbackColor = chatThemeColor(theme.fallbackColor)
    val bottomGradient = chatThemeColor(theme.bottomGradientColor)
    val canvasBackground = chatThemeColor(theme.threadBackgroundColor)
        ?: chatThemeColor(theme.solidComposerBackgroundColor)
        ?: chatThemeColor(theme.navigationBarColor)
        ?: scheme.surface
    val canvasImageUrl = theme.threadBackgroundAsset?.preferredUrl?.takeIf { it.isNotBlank() }

    val rawGradient = theme.gradientColors.mapNotNull(::chatThemeColor)
    val outgoingStops = when {
        rawGradient.size >= 2 -> rawGradient
        rawGradient.size == 1 && bottomGradient != null && bottomGradient != rawGradient[0] ->
            listOf(rawGradient[0], bottomGradient)
        rawGradient.size == 1 -> rawGradient
        else -> listOf(
            bottomGradient
                ?: fallbackColor
                ?: chatThemeColor(theme.emphasizedActionColor)
                ?: baseBubbles.outgoing,
        )
    }
    val outgoingSolid = outgoingStops.first()
    val outgoingGradient = if (outgoingStops.size >= 2) outgoingStops else emptyList()
    val onOutgoing = readableColor(
        background = outgoingSolid,
        preferred = chatThemeColor(theme.outboundMessageTextColor),
    )

    val incoming = chatThemeColor(theme.incomingMessageBubbleColor) ?: baseBubbles.incoming
    val onIncoming = readableColor(
        background = incoming,
        preferred = chatThemeColor(theme.inboundMessageTextColor),
    )
    val separator = chatThemeColor(theme.solidSeparatorColor)
        ?: bestContentColor(canvasBackground).copy(alpha = 0.18f)
    val incomingBorder = if (theme.shouldShowIncomingMessageBubbleBorder) {
        chatThemeColor(theme.solidSeparatorColor) ?: onIncoming.copy(alpha = 0.22f)
    } else {
        null
    }

    val accent = chatThemeColor(theme.emphasizedActionColor)
        ?: theme.emphasisColors.firstNotNullOfOrNull(::chatThemeColor)
        ?: outgoingSolid
    val onAccent = bestContentColor(accent)

    val quoteFromThem = chatThemeColor(theme.quotedIncomingMessageBubbleColor)
        ?: shiftSurface(incoming, amount = 0.12f)
    val onQuoteFromThem = readableColor(
        background = quoteFromThem,
        preferred = chatThemeColor(theme.inboundMessageTextColor),
    )
    val quoteFromViewer = onOutgoing.copy(alpha = 0.18f).compositeOver(outgoingSolid)
    val onQuoteFromViewer = readableColor(
        background = quoteFromViewer,
        preferred = onOutgoing,
    )

    val composerSendColors = theme.composerSendButtonColors
        .mapNotNull(::chatThemeColor)
        .takeIf { it.isNotEmpty() }
        ?: chatThemeColor(theme.emphasizedActionColor)?.let(::listOf)
        ?: bottomGradient?.let(::listOf)
        ?: outgoingStops
    val onComposerSend = readableColor(
        background = composerSendColors.first(),
        preferred = chatThemeColor(theme.outboundMessageTextColor),
    )

    val bubbles = MessageBubbleColors(
        outgoing = outgoingSolid,
        onOutgoing = onOutgoing,
        incoming = incoming,
        onIncoming = onIncoming,
        quoteFromViewer = quoteFromViewer,
        onQuoteFromViewer = onQuoteFromViewer,
        quoteFromThem = quoteFromThem,
        onQuoteFromThem = onQuoteFromThem,
        accent = accent,
        composerAccent = composerSendColors.first(),
        onComposerAccent = onComposerSend,
    )

    val topBarContainer = chatThemeColor(theme.navigationBarColor) ?: canvasBackground
    val topBarTitle = readableColor(
        background = topBarContainer,
        preferred = chatThemeColor(theme.navigationBarTitleColor),
    )
    val topBarSubtitle = readableColor(
        background = topBarContainer,
        preferred = chatThemeColor(theme.navigationBarSubtitleColor),
        minContrast = 2.6f,
        fallback = topBarTitle.copy(alpha = 0.72f),
    )
    val topBarTypingSubtitle = readableColor(
        background = topBarContainer,
        preferred = accent,
        minContrast = 3.0f,
        fallback = topBarTitle,
    )
    val topBarIcon = readableColor(
        background = topBarContainer,
        preferred = chatThemeColor(theme.navigationBarIconColor),
        fallback = topBarTitle,
    )

    val canvasSecondaryText = readableColor(
        background = canvasBackground,
        preferred = chatThemeColor(theme.secondaryTextColor),
        fallback = bestContentColor(canvasBackground).copy(alpha = 0.78f),
    )
    val canvasTextShadow = if (canvasImageUrl != null) {
        if (canvasSecondaryText.luminance() > 0.5f) {
            Color.Black.copy(alpha = 0.55f)
        } else {
            Color.White.copy(alpha = 0.65f)
        }
    } else {
        null
    }

    val reactionPill = chatThemeColor(theme.reactionPillColor) ?: incoming
    val onReactionPill = readableColor(
        background = reactionPill,
        preferred = chatThemeColor(theme.inboundMessageTextColor),
    )
    val dayPillContainer = if (canvasImageUrl != null) {
        reactionPill.copy(alpha = 0.88f)
    } else {
        reactionPill
    }
    val dayPillContent = readableColor(
        background = reactionPill,
        preferred = chatThemeColor(theme.secondaryTextColor),
        fallback = onReactionPill,
    )

    val composerContainer = chatThemeColor(theme.solidComposerBackgroundColor) ?: canvasBackground
    val composerInputContainer = chatThemeColor(theme.composerInputBackgroundColor)
        ?: shiftSurface(composerContainer, amount = 0.10f)
    val composerInputText = readableColor(
        background = composerInputContainer,
        preferred = chatThemeColor(theme.inboundMessageTextColor)
            ?: chatThemeColor(theme.navigationBarTitleColor),
    )
    val composerPlaceholder = readableColor(
        background = composerInputContainer,
        preferred = chatThemeColor(theme.composerPlaceholderTextColor),
        minContrast = 2.6f,
        fallback = composerInputText.copy(alpha = 0.65f),
    )
    val composerSecondaryButton = readableColor(
        background = composerInputContainer,
        preferred = chatThemeColor(theme.composerSecondaryButtonColor),
        fallback = composerInputText.copy(alpha = 0.85f),
    )
    val accentOnComposerInput = readableColor(
        background = composerInputContainer,
        preferred = accent,
        minContrast = 3.0f,
        fallback = composerInputText,
    )

    val bubbleRadius = if (theme.cornerRadius > 0) {
        theme.cornerRadius.coerceIn(6, 28).dp
    } else {
        BubbleCornerRadius
    }

    return ChatThemePalette(
        isThemed = true,
        topBarContainer = topBarContainer,
        topBarTitle = topBarTitle,
        topBarSubtitle = topBarSubtitle,
        topBarTypingSubtitle = topBarTypingSubtitle,
        topBarIcon = topBarIcon,
        topBarChipContainer = topBarIcon.copy(alpha = 0.14f).compositeOver(topBarContainer),
        topBarChipContent = topBarTitle,
        canvasBackground = canvasBackground,
        canvasImageUrl = canvasImageUrl,
        canvasSecondaryText = canvasSecondaryText,
        canvasTextShadow = canvasTextShadow,
        dayPillContainer = dayPillContainer,
        dayPillContent = dayPillContent,
        accentOnDayPill = readableColor(
            background = reactionPill,
            preferred = accent,
            minContrast = 3.0f,
            fallback = dayPillContent,
        ),
        accentOnCanvas = readableColor(
            background = canvasBackground,
            preferred = accent,
            minContrast = 3.0f,
            fallback = bestContentColor(canvasBackground),
        ),
        bubbles = bubbles,
        outgoingGradient = outgoingGradient,
        incomingBorder = incomingBorder,
        bubbleCornerRadius = bubbleRadius,
        accentOnIncoming = readableColor(
            background = incoming,
            preferred = accent,
            minContrast = 3.0f,
            fallback = onIncoming,
        ),
        nestedCardContainer = quoteFromThem,
        nestedCardContent = onQuoteFromThem,
        nestedCardSecondary = onQuoteFromThem.copy(alpha = 0.72f),
        reactionPill = reactionPill,
        onReactionPill = onReactionPill,
        reactionPillSelected = accent,
        onReactionPillSelected = onAccent,
        reactionPillBorder = chatThemeColor(theme.solidSeparatorColor)
            ?: canvasBackground.copy(alpha = 0.65f),
        floatingSurface = reactionPill,
        onFloatingSurface = onReactionPill,
        accent = accent,
        onAccent = onAccent,
        separator = separator,
        composerContainer = composerContainer,
        composerInputContainer = composerInputContainer,
        composerInputBorder = chatThemeColor(theme.solidComposerBorderColor),
        composerInputText = composerInputText,
        composerPlaceholder = composerPlaceholder,
        composerSecondaryButton = composerSecondaryButton,
        composerCursor = accentOnComposerInput,
        accentOnComposerInput = accentOnComposerInput,
        composerSendColors = composerSendColors,
        onComposerSend = onComposerSend,
    )
}

private val DarkInk = Color(0xFF141418)

private fun contrastRatio(foreground: Color, background: Color): Float {
    val opaqueBg = if (background.alpha < 1f) background.copy(alpha = 1f) else background
    val resolvedFg = if (foreground.alpha < 1f) foreground.compositeOver(opaqueBg) else foreground
    val l1 = maxOf(resolvedFg.luminance(), opaqueBg.luminance())
    val l2 = minOf(resolvedFg.luminance(), opaqueBg.luminance())
    return (l1 + 0.05f) / (l2 + 0.05f)
}

private fun bestContentColor(background: Color): Color {
    val opaque = if (background.alpha < 1f) background.copy(alpha = 1f) else background
    return if (contrastRatio(Color.White, opaque) >= contrastRatio(DarkInk, opaque)) {
        Color.White
    } else {
        DarkInk
    }
}

private fun readableColor(
    background: Color,
    preferred: Color?,
    minContrast: Float = 2.6f,
    fallback: Color = bestContentColor(background),
): Color {
    if (preferred != null && contrastRatio(preferred, background) >= minContrast) {
        return preferred
    }
    return fallback
}

private fun shiftSurface(base: Color, amount: Float): Color {
    val opaque = if (base.alpha < 1f) base.copy(alpha = 1f) else base
    val tint = if (opaque.luminance() > 0.35f) Color.Black else Color.White
    return tint.copy(alpha = amount).compositeOver(opaque)
}

/** One chat-theme query response: the global catalog plus this chat's theme. */
data class ChatThemeCatalog(
    val threadFbid: String = "",
    val options: List<ChatThemeOption> = emptyList(),
    val activeTheme: ChatTheme? = null,
)

/** Parses a `ChatThemesJSON` response. */
fun parseChatThemeCatalog(json: JSONObject): ChatThemeCatalog {
    val options = json.optJSONArray("themes").mapObjects(::parseThemeOption)
    return ChatThemeCatalog(
        threadFbid = json.optString("thread_fbid").trim(),
        options = options,
        activeTheme = json.optJSONObject("theme_data")?.let(::parseChatTheme),
    )
}

/** Parses a `SetChatThemeJSON`/`ClearChatThemeJSON` response's theme data. */
fun parseChatThemeResponse(json: JSONObject): ChatTheme? =
    json.optJSONObject("theme_data")?.let(::parseChatTheme)

/** Parses the raw theme_data JSON persisted on a thread, or null when unset. */
fun parseStoredChatTheme(raw: String): ChatTheme? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "null") return null
    return runCatching {
        val value = JSONTokener(trimmed).nextValue()
        if (value is JSONObject) parseChatTheme(value) else null
    }.getOrNull()
}

/** Serializes the theme_data object stored on a thread; empty clears it. */
internal fun storedChatThemeJson(theme: ChatTheme?): String =
    if (theme == null) "" else theme.toJson().toString()

private fun parseThemeOption(json: JSONObject): ChatThemeOption = ChatThemeOption(
    id = json.optString("id").trim(),
    name = json.optString("name").trim(),
    subtitle = json.optString("subtitle").trim(),
    isDeprecated = json.optBoolean("is_deprecated", false),
    gradientColors = json.optJSONArray("gradient_colors").stringList(),
    iconUrl = json.optString("icon_url").trim(),
    backgroundAsset = json.optJSONObject("background_asset")?.let(::parseThemeAsset),
    alternativeThemes = json.optJSONArray("alternative_themes").mapObjects { alt ->
        ChatThemeAlternative(
            gradientColors = alt.optJSONArray("gradient_colors").stringList(),
            iconUrl = alt.optString("icon_url").trim(),
            backgroundAsset = alt.optJSONObject("background_asset")?.let(::parseThemeAsset),
        )
    },
)

private fun parseThemeAsset(json: JSONObject): ChatThemeAsset = ChatThemeAsset(
    url1024 = json.optString("url_1024").trim(),
    url480 = json.optString("url_480").trim(),
)

private fun parseChatTheme(json: JSONObject): ChatTheme = ChatTheme(
    themeId = json.optString("theme_id").trim(),
    appColorMode = json.optString("app_color_mode").trim(),
    fallbackColor = json.optString("fallback_color").trim(),
    gradientColors = json.optJSONArray("gradient_colors").stringList(),
    bottomGradientColor = json.optString("bottom_gradient_color").trim(),
    threadBackgroundColor = json.optString("thread_background_color").trim(),
    threadBackgroundAsset = json.optJSONObject("thread_background_asset")?.let(::parseThemeAsset),
    incomingMessageBubbleColor = json.optString("incoming_message_bubble_color").trim(),
    inboundMessageTextColor = json.optString("inbound_message_text_color").trim(),
    outboundMessageTextColor = json.optString("outbound_message_text_color").trim(),
    secondaryTextColor = json.optString("secondary_text_color").trim(),
    navigationBarColor = json.optString("navigation_bar_color").trim(),
    navigationBarIconColor = json.optString("navigation_bar_icon_color").trim(),
    navigationBarTitleColor = json.optString("navigation_bar_title_color").trim(),
    navigationBarSubtitleColor = json.optString("navigation_bar_subtitle_color").trim(),
    composerInputBackgroundColor = json.optString("composer_input_background_color").trim(),
    composerPlaceholderTextColor = json.optString("composer_placeholder_text_color").trim(),
    composerSecondaryButtonColor = json.optString("composer_secondary_button_color").trim(),
    composerSendButtonColors = json.optJSONArray("composer_send_button_colors").stringList(),
    solidComposerBackgroundColor = json.optString("solid_composer_background_color").trim(),
    solidComposerBorderColor = json.optString("solid_composer_border_color").trim(),
    emphasisColors = json.optJSONArray("emphasis_colors").stringList(),
    emphasizedActionColor = json.optString("emphasized_action_color").trim(),
    reactionPillColor = json.optString("reaction_pill_color").trim(),
    quotedIncomingMessageBubbleColor = json.optString("quoted_incoming_message_bubble_color").trim(),
    shouldShowIncomingMessageBubbleBorder = json.optBoolean(
        "should_show_incoming_message_bubble_border",
        false,
    ),
    solidSeparatorColor = json.optString("solid_separator_color").trim(),
    cornerRadius = json.optInt("corner_radius", 0),
    alternativeThemes = json.optJSONArray("alternative_themes").mapObjects(::parseChatTheme),
)

private fun ChatTheme.toJson(): JSONObject = JSONObject().apply {
    put("theme_id", themeId)
    put("app_color_mode", appColorMode)
    put("fallback_color", fallbackColor)
    put("gradient_colors", JSONArray(gradientColors))
    put("bottom_gradient_color", bottomGradientColor)
    put("thread_background_color", threadBackgroundColor)
    threadBackgroundAsset?.let { asset ->
        put(
            "thread_background_asset",
            JSONObject().put("url_1024", asset.url1024).put("url_480", asset.url480),
        )
    }
    put("incoming_message_bubble_color", incomingMessageBubbleColor)
    put("inbound_message_text_color", inboundMessageTextColor)
    put("outbound_message_text_color", outboundMessageTextColor)
    put("secondary_text_color", secondaryTextColor)
    put("navigation_bar_color", navigationBarColor)
    put("navigation_bar_icon_color", navigationBarIconColor)
    put("navigation_bar_title_color", navigationBarTitleColor)
    put("navigation_bar_subtitle_color", navigationBarSubtitleColor)
    put("composer_input_background_color", composerInputBackgroundColor)
    put("composer_placeholder_text_color", composerPlaceholderTextColor)
    put("composer_secondary_button_color", composerSecondaryButtonColor)
    put("composer_send_button_colors", JSONArray(composerSendButtonColors))
    put("solid_composer_background_color", solidComposerBackgroundColor)
    put("solid_composer_border_color", solidComposerBorderColor)
    put("emphasis_colors", JSONArray(emphasisColors))
    put("emphasized_action_color", emphasizedActionColor)
    put("reaction_pill_color", reactionPillColor)
    put("quoted_incoming_message_bubble_color", quotedIncomingMessageBubbleColor)
    put(
        "should_show_incoming_message_bubble_border",
        shouldShowIncomingMessageBubbleBorder,
    )
    put("solid_separator_color", solidSeparatorColor)
    put("corner_radius", cornerRadius)
    put("alternative_themes", JSONArray(alternativeThemes.map { it.toJson() }))
}

/** Parses Instagram's `AARRGGBB` or `RRGGBB` theme colors. */
fun chatThemeColor(raw: String): Color? {
    val cleaned = raw.trim().removePrefix("#")
    if (cleaned.isEmpty()) return null
    val value = cleaned.toLongOrNull(16) ?: return null
    return when (cleaned.length) {
        6 -> Color(0xFF000000L or value)
        8 -> Color(value and 0xFFFFFFFFL)
        else -> null
    }
}

private fun JSONArray?.stringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { index ->
        if (isNull(index)) return@mapNotNull null
        optString(index).trim().takeIf { it.isNotEmpty() }
    }
}

private fun <T> JSONArray?.mapObjects(transform: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { index -> optJSONObject(index)?.let(transform) }
}
