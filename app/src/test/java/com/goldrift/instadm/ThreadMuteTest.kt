package com.goldrift.instadm

import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.db.ParticipantEntity
import com.goldrift.instadm.data.db.ThreadEntity
import com.goldrift.instadm.data.db.ThreadWithParticipants
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.MuteDuration
import com.goldrift.instadm.ui.chat.canToggleMute
import com.goldrift.instadm.ui.chat.toConversation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadMuteTest {
    @Test
    fun toConversationCarriesIsMutedFlag() {
        val mutedRow = ThreadWithParticipants(
            thread = ThreadEntity(
                id = "t1",
                title = "Maya",
                isMuted = true,
            ),
            participants = listOf(
                ParticipantEntity(threadId = "t1", igUserId = "1", fbid = 100L, name = "Maya"),
            ),
        )
        val unmutedRow = mutedRow.copy(thread = mutedRow.thread.copy(id = "t2", isMuted = false))

        assertTrue(mutedRow.toConversation(previous = null).isMuted)
        assertFalse(unmutedRow.toConversation(previous = null).isMuted)
    }

    @Test
    fun realtimeEventParsesThreadMuteDelta() {
        val muted = RealtimeEvent.fromJson(
            """{"type":"thread.mute","thread_id":"t1","seq_id":42,"is_muted":true}""",
        )
        val unmuted = RealtimeEvent.fromJson(
            """{"type":"thread.mute","thread_id":"t1","seq_id":43,"is_muted":false}""",
        )

        assertNotNull(muted)
        assertEquals("thread.mute", muted!!.type)
        assertEquals("t1", muted.threadId)
        assertTrue(muted.isMuted)

        assertNotNull(unmuted)
        assertEquals("thread.mute", unmuted!!.type)
        assertEquals("t1", unmuted.threadId)
        assertFalse(unmuted.isMuted)
    }

    @Test
    fun draftConversationCannotToggleMute() {
        val real = Conversation(
            id = "t1",
            contact = Contact(id = "t1", name = "Maya", initials = "M"),
        )
        val draft = real.copy(draftRecipientFbid = "200001")

        assertTrue(real.canToggleMute())
        assertFalse(draft.canToggleMute())
    }

    @Test
    fun muteDurationsMapToInstagramSeconds() {
        assertEquals(3600, MuteDuration.OneHour.seconds)
        assertEquals(28_800, MuteDuration.EightHours.seconds)
        assertEquals(86_400, MuteDuration.TwentyFourHours.seconds)
        assertEquals(-1, MuteDuration.Forever.seconds)
    }
}
