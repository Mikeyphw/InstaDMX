package com.goldrift.instadm

import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.RealtimeMessage
import com.goldrift.instadm.data.db.ParticipantEntity
import com.goldrift.instadm.data.db.ThreadEntity
import com.goldrift.instadm.data.db.ThreadWithParticipants
import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.ConversationParticipant
import com.goldrift.instadm.ui.chat.MentionSuggestion
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.bannerTitleFor
import com.goldrift.instadm.ui.chat.buildChatMediaViewerRequest
import com.goldrift.instadm.ui.chat.mentionSuggestions
import com.goldrift.instadm.ui.chat.searchStoredMessages
import com.goldrift.instadm.ui.chat.senderDisplayName
import com.goldrift.instadm.ui.chat.toConversation
import org.junit.Assert.assertEquals
import org.junit.Test

class NicknameTest {
    @Test
    fun directChatShowsTheNicknameInsteadOfTheAccountName() {
        val row = ThreadWithParticipants(
            thread = ThreadEntity(id = "t1", title = "Maya Chen"),
            participants = listOf(
                ParticipantEntity(
                    threadId = "t1",
                    igUserId = "ig-maya",
                    fbid = 200L,
                    username = "maya.chen",
                    name = "Maya Chen",
                    nickname = "Maya",
                ),
            ),
        )

        val conversation = row.toConversation(previous = null)

        assertEquals("Maya", conversation.contact.name)
        assertEquals("M", conversation.contact.initials)
        assertEquals("Maya", conversation.participants.single().displayName)
        assertEquals("Maya Chen", conversation.participants.single().name)
    }

    @Test
    fun groupKeepsItsTitleAndAttributesMembersByNickname() {
        val row = ThreadWithParticipants(
            thread = ThreadEntity(id = "g1", title = "Design crew", isGroup = true),
            participants = listOf(
                ParticipantEntity(
                    threadId = "g1",
                    igUserId = "ig-dev",
                    fbid = 202L,
                    username = "dev.patel",
                    name = "Dev Patel",
                    nickname = "Deck Dad",
                ),
            ),
        )

        val conversation = row.toConversation(previous = null)

        assertEquals("Design crew", conversation.contact.name)
        assertEquals("Deck Dad", conversation.participants.single().displayName)
        assertEquals("DD", conversation.participants.single().initials)
    }

    @Test
    fun blankNicknameFallsBackToTheAccountName() {
        val row = ThreadWithParticipants(
            thread = ThreadEntity(id = "t1", title = "Maya Chen"),
            participants = listOf(
                ParticipantEntity(
                    threadId = "t1",
                    igUserId = "ig-maya",
                    fbid = 200L,
                    username = "maya.chen",
                    name = "Maya Chen",
                ),
            ),
        )

        val conversation = row.toConversation(previous = null)

        assertEquals("Maya Chen", conversation.contact.name)
        assertEquals("Maya Chen", conversation.participants.single().displayName)
    }

    @Test
    fun mentionSuggestionsMatchAndRankByNickname() {
        val participant = ConversationParticipant(
            fbid = 202L,
            name = "Dev Patel",
            initials = "DD",
            username = "dev.patel",
            nickname = "Deck Dad",
        )

        val byNickname = mentionSuggestions(
            query = "deck",
            isGroup = true,
            threadKey = 300L,
            participants = listOf(participant),
        )

        assertEquals(listOf(MentionSuggestion.Person(participant)), byNickname)
    }

    @Test
    fun mentionSuggestionsKeepAccountNamePrefixAheadOfSubstringMatch() {
        val nicknamed = ConversationParticipant(
            fbid = 202L,
            name = "Dev Patel",
            initials = "DD",
            username = "dpatel",
            nickname = "Deck Dad",
        )
        val substringOnly = ConversationParticipant(
            fbid = 203L,
            name = "Adevia Cruz",
            initials = "AC",
            username = "adevia",
        )

        val results = mentionSuggestions(
            query = "dev",
            isGroup = true,
            threadKey = 300L,
            participants = listOf(substringOnly, nicknamed),
        )

        assertEquals(
            listOf(
                MentionSuggestion.Person(nicknamed),
                MentionSuggestion.Person(substringOnly),
            ),
            results,
        )
    }

