package com.goldrift.instadm.ui.chat

import com.goldrift.instadm.data.MessageEditEntry
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.REACTION_LOG_KIND
import com.goldrift.instadm.data.previousEditRevisions

/**
 * One reaction on a message. Instagram keeps at most one reaction per sender,
 * so a new emoji from the same sender replaces the previous one.
 */
data class MessageReaction(
    val emoji: String,
    val senderFbid: Long = 0,
    val isFromViewer: Boolean = false,
)

/** A display row of identical reactions, in first-seen order. */
data class ReactionGroup(
    val emoji: String,
    val count: Int,
    val fromViewer: Boolean,
)

/** Clumped summary of all reactions on a message, shown as a bubble corner overlay. */
data class ReactionBadgeSummary(
    val emojis: List<String>,
    val totalCount: Int,
    val fromViewer: Boolean,
) {
    /** True when duplicate reactions or 5+ distinct emojis need an explicit total count. */
    val showCount: Boolean get() = totalCount > emojis.size
}

/** One reaction paired with its reactor's display identity for the reactions menu. */
data class ResolvedReaction(
    val emoji: String,
    val name: String,
    val initials: String,
    val avatarUrl: String,
    val colorSeed: String,
    val isFromViewer: Boolean,
)

/** Instagram allows editing one of the viewer's messages for 15 minutes. */
const val EDIT_WINDOW_MS = 15 * 60_000L

/** Maximum text length accepted by the Go core for sends, edits, and new DMs. */
const val MAX_MESSAGE_LENGTH = 1000

/** Instagram caps pinned messages per conversation at 3. */
const val MAX_PINNED_MESSAGES = 3

/** True when pinning another message will replace the oldest existing pin. */
fun needsPinReplacementConfirmation(pinnedCount: Int, alreadyPinned: Boolean): Boolean =
    !alreadyPinned && pinnedCount >= MAX_PINNED_MESSAGES

// Activity kinds from the Go core; `admin-*` is the family fallback for any
// subtype the app does not know yet.
const val ADMIN_KIND = "admin"
const val ADMIN_GROUP_KIND = "admin-group"
const val ADMIN_RESTRICTED_KIND = "admin-restricted"
const val CALL_KIND = "call"

fun isAdminNoticeKind(kind: String): Boolean =
    kind == ADMIN_KIND || kind == CALL_KIND || kind.startsWith("$ADMIN_KIND-")

/** Instagram activity entries are notices, not messages the viewer can act on. */
fun ChatMessage.isAdminNotice(): Boolean = isAdminNoticeKind(kind)

fun ChatMessage.canReact(): Boolean = isServerMessage() && !isAdminNotice()

/**
 * Admin notices such as "Joined the chat" and the like/reaction activity logs
 * are entries Instagram does not let the viewer quote.
 */
fun ChatMessage.canReply(): Boolean =
    isServerMessage() && !isAdminNotice() && !isReactionLog()

fun ChatMessage.canPin(): Boolean =
    isServerMessage() && !isAdminNotice() && !isReactionLog()

/**
 * True when the viewer can forward this message to another conversation.
 * Admin notices, reaction logs, unsent/local rows, and view-once media are
 * excluded; the message must carry text, downloadable media, or a share URL.
 */
fun ChatMessage.canForward(): Boolean {
    if (!isServerMessage() || isAdminNotice() || isReactionLog()) return false
    if (media.any { it.isRestricted }) return false
    return forwardText(this).isNotBlank() || forwardableMedia(this).isNotEmpty()
}

/** Direct media attachments that can be downloaded and re-uploaded when forwarding. */
fun forwardableMedia(message: ChatMessage): List<MessageMedia> =
    message.media.filter { item ->
        !item.isRestricted &&
            !item.isLink &&
            !item.isMusic &&
            !item.isSharedMedia &&
            (item.localPath.isNotBlank() || item.fullUrl.isNotBlank())
    }

/**
 * Text payload to send when forwarding [message]: prefers the message's own
 * text, falling back to an HTTP(S) share URL on a reel/post/link card when
 * there is no direct attachment to re-upload.
 */
