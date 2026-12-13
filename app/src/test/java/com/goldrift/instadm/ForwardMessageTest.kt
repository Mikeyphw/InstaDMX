package com.goldrift.instadm

import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.REACTION_LOG_KIND
import com.goldrift.instadm.data.db.MessageEntity
import com.goldrift.instadm.data.db.MessageWithMedia
import com.goldrift.instadm.ui.chat.ADMIN_KIND
import com.goldrift.instadm.ui.chat.CALL_KIND
import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.canForward
import com.goldrift.instadm.ui.chat.forwardText
import com.goldrift.instadm.ui.chat.forwardableMedia
import com.goldrift.instadm.ui.chat.toChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardMessageTest {

    @Test
    fun textMessageIsForwardable() {
        val msg = ChatMessage(
            id = "mid.\$1",
            text = "  see you at 8  ",
            sender = MessageSender.Them,
            timestamp = "12:00",
        )
        assertTrue(msg.canForward())
        assertEquals("see you at 8", forwardText(msg))
        assertTrue(forwardableMedia(msg).isEmpty())
    }

    @Test
    fun mediaAndVoiceMessagesAreForwardable() {
        val photo = MessageMedia(type = "image", url = "https://cdn.example/p.jpg")
        val voice = MessageMedia(type = "audio", url = "https://cdn.example/v.m4a", durationMs = 4200)
        val photoMsg = ChatMessage(
            id = "mid.\$2",
            text = "",
            sender = MessageSender.Them,
            timestamp = "12:01",
            kind = "image",
            media = listOf(photo),
        )
        val voiceMsg = ChatMessage(
            id = "mid.\$3",
            text = "",
            sender = MessageSender.Me,
            timestamp = "12:02",
            kind = "audio",
            media = listOf(voice),
        )
        assertTrue(photoMsg.canForward())
        assertEquals(listOf(photo), forwardableMedia(photoMsg))
        assertEquals("", forwardText(photoMsg))

        assertTrue(voiceMsg.canForward())
        assertEquals(listOf(voice), forwardableMedia(voiceMsg))
    }

    @Test
    fun reelAndLinkCardsForwardAsShareUrl() {
        val reel = ChatMessage(
            id = "mid.\$4",
            text = "",
            sender = MessageSender.Them,
            timestamp = "12:03",
            kind = "reel",
            media = listOf(
                MessageMedia(
                    type = "reel",
                    url = "https://cdn.example/preview.jpg",
                    targetId = "123",
                    targetUrl = "https://www.instagram.com/reel/ABC123/",
                ),
            ),
        )
        assertTrue(reel.canForward())
        assertTrue(forwardableMedia(reel).isEmpty())
        assertEquals("https://www.instagram.com/reel/ABC123/", forwardText(reel))

        val liveLocation = ChatMessage(
            id = "mid.\$5",
            text = "",
            sender = MessageSender.Them,
            timestamp = "12:04",
            kind = "link",
            media = listOf(
                MessageMedia(
                    type = "link",
                    url = "instagram://live_location?lat=1&lng=2",
                ),
            ),
        )
        assertFalse(liveLocation.canForward())
    }

    @Test
    fun viewOnceAdminReactionLogAndPendingMessagesCannotBeForwarded() {
        val viewOnce = ChatMessage(
            id = "mid.\$6",
            text = "",
            sender = MessageSender.Them,
            timestamp = "12:05",
            kind = "image",
            media = listOf(MessageMedia(type = "image", url = "", viewOnce = true)),
        )
        val admin = ChatMessage(
            id = "mid.\$7",
            text = "Maya joined the group",
            sender = MessageSender.Them,
            timestamp = "12:06",
            kind = ADMIN_KIND,
        )
        val call = ChatMessage(
            id = "mid.\$8",
            text = "Missed audio call",
            sender = MessageSender.Them,
            timestamp = "12:07",
            kind = CALL_KIND,
        )
        val reactionLog = ChatMessage(
            id = "mid.\$9",
            text = "Liked a message",
            sender = MessageSender.Them,
            timestamp = "12:08",
            kind = REACTION_LOG_KIND,
        )
        val pending = ChatMessage(
            id = "local:uuid-1",
            text = "sending...",
            sender = MessageSender.Me,
            timestamp = "12:09",
            pending = true,
        )

        assertFalse(viewOnce.canForward())
        assertFalse(admin.canForward())
        assertFalse(call.canForward())
        assertFalse(reactionLog.canForward())
        assertFalse(pending.canForward())
    }

    @Test
    fun protocolMapperPreservesIsForwardedFlag() {
        val forwarded = MessageWithMedia(
            message = MessageEntity(
                id = "mid.\$fwd",
                threadId = "t1",
                text = "hello",
                isForwarded = true,
            ),
            attachments = emptyList(),
            reactions = emptyList(),
        ).toChatMessage()

        val normal = MessageWithMedia(
            message = MessageEntity(
                id = "mid.\$norm",
                threadId = "t1",
                text = "hello",
                isForwarded = false,
            ),
            attachments = emptyList(),
            reactions = emptyList(),
        ).toChatMessage()

        assertTrue(forwarded.isForwarded)
        assertFalse(normal.isForwarded)
    }
}
