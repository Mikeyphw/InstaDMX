package com.goldrift.instadm

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.ChatScreen
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.VoicePlayer
import com.goldrift.instadm.ui.theme.InstaDMTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConversationAppearanceUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun independentGestureTogglesApplyToExistingMessage() {
        val appearance = mutableStateOf(ChatAppearance(swipeReply = false, doubleTapReaction = false))
        var reactions = 0
        val text = "A sufficiently long message to test swipe gestures"
        val conversation = Conversation(
            id = "appearance-thread",
            contact = Contact(id = "appearance-contact", name = "Maya", initials = "M"),
            messages = listOf(ChatMessage(id = "mid.appearance", text = text, sender = MessageSender.Them,
                timestamp = "10:00 AM", timestampMs = 1_700_000_120_000L, kind = "text")),
            messagesLoaded = true,
        )
        compose.setContent {
            InstaDMTheme(dynamicColor = false, chatAppearance = appearance.value) {
                val context = LocalContext.current
                val player = remember { VoicePlayer(context) }
                ChatScreen(conversation = conversation, onBack = {}, onSend = { _, _, _ -> },
                    voicePlayer = player, onReact = { _, _ -> reactions++ })
            }
        }
        val bubble = compose.onNodeWithText(text)
        val cancel = compose.onNodeWithContentDescription("Cancel reply")
        bubble.performTouchInput { doubleClick() }
        bubble.performTouchInput { swipeRight() }
        cancel.assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, reactions); appearance.value = appearance.value.copy(doubleTapReaction = true) }
        bubble.performTouchInput { doubleClick() }
        compose.runOnIdle { assertEquals(1, reactions); appearance.value = appearance.value.copy(swipeReply = true, doubleTapReaction = false) }
        bubble.performTouchInput { doubleClick() }
        compose.runOnIdle { assertEquals(1, reactions) }
        bubble.performTouchInput { swipeRight() }
        cancel.assertExists()
        cancel.performClick()
        compose.runOnIdle { appearance.value = appearance.value.copy(swipeReply = false) }
        bubble.performTouchInput { swipeRight() }
        cancel.assertDoesNotExist()
    }
}