fun forwardText(message: ChatMessage): String {
    if (message.media.any { it.isRestricted }) return ""
    val trimmed = message.text.trim()
    if (trimmed.isNotEmpty()) return trimmed
    if (forwardableMedia(message).isNotEmpty()) return ""
    val shareUrl = message.media
        .asSequence()
        .map { it.targetUrl.ifBlank { if (it.isLink) it.url else "" }.trim() }
        .firstOrNull {
            it.startsWith("https://", ignoreCase = true) ||
                it.startsWith("http://", ignoreCase = true)
        }
    return shareUrl.orEmpty()
}

/**
 * Likes and reactions arrive as a reaction on the target message plus an
 * activity entry ("Liked a message", "Reacted ❤ to your message"). The
 * transcript hides the entry; inbox previews and notifications still show it.
 */
fun ChatMessage.isReactionLog(): Boolean = kind == REACTION_LOG_KIND

fun ChatMessage.canUnsend(): Boolean =
    sender == MessageSender.Me && isServerMessage() && !isAdminNotice()

fun ChatMessage.canEdit(nowMs: Long = System.currentTimeMillis()): Boolean =
    sender == MessageSender.Me &&
        isServerMessage() &&
        !isAdminNotice() &&
        text.isNotBlank() &&
        (timestampMs <= 0 || nowMs - timestampMs <= EDIT_WINDOW_MS)

fun ChatMessage.priorEditHistory(): List<MessageEditEntry> =
    if (isAdminNotice()) emptyList() else previousEditRevisions(text, editHistory)

fun ChatMessage.hasEditHistory(): Boolean = priorEditHistory().isNotEmpty()

fun ChatMessage.isEdited(): Boolean =
    !isAdminNotice() && (editedAt > 0L || editHistory.isNotEmpty())

enum class EditHistoryRole {
    Current,
    Revision,
    Original,
}

data class EditHistoryItem(
    val role: EditHistoryRole,
    val text: String,
    val timestampMs: Long = 0L,
    /** 1-based revision index for [EditHistoryRole.Revision] entries; 0 otherwise. */
    val revisionNumber: Int = 0,
)

/**
 * Builds the edit history timeline shown when the user opens a message's edit
 * history, ordered newest-first from the current text down to the original.
 */
fun buildEditHistoryTimeline(message: ChatMessage): List<EditHistoryItem> {
    val prior = message.priorEditHistory()
    if (prior.isEmpty()) return emptyList()
    val items = ArrayList<EditHistoryItem>(prior.size + 1)
    if (message.text.isNotBlank()) {
        items += EditHistoryItem(
            role = EditHistoryRole.Current,
            text = message.text,
            timestampMs = message.editedAt.takeIf { it > 0L } ?: message.timestampMs,
        )
    }
    for (index in prior.lastIndex downTo 0) {
        val entry = prior[index]
        val role = if (index == 0) EditHistoryRole.Original else EditHistoryRole.Revision
        items += EditHistoryItem(
            role = role,
            text = entry.text,
            timestampMs = entry.timestampMs,
            revisionNumber = if (role == EditHistoryRole.Revision) index else 0,
        )
    }
    return items
}

/** The text an edit would submit, or null when it is blank or leaves the message unchanged. */
fun editedText(message: ChatMessage, raw: String): String? {
    val text = raw.trim().take(MAX_MESSAGE_LENGTH)
    return text.takeIf { it.isNotEmpty() && it != message.text }
}

/** Reply targets for the text and media parts of one composer send. */
data class SendReplyTargets(
    val textReply: ChatMessage?,
    val mediaReply: ChatMessage?,
)

/**
 * Attaches an active reply target to the first outgoing message of a send:
 * the text message when present, otherwise the first staged attachment.
 */
fun assignSendReplies(
    hasText: Boolean,
    hasMedia: Boolean,
    reply: ChatMessage?,
): SendReplyTargets = when {
    reply == null -> SendReplyTargets(textReply = null, mediaReply = null)
    hasText -> SendReplyTargets(textReply = reply, mediaReply = null)
    hasMedia -> SendReplyTargets(textReply = null, mediaReply = reply)
    else -> SendReplyTargets(textReply = null, mediaReply = null)
}

fun ChatMessage.reactionGroups(): List<ReactionGroup> =
    reactions
        .filter { it.emoji.isNotBlank() }
        .groupBy { it.emoji }
        .map { (emoji, group) ->
            ReactionGroup(
                emoji = emoji,
                count = group.size,
                fromViewer = group.any { it.isFromViewer },
            )
        }

