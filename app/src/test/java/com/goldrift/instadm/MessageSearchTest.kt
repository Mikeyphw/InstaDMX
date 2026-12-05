package com.goldrift.instadm

import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.ConversationParticipant
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.ftsMatchQuery
import com.goldrift.instadm.ui.chat.searchStoredMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Local search reads already-loaded messages and keeps enough context to open the chat. */
class MessageSearchTest {
    private fun message(
        id: String,
        text: String,
        timestampMs: Long,
        sender: MessageSender = MessageSender.Them,
        senderName: String = "",
    ) = ChatMessage(
        id = id,
        text = text,
        sender = sender,
        timestamp = "",
        timestampMs = timestampMs,
        senderName = senderName,
    )

    private fun conversation(
        id: String,
        name: String,
        avatarUrl: String = "",
        participants: List<ConversationParticipant> = emptyList(),
        isGroup: Boolean = false,
        messages: List<ChatMessage> = emptyList(),
    ) = Conversation(
        id = id,
        contact = Contact(id = id, name = name, initials = name.take(1), avatarUrl = avatarUrl),
        isGroup = isGroup,
        participants = participants,
        messages = messages,
    )

    private val conversations = listOf(
        conversation(
            id = "thread-maya",
            name = "Maya Chen",
            avatarUrl = "https://example.com/maya.png",
            messages = listOf(
                message("m-1", "the one with the string lights?", 300L),
                message("m-2", "8pm?", 500L, MessageSender.Me),
                message("m-3", "", 600L),
            ),
        ),
        conversation(
            id = "thread-design",
            name = "Design crew",
            participants = listOf(
                ConversationParticipant(
                    fbid = 1002L,
                    name = "Dev",
                    initials = "D",
                    avatarUrl = "https://example.com/dev.png",
                ),
            ),
            isGroup = true,
            messages = listOf(
                message("d-1", "Did you see the deck?", 400L, senderName = "Dev"),
            ),
        ),
    )

    @Test
    fun trimmedUncasedQueryMatchesStoredTextWithConversationContext() {
        val results = searchStoredMessages(conversations, "  LIGHTS ")

        assertEquals(1, results.size)
        assertEquals("thread-maya", results[0].threadId)
        assertEquals("Maya Chen", results[0].conversationName)
        assertEquals("m-1", results[0].messageId)
        assertEquals("the one with the string lights?", results[0].text)
        assertEquals(MessageSender.Them, results[0].sender)
        assertEquals("https://example.com/maya.png", results[0].contact.avatarUrl)
    }

    @Test
    fun resultsAreNewestFirstAcrossConversations() {
        val results = searchStoredMessages(conversations, "the")

        assertEquals(listOf("d-1", "m-1"), results.map { it.messageId })
        assertEquals(listOf("Design crew", "Maya Chen"), results.map { it.conversationName })
        assertEquals("Dev", results[0].senderName)
        assertEquals(true, results[0].isGroup)
        assertEquals("https://example.com/dev.png", results[0].participants.first().avatarUrl)
    }

    @Test
    fun blankAndUnknownQueriesReturnNothing() {
        assertEquals(emptyList<Any>(), searchStoredMessages(conversations, "   "))
        assertEquals(emptyList<Any>(), searchStoredMessages(conversations, "not in here"))
    }

    @Test
    fun limitCapsResultsAfterSorting() {
        val results = searchStoredMessages(conversations, "the", limit = 1)

        assertEquals(listOf("d-1"), results.map { it.messageId })
    }

    @Test
    fun ftsQueryUsesPrefixTokensAndSkipsPunctuationOnlyInput() {
        assertEquals("\"lights*\"", ftsMatchQuery("lights"))
        assertEquals("\"maya*\" \"chen*\"", ftsMatchQuery(" Maya.Chen "))
        assertNull(ftsMatchQuery("..."))
    }
}
