package com.goldrift.instadm.ui.chat

import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.ReplySnapshot
import com.goldrift.instadm.data.db.AttachmentEntity
import com.goldrift.instadm.data.db.MessageEntity
import com.goldrift.instadm.data.db.MessageStatus
import com.goldrift.instadm.data.db.MessageWithMedia
import com.goldrift.instadm.data.db.ParticipantEntity
import com.goldrift.instadm.data.db.PinnedMessageEntity
import com.goldrift.instadm.data.db.ThreadEntity
import com.goldrift.instadm.data.db.ThreadWithParticipants
import com.goldrift.instadm.data.parseAdminUserIds
import com.goldrift.instadm.data.parseEditHistoryJson
import com.goldrift.instadm.data.parseMentionsJson
import com.goldrift.instadm.data.parseWaveform
import io.github.mikeyphw.instadmx.media.restrictedNotice
import java.util.Locale
import java.util.TimeZone

/**
 * Maps a persisted inbox row into the Compose model. Messages loaded earlier in
 * the process are carried over so a database update does not discard them.
 * [unreadCount] comes from the messages table, not the thread row, because it
 * needs the viewer's read watermark and the newest incoming message.
 */
fun ThreadWithParticipants.toConversation(
    previous: Conversation?,
    unreadCount: Int = 0,
): Conversation {
    val thread = this.thread
    val directNickname = if (thread.isGroup) {
        ""
    } else {
        participants.firstOrNull { !it.isViewer }?.nickname.orEmpty()
    }
    val name = directNickname.ifBlank {
        thread.title.ifBlank { participantTitle(participants) }
    }
    val adminIds = parseAdminUserIds(thread.adminUserIds).toSet()
    return Conversation(
        id = thread.id,
        contact = Contact(
            id = thread.id,
            name = name,
            initials = initialsOf(name),
            avatarUrl = thread.avatarUrl,
        ),
        messages = previous?.messages.orEmpty(),
        lastActivityMs = thread.lastActivityMs,
        preview = ConversationPreview(
            kind = thread.lastMessageKind,
            text = thread.lastMessageText,
            fromViewer = thread.lastMessageFromViewer,
            senderName = if (thread.isGroup) {
                participantName(participants, thread.lastMessageSenderFbid)
            } else {
                ""
            },
        ),
        isGroup = thread.isGroup,
        participants = participants.filterNot { it.isViewer }.map { participant ->
            val accountName = participant.name.ifBlank { participant.username }
            ConversationParticipant(
                fbid = participant.fbid,
                name = accountName,
                initials = initialsOf(participant.nickname.ifBlank { accountName }),
                avatarUrl = participant.avatarUrl,
                igId = participant.igUserId,
                username = participant.username,
                nickname = participant.nickname,
                isAdmin = participant.igUserId.isNotBlank() && participant.igUserId in adminIds,
            )
        },
        viewerIsAdmin = thread.viewerIsAdmin,
        messagesLoaded = previous?.messagesLoaded ?: false,
        threadFbid = thread.threadFbid,
        threadKey = thread.threadKey,
        longThreadId = thread.longThreadId,
        systemFolder = thread.systemFolder,
        messagesSyncedAt = thread.messagesSyncedAt,
        hasMoreOlder = thread.hasMoreOlder,
        oldestCursor = thread.oldestCursor,
        isLoadingOlder = previous?.isLoadingOlder ?: false,
        olderError = previous?.olderError ?: false,
        unreadCount = unreadCount,
        markedUnread = thread.markedUnread,
        isMuted = thread.isMuted,
        isPinned = thread.isPinned,
        pinnedMessages = previous?.pinnedMessages.orEmpty(),
        chatThemeId = thread.chatThemeId,
        chatTheme = parseStoredChatTheme(thread.chatThemeJson),
    )
}

fun PinnedMessageEntity.toPinnedMessage(): PinnedMessage = PinnedMessage(
    messageId = messageId,
    text = text,
    sender = if (isFromViewer) MessageSender.Me else MessageSender.Them,
    senderFbid = senderFbid,
    senderName = senderName,
    timestamp = if (timestampMs > 0) formatMessageTime(timestampMs) else "",
    timestampMs = timestampMs,
    kind = kind,
    mediaCount = mediaCount,
)

