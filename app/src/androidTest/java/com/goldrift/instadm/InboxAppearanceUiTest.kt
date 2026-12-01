package com.goldrift.instadm

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.InboxAppearance
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.inbox.InboxScreen
import com.goldrift.instadm.ui.theme.InstaDMTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InboxAppearanceUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun unreadFilterPreservesIndicatorsAndCanLoadAnEmptyPage() {
        val read = Conversation("read", Contact("read", "Read thread", "RT"))
        val counted = Conversation("count", Contact("count", "Counted thread", "CT"), unreadCount = 2)
        val marked = Conversation("marked", Contact("marked", "Marked thread", "MT"), markedUnread = true)
        val rows = mutableStateOf(listOf(read, counted, marked))
        val appearance = mutableStateOf(InboxAppearance(avatars = false, previews = false, timestamps = false, filterBar = true))
        val more = mutableStateOf(false)
        var requests = 0
        var opened: String? = null
        compose.setContent {
            InstaDMTheme(dynamicColor = false, chatAppearance = ChatAppearance(inbox = appearance.value)) {
                InboxScreen(conversations = rows.value, onConversationClick = { opened = it },
                    isTyping = { it == "read" }, hasMoreConversations = more.value, onLoadMore = { requests++ })
            }
        }
        val resources = compose.activity.resources
        val unread = compose.onNodeWithText(resources.getString(R.string.idmx_inbox_unread))
        val all = compose.onNodeWithText(resources.getString(R.string.idmx_inbox_all))
        compose.onNodeWithText(resources.getString(R.string.chat_typing)).assertExists()
        compose.onNodeWithContentDescription(resources.getQuantityString(R.plurals.inbox_unread_messages, 2, 2)).assertExists()
        compose.onNodeWithContentDescription(resources.getString(R.string.inbox_unread)).assertExists()
        unread.performClick()
        compose.onNodeWithText("Read thread").assertDoesNotExist()
        compose.onNodeWithText("Counted thread").assertExists()
        compose.onNodeWithText("Marked thread").performClick()
        compose.runOnIdle { assertEquals("marked", opened); assertEquals(0, requests); rows.value = emptyList(); more.value = true }
        compose.onNodeWithText(resources.getString(R.string.idmx_inbox_no_loaded_unread)).assertExists()
        compose.onNodeWithText(resources.getString(R.string.idmx_inbox_load_older)).performClick()
        compose.runOnIdle { assertEquals(1, requests); more.value = false; rows.value = listOf(read, counted, marked); appearance.value = appearance.value.copy(filterBar = false) }
        compose.onNodeWithText("Read thread").assertExists()
        compose.runOnIdle { appearance.value = appearance.value.copy(filterBar = true) }
        all.assertExists()
        compose.onNodeWithText("Read thread").assertExists()
    }
}