fun ChatMessage.reactionBadgeSummary(maxEmojis: Int = 4): ReactionBadgeSummary? {
    val valid = reactions.filter { it.emoji.isNotBlank() }
    if (valid.isEmpty()) return null
    val emojis = valid.map { it.emoji }.distinct().take(maxEmojis.coerceAtLeast(1))
    return ReactionBadgeSummary(
        emojis = emojis,
        totalCount = valid.size,
        fromViewer = valid.any { it.isFromViewer },
    )
}

/**
 * Resolves each reaction to its reactor's display identity, placing the
 * viewer's own reaction first so it is easy to find and remove.
 */
fun resolveMessageReactions(
    reactions: List<MessageReaction>,
    isGroup: Boolean,
    contact: Contact,
    participantsByFbid: Map<Long, ConversationParticipant>,
    viewerName: String,
    viewerAvatarUrl: String,
    viewerLabel: String = "You",
    unknownLabel: String = "Someone",
): List<ResolvedReaction> {
    val valid = reactions.filter { it.emoji.isNotBlank() }
    if (valid.isEmpty()) return emptyList()
    val viewerInitials = initialsOf(viewerName.ifBlank { viewerLabel })
    val viewerSeed = viewerName.ifBlank { viewerLabel }
    val (mine, others) = valid.partition { it.isFromViewer }
    return (mine + others).map { reaction ->
        if (reaction.isFromViewer) {
            ResolvedReaction(
                emoji = reaction.emoji,
                name = viewerLabel,
                initials = viewerInitials,
                avatarUrl = viewerAvatarUrl,
                colorSeed = viewerSeed,
                isFromViewer = true,
            )
        } else {
            val participant = if (reaction.senderFbid != 0L) {
                participantsByFbid[reaction.senderFbid]
            } else {
                null
            }
            when {
                participant != null -> {
                    val displayName = participant.displayName.ifBlank { unknownLabel }
                    ResolvedReaction(
                        emoji = reaction.emoji,
                        name = displayName,
                        initials = participant.initials.ifBlank { initialsOf(displayName) },
                        avatarUrl = participant.avatarUrl,
                        colorSeed = reaction.senderFbid.toString(),
                        isFromViewer = false,
                    )
                }

                !isGroup -> {
                    val displayName = contact.name.ifBlank { unknownLabel }
                    ResolvedReaction(
                        emoji = reaction.emoji,
                        name = displayName,
                        initials = contact.initials.ifBlank { initialsOf(displayName) },
                        avatarUrl = contact.avatarUrl,
                        colorSeed = contact.id.ifBlank { displayName },
                        isFromViewer = false,
                    )
                }

                else -> ResolvedReaction(
                    emoji = reaction.emoji,
                    name = unknownLabel,
                    initials = initialsOf(unknownLabel),
                    avatarUrl = "",
                    colorSeed = reaction.senderFbid.toString(),
                    isFromViewer = false,
                )
            }
        }
    }
}

/**
 * Applies one reaction event to a message list. Returns the same list instance
 * when nothing changed so Compose can skip recomposition.
 */
fun applyReactionToMessages(
    messages: List<ChatMessage>,
    messageId: String,
    emoji: String,
    senderFbid: Long,
    fromViewer: Boolean,
    remove: Boolean,
): List<ChatMessage> {
    if (messageId.isBlank() || emoji.isBlank()) return messages
    val index = messages.indexOfFirst { it.id == messageId }
    if (index < 0) return messages

    val message = messages[index]
    val reactions = applyReactionDelta(message.reactions, emoji, senderFbid, fromViewer, remove)
    if (reactions === message.reactions) return messages

    val updated = messages.toMutableList()
    updated[index] = message.copy(reactions = reactions)
    return updated
}

/**
 * Enforces Instagram's one-reaction-per-sender invariant, keeping the last
 * entry for the viewer and for each non-zero sender FBID.
 */