/** Maps a persisted message and its media into the Compose model. */
fun MessageWithMedia.toChatMessage(): ChatMessage = ChatMessage(
    id = message.id,
    text = message.text,
    sender = if (message.isFromViewer) MessageSender.Me else MessageSender.Them,
    timestamp = formatMessageTime(message.timestampMs),
    timestampMs = message.timestampMs,
    kind = message.kind,
    seen = message.seen,
    pending = message.status == MessageStatus.PENDING ||
        message.status == MessageStatus.SENDING,
    failed = message.status == MessageStatus.FAILED,
    senderFbid = message.senderFbid,
    senderName = message.senderName,
    media = attachments.sortedBy { it.partIndex }.map { it.toMessageMedia() },
    reactions = deduplicateReactions(
        reactions
            .sortedBy { it.timestampMs }
            .map {
                MessageReaction(
                    emoji = it.emoji,
                    senderFbid = it.senderFbid,
                    isFromViewer = it.isFromViewer,
                )
            },
    ),
    reply = message.replySnapshot(),
    offlineThreadingId = message.otid,
    mentions = parseMentionsJson(message.mentionsJson),
    editedAt = message.editedAt,
    editHistory = parseEditHistoryJson(message.editHistoryJson),
    isForwarded = message.isForwarded,
)

private fun MessageEntity.replySnapshot(): ReplySnapshot? {
    if (replyToId.isBlank() && replyToText.isBlank()) return null
    return ReplySnapshot(
        id = replyToId,
        text = replyToText,
        senderName = replyToSender,
        isFromViewer = replyToIsFromViewer,
        kind = replyToKind,
        mediaCount = replyToMediaCount,
    )
}

/** Snapshots a loaded message so the composer and outbox can quote it. */
fun ChatMessage.toReplySnapshot(senderNameOverride: String = ""): ReplySnapshot = ReplySnapshot(
    id = id,
    text = text,
    senderName = senderNameOverride.ifBlank { senderName },
    isFromViewer = sender == MessageSender.Me,
    kind = kind,
    mediaCount = media.size,
)

internal fun AttachmentEntity.toMessageMedia(): MessageMedia = restrictedNotice().let { safe ->
    MessageMedia(
        type = safe.kind,
        url = safe.url,
        previewUrl = safe.previewUrl,
        width = safe.width,
        height = safe.height,
        durationMs = safe.durationMs.toInt(),
        partIndex = safe.partIndex,
        localPath = safe.localPath,
        waveform = parseWaveform(safe.waveform),
        attachmentFbid = safe.remoteFbid,
        transcript = safe.transcript.orEmpty(),
        viewOnce = safe.viewOnce,
        viewMode = safe.viewMode,
        targetId = safe.targetId,
        shortcode = safe.shortcode,
        targetUrl = safe.targetUrl,
        title = safe.title,
        subtitle = safe.subtitle,
    )
}

internal const val UNKNOWN_CONVERSATION_TITLE = "(unknown)"

/** Display name of a group participant, used to attribute the newest message. */
private fun participantName(participants: List<ParticipantEntity>, fbid: Long): String {
    if (fbid == 0L) return ""
    return participants.firstOrNull { it.fbid == fbid && !it.isViewer }
        ?.let { it.nickname.ifBlank { it.name.ifBlank { it.username } } }
        .orEmpty()
}

private fun participantTitle(participants: List<ParticipantEntity>): String {
    val names = participants
        .filterNot { it.isViewer }
        .map { it.nickname.ifBlank { it.name.ifBlank { it.username } } }
        .filter { it.isNotBlank() }
    return if (names.isEmpty()) UNKNOWN_CONVERSATION_TITLE else names.joinToString(", ")
}

fun formatMessageTime(milliseconds: Long): String {
    if (milliseconds <= 0) return currentTimeLabel()
    return formatDatePattern("h:mm a", milliseconds)
}

fun formatInboxTime(
    milliseconds: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    if (milliseconds <= 0) return ""
    val pattern = if (calendarDaysBetween(milliseconds, nowMs, zone) == 0L) "h:mm a" else "MMM d"
    return formatDatePattern(pattern, milliseconds, zone, locale)
}

/**
 * Whether another older inbox page can be fetched. A page without a cursor
 * cannot be followed, so it never claims more: paging would loop on it.
 */
internal fun hasOlderConversations(cursor: String, hasNextPage: Boolean): Boolean =
    hasNextPage && cursor.isNotBlank()
