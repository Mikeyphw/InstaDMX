package com.goldrift.instadm.demo.screenshots

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.MainActivity
import com.goldrift.instadm.demo.DemoApplication
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DemoScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val device = ScreenshotSession.device()
    private val session = ScreenshotSession(compose, device)

    @Before
    fun setUp() {
        session.reset()
    }

    @Test
    fun captureLightScreens() {
        session.awaitDescription("Open chat with Maya Chen")
        session.capture("01-inbox-light")

        session.tapConversation("Maya Chen")
        session.awaitText("8pm?")
        session.awaitText("Maya pinned a message.")
        session.capture("02-chat-light")

        // The header opens the profile sheet; its avatar opens the photo viewer.
        // The nickname also labels the note quote below, so tap the header by its click label.
        session.tapOnClickLabel("Open profile")
        session.awaitText("@maya.chen")
        Thread.sleep(500)
        session.capture("21-profile-light")
        session.nodeWithDescription("Profile photo").performClick()
        session.awaitDescription("Close image")
        Thread.sleep(700)
        session.capture("22-avatar-viewer-light")
        session.nodeWithDescription("Close image").performClick()
        compose.waitForIdle()
        session.back()
        session.awaitText("8pm?")

        session.scrollTranscriptToMessage("demo_maya_7")
        compose.onAllNodesWithContentDescription("Open media")[0].performClick()
        session.revealMediaControls()
        session.awaitDescription("Close")
        Thread.sleep(700)
        session.capture("03-media-viewer-light")
        compose.onNodeWithContentDescription("Close").performClick()

        session.scrollTranscriptToMessage("demo_maya_9")
        longPress("8pm?")
        session.capture("04-actions-light")
        session.back()

        session.nodeWithDescription("Pinned messages").performClick()
        session.awaitText("Pinned messages")
        Thread.sleep(400)
        session.capture("17-pinned-messages-light")
        session.back()

        session.scrollTranscriptToMessage("demo_maya_4")
        session.tap("Edited")
        session.awaitText("Edit history")
        Thread.sleep(400)
        session.capture("18-edit-history-light")
        session.back()
        session.scrollTranscriptToMessage("demo_maya_9")

        compose.onAllNodesWithContentDescription("Play voice message")[0].performClick()
        Thread.sleep(700)
        session.capture("05-voice-light")
        if (compose.onAllNodesWithContentDescription("Pause voice message")
                .fetchSemanticsNodes().isNotEmpty()
        ) {
            compose.onNodeWithContentDescription("Pause voice message").performClick()
        }

        compose.onNode(hasSetTextAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("see you at 8")
        compose.onNodeWithContentDescription("Send message").performClick()
        session.awaitText("perfect — see you at 8!")
        hideKeyboardAndReturnToChat()
        session.capture("06-echo-light")
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext
            .applicationContext as DemoApplication
        // A paused note would float its player bar over every later capture.
        runBlocking { app.voicePlayer.stop() }

        longPress("see you at 8")
        session.tap("Edit")
        session.awaitText("Edit message")
        hideKeyboardAndReturnToChat()
        session.capture("07-edit-light")
        session.nodeWithDescription("Cancel edit").performClick()
        session.awaitGone("Edit message")

        longPress("see you at 8")
        session.tap("Unsend")
        session.capture("08-unsend-light")
        session.tap("Cancel")
        session.awaitGone("Unsend message?")

        session.tapBack()
        session.awaitText("Sofia Rossi")
        session.tap("Sofia Rossi")
        session.awaitText("design notes for the launch")
        session.capture("09-link-and-voice-light")

        session.tapBack()
        session.awaitText("Design crew")
        session.tap("Design crew")
        session.awaitText("the new palette is 🔥")
        session.awaitText("Maya added Sofia to the group.")
        session.awaitText("Dev started a video call.")
        Thread.sleep(800)
        session.capture("10-group-light")

        session.tap("Design crew")
        session.awaitText("Members")
        Thread.sleep(400)
        session.capture("19-group-members-light")
        session.back()

        session.scrollTranscriptToMessage("demo_design_1")
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("@")
        session.awaitText("@maya.chen")
        hideKeyboardAndReturnToChat("Design crew", "Design crew")
        Thread.sleep(400)
        session.capture("20-mentions-light")

        session.tapBack()
        session.awaitText("Dev Patel")
        session.tapConversation("Dev Patel")
        session.awaitText("Live location")
        Thread.sleep(800)
        session.capture("16-music-and-location-light")
        // The media cards sit above the newest share cards.
        session.scrollTranscriptToMessage("demo_dev_5")
        Thread.sleep(800)
        session.capture("11-media-cards-light")

        session.tapBack()
        session.awaitText("InstaDM")
        // The extended FAB is the only way to person search from the inbox.
        compose.onNodeWithTag("new_chat_fab").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("ma")
        session.awaitText("@maya.chen")
        device.pressBack()
        compose.waitForIdle()
        Thread.sleep(600)
        session.capture("12-search-light")

        // The group icon in account search starts a new group.
        session.nodeWithDescription("New group").performClick()
        compose.waitForIdle()
        session.awaitText("Add people")
        compose.onAllNodes(hasSetTextAction())[0].performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("Launch crew")
        compose.onAllNodes(hasSetTextAction())[1].performClick()
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("ma")
        session.awaitText("Marcus Lee")
        session.tap("Maya Chen")
        session.tap("Marcus Lee")
        device.pressBack()
        compose.waitForIdle()
        Thread.sleep(600)
        session.capture("23-new-group-light")
        session.tapBack()
        compose.waitForIdle()
        session.tapBack()
        compose.waitForIdle()
        // The top bar searches text in messages already loaded from the demo.
        session.awaitDescription("Search messages")
        session.nodeWithDescription("Search messages").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("lights")
        session.awaitText("Maya Chen: the one with the string lights?")
        device.pressBack()
        compose.waitForIdle()
        Thread.sleep(600)
        session.capture("24-message-search-light")
        session.tapBack()
        compose.waitForIdle()
        session.awaitText("Sofia Rossi")
        session.nodeWithDescription("Your profile photo").performClick()
        session.awaitText("Log out")
        Thread.sleep(600)
        session.capture("13-account-menu-light")

        session.tap("Settings")
        session.awaitText("Theme")
        Thread.sleep(600)
        session.capture("14-settings-light")

        session.tapBack()
        session.awaitText("Maya Chen")
        session.tapConversation("Maya Chen")
        session.scrollTranscriptToMessage("demo_maya_9")
        session.awaitText("8pm?")
        runBlocking { app.simulateIncoming("demo_sofia", "free for coffee at four?") }
        session.awaitText("free for coffee at four?")
        Thread.sleep(300)
        session.capture("15-banner-light")
        session.nodeWithDescription("Dismiss").performClick()
        session.awaitGone("free for coffee at four?")
    }

    private fun hideKeyboardAndReturnToChat(
        threadTitle: String = "Maya Chen",
        anchorText: String = "8pm?",
    ) {
        device.pressBack()
        compose.waitForIdle()
        val inChat = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        if (!inChat) {
            session.tapConversation(threadTitle)
            session.awaitText(anchorText)
        }
    }

    private fun longPress(text: String) {
        session.awaitText(text)
        session.node(text).performTouchInput { longClick() }
        compose.waitForIdle()
        Thread.sleep(350)
    }
}