fun deduplicateReactions(reactions: List<MessageReaction>): List<MessageReaction> {
    if (reactions.size <= 1) return reactions
    var lastViewerIndex = -1
    val lastSenderIndex = HashMap<Long, Int>(reactions.size)
    reactions.forEachIndexed { index, reaction ->
        if (reaction.isFromViewer) {
            lastViewerIndex = index
        } else if (reaction.senderFbid != 0L) {
            lastSenderIndex[reaction.senderFbid] = index
        }
    }
    var changed = false
    val result = ArrayList<MessageReaction>(reactions.size)
    reactions.forEachIndexed { index, reaction ->
        val keep = when {
            reaction.isFromViewer -> index == lastViewerIndex
            reaction.senderFbid != 0L -> index == lastSenderIndex[reaction.senderFbid]
            else -> true
        }
        if (keep) {
            result += reaction
        } else {
            changed = true
        }
    }
    return if (changed) result else reactions
}

/**
 * Adds or removes one sender's reaction. An add replaces that sender's prior
 * emoji; a remove drops whatever that sender currently has.
 */
fun applyReactionDelta(
    reactions: List<MessageReaction>,
    emoji: String,
    senderFbid: Long,
    fromViewer: Boolean,
    remove: Boolean,
): List<MessageReaction> {
    if (emoji.isBlank()) return reactions
    // Without a sender FBID an incoming reaction cannot be attributed safely.
    if (!fromViewer && senderFbid == 0L) return reactions

    fun belongs(reaction: MessageReaction): Boolean =
        if (fromViewer) reaction.isFromViewer else reaction.senderFbid == senderFbid

    if (remove) {
        if (reactions.none(::belongs)) return reactions
        return reactions.filterNot(::belongs)
    }

    val matchCount = reactions.count(::belongs)
    val existing = reactions.indexOfFirst(::belongs)
    if (matchCount == 1 && reactions[existing].emoji == emoji) return reactions

    val reaction = MessageReaction(emoji, senderFbid, fromViewer)
    if (existing < 0) return reactions + reaction

    val updated = ArrayList<MessageReaction>(reactions.size - matchCount + 1)
    reactions.forEachIndexed { index, current ->
        when {
            index == existing -> updated += reaction
            !belongs(current) -> updated += current
        }
    }
    return updated
}

/**
 * Optimistically toggles the viewer's reaction. The second value is true when
 * the Go call should remove the emoji instead of adding it.
 */
fun toggleViewerReaction(
    message: ChatMessage,
    emoji: String,
): Pair<List<MessageReaction>, Boolean> {
    val remove = message.reactions.any { it.isFromViewer && it.emoji == emoji }
    val senderFbid = message.reactions.firstOrNull { it.isFromViewer }?.senderFbid ?: 0
    return applyReactionDelta(message.reactions, emoji, senderFbid, fromViewer = true, remove = remove) to remove
}

/** Puts the viewer's previous reaction back after a failed toggle. */
fun restoreViewerReaction(
    reactions: List<MessageReaction>,
    original: MessageReaction?,
): List<MessageReaction> {
    val withoutViewer = reactions.filterNot { it.isFromViewer }
    return if (original == null) withoutViewer else withoutViewer + original
}

/** Vertical placement result for the message actions popup relative to the bubble. */
data class MessagePopupPlacement(
    val y: Int,
    val belowAnchor: Boolean,
)

/**
 * Places the message actions popup cleanly below the bubble when room permits,
 * flips it above when near the bottom, and falls back to the side with more
 * vertical space when the bubble and popup together exceed the viewport.
 */
fun messagePopupPlacement(
    anchorTop: Int,
    anchorBottom: Int,
    popupHeight: Int,
    windowHeight: Int,
    topMargin: Int,
    bottomMargin: Int,
    gap: Int,
): MessagePopupPlacement {
    val maxY = (windowHeight - popupHeight - bottomMargin).coerceAtLeast(topMargin)
    val belowY = anchorBottom + gap
    val aboveY = anchorTop - popupHeight - gap
    if (belowY <= maxY) {
        return MessagePopupPlacement(y = belowY.coerceIn(topMargin, maxY), belowAnchor = true)
    }
    if (aboveY >= topMargin) {
        return MessagePopupPlacement(y = aboveY.coerceIn(topMargin, maxY), belowAnchor = false)
    }
    val spaceBelow = windowHeight - bottomMargin - anchorBottom - gap
    val spaceAbove = anchorTop - topMargin - gap
    return if (spaceBelow >= spaceAbove) {
        MessagePopupPlacement(y = belowY.coerceIn(topMargin, maxY), belowAnchor = true)
    } else {
        MessagePopupPlacement(y = aboveY.coerceIn(topMargin, maxY), belowAnchor = false)
    }
}
