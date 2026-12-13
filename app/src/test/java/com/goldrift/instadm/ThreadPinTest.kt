package com.goldrift.instadm

import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.db.ParticipantEntity
import com.goldrift.instadm.data.db.ThreadEntity
import com.goldrift.instadm.data.db.ThreadWithParticipants
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.sortedForInbox
import com.goldrift.instadm.ui.chat.toConversation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadPinTest {
    @Test
    fun toConversationCarriesIsPinnedFlag() {
        val pinnedRow = ThreadWithParticipants(
            thread = ThreadEntity(
                id = "t1",
                title = "Maya",
                isPinned = true,
            ),
            participants = listOf(
                ParticipantEntity(threadId = "t1", igUserId = "1", fbid = 100L, name = "Maya"),
            ),
        )
        val unpinnedRow = pinnedRow.copy(thread = pinnedRow.thread.copy(id = "t2", isPinned = false))

        assertTrue(pinnedRow.toConversation(previous = null).isPinned)
        assertFalse(unpinnedRow.toConversation(previous = null).isPinned)
    }

    @Test
    fun realtimeEventParsesThreadPinDelta() {
        val pinned = RealtimeEvent.fromJson(
            """{"type":"thread.pin","thread_id":"t1","seq_id":51,"is_pinned":true}""",
        )
        val unpinned = RealtimeEvent.fromJson(
            """{"type":"thread.pin","thread_id":"t1","seq_id":52,"is_pinned":false}""",
        )

        assertNotNull(pinned)
        assertEquals("thread.pin", pinned!!.type)
        assertEquals("t1", pinned.threadId)
        assertTrue(pinned.isPinned)

        assertNotNull(unpinned)
        assertEquals("thread.pin", unpinned!!.type)
        assertEquals("t1", unpinned.threadId)
        assertFalse(unpinned.isPinned)
    }

    @Test
    fun sortedForInboxKeepsPinnedThreadsOnTopByActivity() {
        val conversations = listOf(
            Conversation(
                id = "recent_unpinned",
                contact = Contact("recent_unpinned", "Dev", "D"),
                lastActivityMs = 5_000L,
                isPinned = false,
            ),
            Conversation(
                id = "older_pinned",
                contact = Contact("older_pinned", "Maya", "M"),
                lastActivityMs = 1_000L,
                isPinned = true,
            ),
            Conversation(
                id = "newer_pinned",
                contact = Contact("newer_pinned", "Sofia", "S"),
                lastActivityMs = 3_000L,
                isPinned = true,
            ),
            Conversation(
                id = "older_unpinned",
                contact = Contact("older_unpinned", "Noah", "N"),
                lastActivityMs = 2_000L,
                isPinned = false,
            ),
        )

        assertEquals(
            listOf("newer_pinned", "older_pinned", "recent_unpinned", "older_unpinned"),
            conversations.sortedForInbox().map { it.id },
        )
    }
}