    @Test
    fun senderDisplayNamePrefersNicknameOverStaleAccountName() {
        val dm = Conversation(
            id = "dm1",
            contact = Contact(id = "dm1", name = "Maya 🌿", initials = "M"),
            isGroup = false,
            participants = listOf(
                ConversationParticipant(
                    fbid = 200L,
                    name = "Maya Chen",
                    initials = "M",
                    username = "maya.chen",
                    nickname = "Maya 🌿",
                ),
            ),
        )
        val group = Conversation(
            id = "g1",
            contact = Contact(id = "g1", name = "Design crew", initials = "DC"),
            isGroup = true,
            participants = listOf(
                ConversationParticipant(
                    fbid = 202L,
                    name = "Dev Patel",
                    initials = "DD",
                    username = "dev.patel",
                    nickname = "Deck Dad",
                ),
            ),
        )

        assertEquals("Maya 🌿", dm.senderDisplayName(senderFbid = 200L, fallbackName = "Maya Chen"))
        assertEquals("Maya 🌿", dm.senderDisplayName(senderFbid = 0L, fallbackName = "Maya Chen"))
        assertEquals("Deck Dad", group.senderDisplayName(senderFbid = 202L, fallbackName = "Dev Patel"))
        assertEquals("Guest", group.senderDisplayName(senderFbid = 999L, fallbackName = "Guest"))
    }

    @Test
    fun directBannerTitlePrefersNicknameOverRealtimeSenderName() {
        val dm = Conversation(
            id = "dm1",
            contact = Contact(id = "dm1", name = "Maya 🌿", initials = "M"),
            isGroup = false,
        )
        val incoming = RealtimeMessage(
            id = "m1",
            senderFbid = 200L,
            senderName = "Maya Chen",
            text = "hi",
            isFromViewer = false,
            timestampMs = 1_700_000_000_000L,
            kind = "text",
        )

        val title = bannerTitleFor(
            message = incoming,
            conversation = dm,
            isGroup = false,
            groupFallback = "Group chat",
            someoneFallback = "Someone",
        )

        assertEquals("Maya 🌿", title)
    }

    @Test
    fun mediaViewerUsesParticipantNicknameAndMessageSearchUsesAccountName() {
        val photo = MessageMedia(
            type = "image",
            url = "https://example.invalid/p.jpg",
        )
        val msg = ChatMessage(
            id = "m1",
            sender = MessageSender.Them,
            senderFbid = 202L,
            senderName = "Dev Patel",
            text = "Deck ready",
            timestamp = "12:00",
            timestampMs = 1_700_000_000_000L,
            media = listOf(photo),
        )
        val group = Conversation(
            id = "g1",
            contact = Contact(id = "g1", name = "Design crew", initials = "DC"),
            isGroup = true,
            participants = listOf(
                ConversationParticipant(
                    fbid = 202L,
                    name = "Dev Patel",
                    initials = "DD",
                    username = "dev.patel",
                    nickname = "Deck Dad",
                ),
            ),
            messages = listOf(msg),
        )

        val viewer = buildChatMediaViewerRequest(
            threadId = group.id,
            messages = group.messages,
            tappedMessageId = msg.id,
            tappedMedia = photo,
            selfSenderName = "You",
            fallbackSenderName = group.contact.name,
            resolveSenderName = { message -> group.senderDisplayName(message.senderFbid, message.senderName) },
        )
        assertEquals("Deck Dad", viewer.items.single().senderName)

        val hits = searchStoredMessages(listOf(group), "deck")
        assertEquals("Dev Patel", hits.single().senderName)
    }

    @Test
    fun supportingLabelShowsAccountNameAlongsideHandleWhenNicknamed() {
        val nicknamed = ConversationParticipant(
            fbid = 202L,
            name = "Dev Patel",
            initials = "DD",
            username = "dev.patel",
            nickname = "Deck Dad",
        )
        val plain = nicknamed.copy(nickname = "")

        assertEquals("Dev Patel · @dev.patel", nicknamed.supportingLabel)
        assertEquals("@dev.patel", plain.supportingLabel)
    }
}
