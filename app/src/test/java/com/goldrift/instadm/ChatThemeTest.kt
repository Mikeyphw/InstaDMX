package com.goldrift.instadm

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeMessage
import com.goldrift.instadm.ui.chat.ChatTheme
import com.goldrift.instadm.ui.chat.ChatThemeAlternative
import com.goldrift.instadm.ui.chat.ChatThemeAsset
import com.goldrift.instadm.ui.chat.ChatThemeOption
import com.goldrift.instadm.ui.chat.DefaultChatThemeID
import com.goldrift.instadm.ui.chat.chatThemeColor
import com.goldrift.instadm.ui.chat.parseChatThemeCatalog
import com.goldrift.instadm.ui.chat.parseChatThemeResponse
import com.goldrift.instadm.ui.chat.parseStoredChatTheme
import com.goldrift.instadm.ui.chat.effectiveBubbleRadius
import com.goldrift.instadm.ui.chat.resolveChatThemePalette
import com.goldrift.instadm.ui.chat.selectableThemeOptions
import com.goldrift.instadm.ui.theme.DarkColorScheme
import com.goldrift.instadm.ui.theme.LightColorScheme
import com.goldrift.instadm.ui.theme.messageBubbleColors
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatThemeTest {
    @Test
    fun parsesCatalogAndActiveTheme() {
        val catalog = parseChatThemeCatalog(
            JSONObject(
                """
                {
                  "thread_fbid": "1120343610962924",
                  "themes": [
                    {
                      "id": "2611746739279802",
                      "name": "Glow Pup",
                      "subtitle": "A bright companion",
                      "gradient_colors": ["FF6D5BFF", "FFFFB347"],
                      "icon_url": "https://example.test/icon.png",
                      "background_asset": {"url_1024": "https://example.test/bg.jpg"},
                      "alternative_themes": [
                        {
                          "gradient_colors": ["FF202040"],
                          "background_asset": {"url_480": "https://example.test/dark.jpg"}
                        }
                      ]
                    }
                  ],
                  "theme_data": {
                    "theme_id": "2611746739279802",
                    "app_color_mode": "light",
                    "fallback_color": "FF2000B3",
                    "incoming_message_bubble_color": "FFF5F5F5",
                    "outbound_message_text_color": "FFFFFFFF",
                    "thread_background_asset": {"url_1024": "https://example.test/chat.jpg"},
                    "corner_radius": 18
                  }
                }
                """.trimIndent(),
            ),
        )

        assertEquals("1120343610962924", catalog.threadFbid)
        assertEquals(1, catalog.options.size)
        val option = catalog.options.single()
        assertEquals("Glow Pup", option.name)
        assertEquals(listOf("FF6D5BFF", "FFFFB347"), option.gradientColors)
        assertEquals("https://example.test/bg.jpg", option.backgroundAsset?.preferredUrl)
        assertEquals("https://example.test/dark.jpg", option.alternativeThemes.single().backgroundAsset?.preferredUrl)

        val theme = catalog.activeTheme!!
        assertEquals("2611746739279802", theme.themeId)
        assertEquals("FFF5F5F5", theme.incomingMessageBubbleColor)
        assertEquals("FFFFFFFF", theme.outboundMessageTextColor)
        assertEquals("https://example.test/chat.jpg", theme.threadBackgroundAsset?.preferredUrl)
        assertEquals(18, theme.cornerRadius)
    }

    @Test
    fun parseResponseReturnsNullThemeWhenCleared() {
        val cleared = parseChatThemeResponse(
            JSONObject("""{"thread_fbid":"1120343610962924","theme_data":null}"""),
        )
        assertEquals(null, cleared)
    }

    @Test
    fun parseResponseReturnsThemeDataAfterSet() {
        val theme = parseChatThemeResponse(
            JSONObject(
                """{"thread_fbid":"1120343610962924","theme_data":{"theme_id":"2611746739279802","gradient_colors":["FF111111"]}}""",
            ),
        )!!
        assertEquals("2611746739279802", theme.themeId)
        assertEquals(listOf("FF111111"), theme.gradientColors)
    }

    @Test
    fun parsesStoredThemeAndTreatsEmptyOrNullAsUnset() {
        assertNull(parseStoredChatTheme(""))
        assertNull(parseStoredChatTheme("null"))
        val stored = parseStoredChatTheme("""{"theme_id":"abc","related":false}""")!!
        assertEquals("abc", stored.themeId)
    }

    @Test
    fun parsesInstagramHexColors() {
        assertEquals(Color(0xFF2000B3), chatThemeColor("FF2000B3"))
        assertEquals(Color(0xFF2000B3), chatThemeColor("#2000B3"))
        assertNull(chatThemeColor(""))
    }

    @Test
    fun selectsNormalAndDarkColorModesFromAlternatives() {
        val light = ChatTheme(
            themeId = "2611746739279802",
            appColorMode = "NORMAL",
            threadBackgroundColor = "FFF2E0F8",
        )
        val dark = ChatTheme(
            themeId = "2611746739279802",
            appColorMode = "DARK",
            threadBackgroundColor = "FF12028F",
        )
        val lightRoot = light.copy(alternativeThemes = listOf(dark))
        val darkRoot = dark.copy(alternativeThemes = listOf(light))

        assertEquals("FFF2E0F8", lightRoot.forColorMode(darkTheme = false).threadBackgroundColor)
        assertEquals("FF12028F", lightRoot.forColorMode(darkTheme = true).threadBackgroundColor)
        assertEquals("FFF2E0F8", darkRoot.forColorMode(darkTheme = false).threadBackgroundColor)
        assertEquals("FF12028F", darkRoot.forColorMode(darkTheme = true).threadBackgroundColor)
    }

    @Test
    fun optionForColorModeUsesAlternativeInDarkMode() {
        val option = ChatThemeOption(
            id = "2611746739279802",
            name = "Glow Pup",
            gradientColors = listOf("FF2000B3"),
            iconUrl = "https://example.test/icon-light.jpg",
            backgroundAsset = ChatThemeAsset(url1024 = "https://example.test/bg-light.jpg"),
            alternativeThemes = listOf(
                ChatThemeAlternative(
                    gradientColors = listOf("FFBEAFFF"),
                    iconUrl = "https://example.test/icon-dark.jpg",
                    backgroundAsset = ChatThemeAsset(url1024 = "https://example.test/bg-dark.jpg"),
                ),
            ),
        )

        val lightOption = option.forColorMode(darkTheme = false)
        assertEquals(listOf("FF2000B3"), lightOption.gradientColors)
        assertEquals("https://example.test/bg-light.jpg", lightOption.backgroundAsset?.preferredUrl)

        val darkOption = option.forColorMode(darkTheme = true)
        assertEquals(listOf("FFBEAFFF"), darkOption.gradientColors)
        assertEquals("https://example.test/icon-dark.jpg", darkOption.iconUrl)
        assertEquals("https://example.test/bg-dark.jpg", darkOption.backgroundAsset?.preferredUrl)
    }

    @Test
    fun filtersDefaultDeprecatedAndDuplicateOptions() {
        val options = listOf(
            ChatThemeOption(id = DefaultChatThemeID, name = "Default"),
            ChatThemeOption(id = "", name = "Blank"),
            ChatThemeOption(id = "old", name = "Old", isDeprecated = true),
            ChatThemeOption(id = "glow", name = "Glow Pup"),
            ChatThemeOption(id = "glow", name = "Glow Pup Duplicate"),
        )

        assertEquals(listOf("glow"), selectableThemeOptions(options).map { it.id })
    }

    @Test
    fun resolvesFullChatPaletteFromInstagramThemeData() {
        val darkThemeData = ChatTheme(
            themeId = "2611746739279802",
            appColorMode = "DARK",
            fallbackColor = "FF15FF00",
            gradientColors = listOf("FFBEAFFF", "FF8A7BFF"),
            threadBackgroundColor = "FF12028F",
            threadBackgroundAsset = ChatThemeAsset(url1024 = "https://example.test/glow-bg-dark.jpg"),
            incomingMessageBubbleColor = "FF1F284A",
            inboundMessageTextColor = "FFFFFFFF",
            outboundMessageTextColor = "FF000000",
            secondaryTextColor = "FFFFFFFF",
            navigationBarColor = "FF01010A",
            navigationBarIconColor = "FFFFFFFF",
            navigationBarTitleColor = "FFFFFFFF",
            navigationBarSubtitleColor = "FF808084",
            composerInputBackgroundColor = "FF2A18CA",
            composerPlaceholderTextColor = "FFBEAFFF",
            composerSecondaryButtonColor = "FFFFFFFF",
            solidComposerBackgroundColor = "FF12028F",
            solidComposerBorderColor = "FF4E3FE0",
            emphasisColors = listOf("FF15FF00"),
            emphasizedActionColor = "FF15FF00",
            reactionPillColor = "FF1F284A",
            quotedIncomingMessageBubbleColor = "FF101425",
            shouldShowIncomingMessageBubbleBorder = true,
            solidSeparatorColor = "47FFFFFF",
            cornerRadius = 18,
        )

        val palette = resolveChatThemePalette(
            theme = darkThemeData,
            scheme = DarkColorScheme,
            baseBubbles = messageBubbleColors(DarkColorScheme, darkTheme = true),
        )

        assertTrue(palette.isThemed)
        // Canvas uses thread_background_color, not outgoing gradient_colors.
        assertEquals(Color(0xFF12028F), palette.canvasBackground)
        assertEquals("https://example.test/glow-bg-dark.jpg", palette.canvasImageUrl)
        // Outgoing bubble uses gradient_colors, not emphasized_action_color.
        assertEquals(listOf(Color(0xFFBEAFFF), Color(0xFF8A7BFF)), palette.outgoingGradient)
        assertEquals(Color(0xFFBEAFFF), palette.bubbles.outgoing)
        assertEquals(Color(0xFF000000), palette.bubbles.onOutgoing)
        // Incoming bubble + optional border + quoted bubble.
        assertEquals(Color(0xFF1F284A), palette.bubbles.incoming)
        assertEquals(Color(0xFFFFFFFF), palette.bubbles.onIncoming)
        assertEquals(Color(0x47FFFFFF), palette.incomingBorder)
        assertEquals(Color(0xFF101425), palette.bubbles.quoteFromThem)
        assertNotEquals(palette.bubbles.outgoing, palette.bubbles.quoteFromViewer)
        assertEquals(18.dp, palette.bubbleCornerRadius)
        assertEquals(18, effectiveBubbleRadius(palette, 7))
        val unthemed = resolveChatThemePalette(null, DarkColorScheme, messageBubbleColors(DarkColorScheme, true))
        assertEquals(7, effectiveBubbleRadius(unthemed, 7))
        // Top bar chrome.
        assertEquals(Color(0xFF01010A), palette.topBarContainer)
        assertEquals(Color(0xFFFFFFFF), palette.topBarTitle)
        assertEquals(Color(0xFF808084), palette.topBarSubtitle)
        assertEquals(Color(0xFFFFFFFF), palette.topBarIcon)
        // Composer tray, input, border, placeholder, buttons, send accent.
        assertEquals(Color(0xFF12028F), palette.composerContainer)
        assertEquals(Color(0xFF2A18CA), palette.composerInputContainer)
        assertEquals(Color(0xFF4E3FE0), palette.composerInputBorder)
        assertEquals(Color(0xFFBEAFFF), palette.composerPlaceholder)
        assertEquals(Color(0xFFFFFFFF), palette.composerSecondaryButton)
        assertEquals(listOf(Color(0xFF15FF00)), palette.composerSendColors)
        assertEquals(Color(0xFF000000), palette.onComposerSend)
        // Reaction pills & secondary canvas text.
        assertEquals(Color(0xFF1F284A), palette.reactionPill)
        assertEquals(Color(0xFFFFFFFF), palette.canvasSecondaryText)
    }

    @Test
    fun unthemedPaletteMatchesMaterialDefaults() {
        val base = messageBubbleColors(LightColorScheme, darkTheme = false)
        val palette = resolveChatThemePalette(
            theme = null,
            scheme = LightColorScheme,
            baseBubbles = base,
        )

        assertFalse(palette.isThemed)
        assertEquals(LightColorScheme.surfaceContainer, palette.topBarContainer)
        assertEquals(LightColorScheme.surface, palette.canvasBackground)
        assertEquals(LightColorScheme.surface, palette.composerContainer)
        assertEquals(LightColorScheme.surfaceContainerHigh, palette.composerInputContainer)
        assertEquals(base, palette.bubbles)
        assertTrue(palette.outgoingGradient.isEmpty())
        assertNull(palette.incomingBorder)
        assertNull(palette.canvasTextShadow)
    }

    @Test
    fun guaranteesReadableTextWhenThemeOmitsContentColors() {
        val sparseDark = ChatTheme(
            themeId = "sparse",
            threadBackgroundColor = "FF0B0E17",
            navigationBarColor = "FF0B0E17",
            composerInputBackgroundColor = "FF1C1F29",
            gradientColors = listOf("FFFFF3C4"),
        )
        val palette = resolveChatThemePalette(
            theme = sparseDark,
            scheme = LightColorScheme,
            baseBubbles = messageBubbleColors(LightColorScheme, darkTheme = false),
        )

        // Light text on dark top bar & dark input; dark text on pale yellow outgoing bubble.
        assertTrue(palette.topBarTitle.luminance() > 0.5f)
        assertTrue(palette.composerInputText.luminance() > 0.5f)
        assertTrue(palette.bubbles.onOutgoing.luminance() < 0.2f)
    }

    @Test
    fun detectsRealtimeEventsThatMayChangeChatTheme() {
        val explicitTheme = RealtimeEvent(type = "thread.theme", threadId = "t1")
        assertTrue(explicitTheme.mayChangeChatTheme)
        assertTrue(explicitTheme.shouldPublishToBus)

        val unknownThemeDelta = RealtimeEvent(
            type = "unknown",
            threadId = "t1",
            rawType = "SlideUQPPUpdateThreadTheme",
        )
        assertTrue(unknownThemeDelta.mayChangeChatTheme)
        assertTrue(unknownThemeDelta.shouldPublishToBus)

        val adminNotice = RealtimeEvent(
            type = "message.admin",
            threadId = "t1",
            message = RealtimeMessage(
                id = "m1",
                text = "Maya changed the theme to Sunset",
                senderName = "Maya",
                isFromViewer = false,
                timestampMs = 1L,
                kind = "admin",
            ),
        )
        assertTrue(adminNotice.mayChangeChatTheme)

        val callNotice = adminNotice.copy(message = adminNotice.message!!.copy(kind = "call"))
        assertFalse(callNotice.mayChangeChatTheme)

        val groupNotice = adminNotice.copy(message = adminNotice.message!!.copy(kind = "admin-group"))
        assertFalse(groupNotice.mayChangeChatTheme)

        val regularMessage = adminNotice.copy(type = "message.new")
        assertFalse(regularMessage.mayChangeChatTheme)

        val unrelatedUnknown = RealtimeEvent(
            type = "unknown",
            threadId = "t1",
            rawType = "SlideUQPPSomethingElse",
        )
        assertFalse(unrelatedUnknown.mayChangeChatTheme)
        assertFalse(unrelatedUnknown.shouldPublishToBus)
    }
}
