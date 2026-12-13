package com.goldrift.instadm

import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.InboxFolder
import com.goldrift.instadm.ui.chat.publishesReadReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRequestTest {
    @Test
    fun realtimeEventParsesThreadFolderDelta() {
        val moved = RealtimeEvent.fromJson(
            """{"type":"thread.folder","thread_id":"t2","seq_id":402,"raw_type":"SlideUQPPUpdateThreadFolder","folder":"INBOX","ig_inbox_folder":"PRIMARY"}""",
        )

        assertNotNull(moved)
        assertEquals("thread.folder", moved!!.type)
        assertEquals("t2", moved.threadId)
        assertEquals(402L, moved.seqId)
        assertEquals("SlideUQPPUpdateThreadFolder", moved.rawType)
        assertEquals("INBOX", moved.folder)
        assertEquals("PRIMARY", moved.igInboxFolder)
    }

    @Test
    fun conversationRequestFlagsMatchSystemFolder() {
        val base = Conversation(
            id = "t1",
            contact = Contact(id = "c1", name = "Hana", initials = "H"),
        )

        assertFalse(base.copy(systemFolder = "").isMessageRequest)
        assertFalse(base.copy(systemFolder = InboxFolder.Inbox.protocolName).isMessageRequest)
        assertFalse(base.copy(systemFolder = InboxFolder.Inbox.protocolName).isSpamRequest)

        val pending = base.copy(systemFolder = InboxFolder.Requests.protocolName)
        assertTrue(pending.isMessageRequest)
        assertFalse(pending.isSpamRequest)
        assertFalse(publishesReadReceipt(pending.systemFolder, receiptsEnabled = true, fromSend = false))

        val spam = base.copy(systemFolder = InboxFolder.Spam.protocolName)
        assertTrue(spam.isMessageRequest)
        assertTrue(spam.isSpamRequest)
        assertFalse(publishesReadReceipt(spam.systemFolder, receiptsEnabled = true, fromSend = false))
    }
}
