package com.goldrift.instadm

import com.goldrift.instadm.ui.chat.ADMIN_GROUP_KIND
import com.goldrift.instadm.ui.chat.ADMIN_KIND
import com.goldrift.instadm.ui.chat.ADMIN_RESTRICTED_KIND
import com.goldrift.instadm.ui.chat.CALL_KIND
import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.ConversationParticipant
import com.goldrift.instadm.ui.chat.EDIT_WINDOW_MS
import com.goldrift.instadm.ui.chat.MAX_MESSAGE_LENGTH
import com.goldrift.instadm.ui.chat.MessageReaction
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.ReactionBadgeSummary
import com.goldrift.instadm.ui.chat.ResolvedReaction
import com.goldrift.instadm.ui.chat.applyReactionDelta
import com.goldrift.instadm.ui.chat.applyReactionToMessages
import com.goldrift.instadm.ui.chat.assignSendReplies
import com.goldrift.instadm.ui.chat.canEdit
import com.goldrift.instadm.ui.chat.canReact
import com.goldrift.instadm.ui.chat.canReply
import com.goldrift.instadm.ui.chat.canUnsend
import com.goldrift.instadm.ui.chat.deduplicateReactions
import com.goldrift.instadm.ui.chat.editedText
import com.goldrift.instadm.ui.chat.isAdminNotice
import com.goldrift.instadm.ui.chat.isAdminNoticeKind
import com.goldrift.instadm.ui.chat.isReactionLog
import com.goldrift.instadm.ui.chat.messagePopupPlacement
import com.goldrift.instadm.ui.chat.reactionBadgeSummary
import com.goldrift.instadm.ui.chat.reactionGroups
import com.goldrift.instadm.ui.chat.resolveMessageReactions
import com.goldrift.instadm.ui.chat.restoreViewerReaction
import com.goldrift.instadm.ui.chat.toggleViewerReaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageActionsTest {
    private fun message(
        id: String = "mid.1",
        text: String = "hello",
        sender: MessageSender = MessageSender.Me,
        timestampMs: Long = 1_000_000,
        pending: Boolean = false,
        kind: String = "text",
        reactions: List<MessageReaction> = emptyList(),
    ) = ChatMessage(
        id = id,
        text = text,
        sender = sender,
        timestamp = "",
        timestampMs = timestampMs,
        pending = pending,
        kind = kind,
        reactions = reactions,
    )

    @Test
    fun groupsReactionsInFirstSeenOrderAndMarksTheViewer() {
        val message = message(
            reactions = listOf(
                MessageReaction("❤️", senderFbid = 111, isFromViewer = true),
                MessageReaction("😂", senderFbid = 222),
                MessageReaction("❤️", senderFbid = 333),
            ),
        )

        val groups = message.reactionGroups()

        assertEquals(2, groups.size)
        assertEquals("❤️", groups[0].emoji)
        assertEquals(2, groups[0].count)
        assertTrue(groups[0].fromViewer)
        assertEquals("😂", groups[1].emoji)
        assertEquals(1, groups[1].count)
        assertFalse(groups[1].fromViewer)
    }

    @Test
    fun addingTheSameEmojiAgainIsANoOp() {
        val once = applyReactionDelta(emptyList(), "❤️", senderFbid = 222, fromViewer = false, remove = false)
        val twice = applyReactionDelta(once, "❤️", senderFbid = 222, fromViewer = false, remove = false)

        assertEquals(listOf(MessageReaction("❤️", 222, false)), once)
        assertSame(once, twice)
    }

    @Test
    fun aDifferentEmojiReplacesTheSameSendersReaction() {
        val reactions = listOf(MessageReaction("❤️", 222, false))

        val updated = applyReactionDelta(reactions, "👍", senderFbid = 222, fromViewer = false, remove = false)

        assertEquals(listOf(MessageReaction("👍", 222, false)), updated)
    }

    @Test
    fun removeDropsTheSendersReactionOnly() {
        val reactions = listOf(
            MessageReaction("❤️", 111, true),
            MessageReaction("😂", 222, false),
        )

        val updated = applyReactionDelta(reactions, "❤️", senderFbid = 111, fromViewer = true, remove = true)

        assertEquals(listOf(MessageReaction("😂", 222, false)), updated)
    }

    @Test
    fun unattributableOtherReactionIsIgnored() {
        val reactions = listOf(MessageReaction("❤️", 222, false))

        val updated = applyReactionDelta(reactions, "👍", senderFbid = 0, fromViewer = false, remove = false)

        assertSame(reactions, updated)
    }

    @Test
    fun viewerToggleAddsThenRemovesTheSameEmoji() {
        val empty = message()
        val (added, removeWhenAdding) = toggleViewerReaction(empty, "❤️")

        assertEquals(listOf(MessageReaction("❤️", 0, true)), added)
        assertFalse(removeWhenAdding)

        val reacted = empty.copy(reactions = added)
        val (removed, removeWhenRemoving) = toggleViewerReaction(reacted, "❤️")

        assertTrue(removed.isEmpty())
        assertTrue(removeWhenRemoving)
    }

    @Test
    fun viewerToggleReplacesThePreviousEmoji() {
        val reacted = message(reactions = listOf(MessageReaction("❤️", 111, true)))

        val (updated, remove) = toggleViewerReaction(reacted, "😂")

        assertEquals(listOf(MessageReaction("😂", 111, true)), updated)
        assertFalse(remove)
    }

    @Test
    fun restoreViewerReactionKeepsOtherSenders() {
        val current = listOf(
            MessageReaction("😂", 111, true),
            MessageReaction("👍", 222, false),
        )

        val restored = restoreViewerReaction(current, MessageReaction("❤️", 111, true))

        assertEquals(
            listOf(MessageReaction("👍", 222, false), MessageReaction("❤️", 111, true)),
            restored,
        )
    }

    @Test
    fun applyReactionToMessagesTouchesOnlyTheTarget() {
        val target = message(id = "mid.1")
        val other = message(id = "mid.2", reactions = listOf(MessageReaction("🔥", 222, false)))

        val updated = applyReactionToMessages(
            messages = listOf(target, other),
            messageId = "mid.1",
            emoji = "❤️",
            senderFbid = 111,
            fromViewer = true,
            remove = false,
        )

        assertEquals(listOf(MessageReaction("❤️", 111, true)), updated[0].reactions)
        assertSame(other, updated[1])
    }

    @Test
    fun unknownMessageLeavesTheListUntouched() {
        val messages = listOf(message(id = "mid.1"))

        val updated = applyReactionToMessages(
            messages = messages,
            messageId = "mid.missing",
            emoji = "❤️",
            senderFbid = 111,
            fromViewer = true,
            remove = false,
        )

        assertSame(messages, updated)
    }

    @Test
    fun onlyRecentServerMessagesFromTheViewerCanBeEdited() {
        val now = 10 * EDIT_WINDOW_MS
        val recent = message(sender = MessageSender.Me, timestampMs = now - 1_000)
        val expired = message(sender = MessageSender.Me, timestampMs = now - EDIT_WINDOW_MS - 1)
        val theirs = message(sender = MessageSender.Them, timestampMs = now)
        val pending = message(sender = MessageSender.Me, timestampMs = now, pending = true)
        val mediaOnly = message(sender = MessageSender.Me, timestampMs = now, text = "")

        assertTrue(recent.canEdit(now))
        assertFalse(expired.canEdit(now))
        assertFalse(theirs.canEdit(now))
        assertFalse(pending.canEdit(now))
        assertFalse(mediaOnly.canEdit(now))
    }

    @Test
    fun editedTextTrimsCapsAndRejectsNoOps() {
        val original = message(text = "hello")

        assertEquals("hello there", editedText(original, "  hello there \n"))
        assertEquals(
            MAX_MESSAGE_LENGTH,
            editedText(original, "x".repeat(MAX_MESSAGE_LENGTH + 50))?.length,
        )
        assertNull(editedText(original, "   "))
        assertNull(editedText(original, "hello"))
        assertNull(editedText(original, "  hello  "))
    }

    @Test
    fun actionsRequireAServerIdAndOwnershipForUnsend() {
        val serverMine = message()
        val serverTheirs = message(sender = MessageSender.Them)
        val pending = message(pending = true)
        val placeholder = message(id = "message-0")

        assertTrue(serverMine.canReact())
        assertTrue(serverTheirs.canReact())
        assertTrue(serverMine.canUnsend())
        assertFalse(serverTheirs.canUnsend())
        assertFalse(pending.canReact())
        assertFalse(pending.canUnsend())
        assertFalse(placeholder.canReact())
    }

    @Test
    fun adminActivityNoticesCannotBeQuoted() {
        val like = message(id = "mid.like", text = "Liked a message", kind = "reaction-log")
        val reaction = message(
            id = "mid.reaction",
            text = "Reacted ❤ to your message",
            kind = "reaction-log",
        )
        val text = message()
        val pending = message(pending = true)
        val placeholder = message(id = "message-0")

        assertFalse(like.canReply())
        assertFalse(reaction.canReply())
        assertTrue(text.canReply())
        assertFalse(pending.canReply())
        assertFalse(placeholder.canReply())
    }

    @Test
    fun onlyReactionLogsAreHeldBackFromTheTranscript() {
        assertTrue(message(id = "mid.like", kind = "reaction-log").isReactionLog())
        assertFalse(message(id = "mid.admin", kind = "admin").isReactionLog())
        assertFalse(message(id = "mid.call", kind = CALL_KIND).isReactionLog())
        assertFalse(message(id = "mid.text").isReactionLog())
    }

    @Test
    fun adminActivityKindsAreNotInteractive() {
        val kinds = listOf(
            ADMIN_KIND,
            ADMIN_GROUP_KIND,
            ADMIN_RESTRICTED_KIND,
            CALL_KIND,
        )

        for (kind in kinds) {
            val notice = message(id = "mid.$kind", kind = kind)
            assertTrue(kind, notice.isAdminNotice())
            assertFalse(kind, notice.canReply())
            assertFalse(kind, notice.canReact())
            assertFalse(kind, notice.canUnsend())
            assertFalse(kind, notice.canEdit(nowMs = notice.timestampMs))
        }

        assertTrue(isAdminNoticeKind("admin-future"))
        assertFalse(isAdminNoticeKind("text"))
        assertFalse(isAdminNoticeKind("reaction-log"))
    }

    @Test
    fun popupPlacesBelowBubbleWhenThereIsRoomBelow() {
        val placement = messagePopupPlacement(
            anchorTop = 200,
            anchorBottom = 320,
            popupHeight = 360,
            windowHeight = 2000,
            topMargin = 80,
            bottomMargin = 80,
            gap = 12,
        )

        assertEquals(332, placement.y)
        assertTrue(placement.belowAnchor)
    }

    @Test
    fun popupFlipsAboveBubbleWhenNearBottomEdge() {
        val placement = messagePopupPlacement(
            anchorTop = 1520,
            anchorBottom = 1640,
            popupHeight = 360,
            windowHeight = 2000,
            topMargin = 80,
            bottomMargin = 80,
            gap = 12,
        )

        assertEquals(1148, placement.y)
        assertFalse(placement.belowAnchor)
    }

    @Test
    fun popupClampsToSideWithMoreRoomWhenBubbleFillsViewport() {
        val moreRoomBelow = messagePopupPlacement(
            anchorTop = 140,
            anchorBottom = 1660,
            popupHeight = 400,
            windowHeight = 2000,
            topMargin = 80,
            bottomMargin = 80,
            gap = 12,
        )
        assertEquals(1520, moreRoomBelow.y)
        assertTrue(moreRoomBelow.belowAnchor)

        val moreRoomAbove = messagePopupPlacement(
            anchorTop = 360,
            anchorBottom = 1880,
            popupHeight = 400,
            windowHeight = 2000,
            topMargin = 80,
            bottomMargin = 80,
            gap = 12,
        )
        assertEquals(80, moreRoomAbove.y)
        assertFalse(moreRoomAbove.belowAnchor)
    }

    @Test
    fun assignSendRepliesAttachesReplyToMediaWhenTextIsEmpty() {
        val target = message(id = "mid.orig", text = "send the photo")

        val mediaOnly = assignSendReplies(hasText = false, hasMedia = true, reply = target)
        assertNull(mediaOnly.textReply)
        assertSame(target, mediaOnly.mediaReply)

        val textAndMedia = assignSendReplies(hasText = true, hasMedia = true, reply = target)
        assertSame(target, textAndMedia.textReply)
        assertNull(textAndMedia.mediaReply)

        val textOnly = assignSendReplies(hasText = true, hasMedia = false, reply = target)
        assertSame(target, textOnly.textReply)
        assertNull(textOnly.mediaReply)

        val withoutReply = assignSendReplies(hasText = false, hasMedia = true, reply = null)
        assertNull(withoutReply.textReply)
        assertNull(withoutReply.mediaReply)
    }

    @Test
    fun reactionBadgeSummaryKeepsDistinctEmojiOnlyAndFlagsCountsWhenDuplicatesOrOverflowExist() {
        assertNull(message(reactions = emptyList()).reactionBadgeSummary())
        assertNull(message(reactions = listOf(MessageReaction(" "))).reactionBadgeSummary())

        val single = message(
            reactions = listOf(MessageReaction("❤️", senderFbid = 111)),
        ).reactionBadgeSummary()!!
        assertEquals(listOf("❤️"), single.emojis)
        assertEquals(1, single.totalCount)
        assertFalse(single.showCount)

        val distinctThree = message(
            reactions = listOf(
                MessageReaction("👍", senderFbid = 111),
                MessageReaction("😮", senderFbid = 222),
                MessageReaction("❤️", senderFbid = 333),
            ),
        ).reactionBadgeSummary()!!
        assertEquals(listOf("👍", "😮", "❤️"), distinctThree.emojis)
        assertEquals(3, distinctThree.totalCount)
        assertFalse(distinctThree.showCount)

        val clumped = message(
            reactions = listOf(
                MessageReaction("👍", senderFbid = 111),
                MessageReaction("😮", senderFbid = 222),
                MessageReaction("👍", senderFbid = 333),
                MessageReaction("❤️", senderFbid = 444, isFromViewer = true),
                MessageReaction("😂", senderFbid = 555),
                MessageReaction("🔥", senderFbid = 666),
            ),
        ).reactionBadgeSummary()!!
        assertEquals(
            ReactionBadgeSummary(
                emojis = listOf("👍", "😮", "❤️", "😂"),
                totalCount = 6,
                fromViewer = true,
            ),
            clumped,
        )
        assertTrue(clumped.showCount)

        val duplicateHearts = message(
            reactions = listOf(
                MessageReaction("❤️", senderFbid = 111),
                MessageReaction("❤️", senderFbid = 222),
            ),
        ).reactionBadgeSummary()!!
        assertEquals(
            ReactionBadgeSummary(
                emojis = listOf("❤️"),
                totalCount = 2,
                fromViewer = false,
            ),
            duplicateHearts,
        )
        assertTrue(duplicateHearts.showCount)
    }

    @Test
    fun resolveMessageReactionsPutsViewerFirstAndResolvesGroupParticipants() {
        val maya = ConversationParticipant(
            fbid = 111,
            name = "Maya Chen",
            initials = "MC",
            avatarUrl = "https://cdn.example/maya.jpg",
        )
        val reactions = listOf(
            MessageReaction("👍", senderFbid = 111),
            MessageReaction(" ", senderFbid = 222),
            MessageReaction("🔥", senderFbid = 999),
            MessageReaction("❤️", senderFbid = 555, isFromViewer = true),
        )

        val resolved = resolveMessageReactions(
            reactions = reactions,
            isGroup = true,
            contact = Contact(id = "grp", name = "Design Squad", initials = "DS"),
            participantsByFbid = mapOf(111L to maya),
            viewerName = "Alex Rivera",
            viewerAvatarUrl = "https://cdn.example/alex.jpg",
        )

        assertEquals(
            listOf(
                ResolvedReaction(
                    emoji = "❤️",
                    name = "You",
                    initials = "AR",
                    avatarUrl = "https://cdn.example/alex.jpg",
                    colorSeed = "Alex Rivera",
                    isFromViewer = true,
                ),
                ResolvedReaction(
                    emoji = "👍",
                    name = "Maya Chen",
                    initials = "MC",
                    avatarUrl = "https://cdn.example/maya.jpg",
                    colorSeed = "111",
                    isFromViewer = false,
                ),
                ResolvedReaction(
                    emoji = "🔥",
                    name = "Someone",
                    initials = "S",
                    avatarUrl = "",
                    colorSeed = "999",
                    isFromViewer = false,
                ),
            ),
            resolved,
        )
    }

    @Test
    fun resolveMessageReactionsFallsBackToContactInDirectChat() {
        val resolved = resolveMessageReactions(
            reactions = listOf(MessageReaction("😂", senderFbid = 0, isFromViewer = false)),
            isGroup = false,
            contact = Contact(
                id = "maya",
                name = "Maya Chen",
                initials = "MC",
                avatarUrl = "https://cdn.example/maya.jpg",
            ),
            participantsByFbid = emptyMap(),
            viewerName = "Alex",
            viewerAvatarUrl = "",
        )

        assertEquals(
            listOf(
                ResolvedReaction(
                    emoji = "😂",
                    name = "Maya Chen",
                    initials = "MC",
                    avatarUrl = "https://cdn.example/maya.jpg",
                    colorSeed = "maya",
                    isFromViewer = false,
                ),
            ),
            resolved,
        )
    }

    @Test
    fun applyReactionDeltaCollapsesDuplicateViewerReactions() {
        val duplicated = listOf(
            MessageReaction("❤️", senderFbid = 0, isFromViewer = true),
            MessageReaction("👍", senderFbid = 222, isFromViewer = false),
            MessageReaction("😂", senderFbid = 111, isFromViewer = true),
        )

        val replaced = applyReactionDelta(
            reactions = duplicated,
            emoji = "🔥",
            senderFbid = 111,
            fromViewer = true,
            remove = false,
        )
        assertEquals(
            listOf(
                MessageReaction("🔥", senderFbid = 111, isFromViewer = true),
                MessageReaction("👍", senderFbid = 222, isFromViewer = false),
            ),
            replaced,
        )

        val sameAsFirst = applyReactionDelta(
            reactions = duplicated,
            emoji = "❤️",
            senderFbid = 111,
            fromViewer = true,
            remove = false,
        )
        assertEquals(
            listOf(
                MessageReaction("❤️", senderFbid = 111, isFromViewer = true),
                MessageReaction("👍", senderFbid = 222, isFromViewer = false),
            ),
            sameAsFirst,
        )
    }

    @Test
    fun deduplicateReactionsKeepsOnlyOneViewerReaction() {
        val duplicated = listOf(
            MessageReaction("❤️", senderFbid = 0, isFromViewer = true),
            MessageReaction("👍", senderFbid = 222, isFromViewer = false),
            MessageReaction("😂", senderFbid = 111, isFromViewer = true),
        )

        assertEquals(
            listOf(
                MessageReaction("👍", senderFbid = 222, isFromViewer = false),
                MessageReaction("😂", senderFbid = 111, isFromViewer = true),
            ),
            deduplicateReactions(duplicated),
        )
    }
}
