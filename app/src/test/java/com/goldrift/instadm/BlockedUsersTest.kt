package com.goldrift.instadm

import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.ConversationParticipant
import com.goldrift.instadm.ui.chat.blockTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockedUsersTest {
    private val maya = ConversationParticipant(
        fbid = 100L,
        name = "Maya Chen",
        initials = "MC",
        avatarUrl = "https://cdn.example.invalid/maya.jpg",
        igId = "17841400000000001",
        username = "maya.chen",
    )

    private fun conversation(
        group: Boolean = false,
        draft: String = "",
        participants: List<ConversationParticipant> = listOf(maya),
    ) = Conversation(
        id = "t1",
        contact = Contact(id = "t1", name = "Maya Chen", initials = "MC"),
        isGroup = group,
        participants = participants,
        draftRecipientFbid = draft,
    )

    @Test
    fun directConversationResolvesBlockTargetFromCounterpart() {
        val target = conversation().blockTarget()

        assertEquals("17841400000000001", target?.igId)
        assertEquals(100L, target?.fbid)
        assertEquals("Maya Chen", target?.name)
        assertEquals("maya.chen", target?.username)
        assertEquals("https://cdn.example.invalid/maya.jpg", target?.avatarUrl)
    }

    @Test
    fun groupsAndDraftChatsCannotBeBlocked() {
        assertNull(conversation(group = true).blockTarget())
        assertNull(conversation(draft = "200001").blockTarget())
        assertNull(conversation(participants = emptyList()).blockTarget())
    }
}
