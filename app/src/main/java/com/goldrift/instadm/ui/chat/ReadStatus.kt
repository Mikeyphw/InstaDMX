package com.goldrift.instadm.ui.chat

/**
 * Group members whose read receipt covers [message], in participant order. A
 * member without a watermark has not read it, and the viewer is never in
 * [participants], so their own receipt cannot show up as a seen avatar.
 */
fun seenByParticipants(
    message: ChatMessage,
    participants: List<ConversationParticipant>,
    watermarks: Map<Long, Long>,
): List<ConversationParticipant> {
    if (message.timestampMs <= 0) return emptyList()
    return participants.filter { (watermarks[it.fbid] ?: 0L) >= message.timestampMs }
}

/**
 * Whether the viewer's read should be sent to Instagram. Hiding receipts stops
 * the receipt for merely opening a chat, but a reply still publishes it so the
 * server never sees a sent message after an unseen one.
 */
fun shouldPublishReadReceipt(receiptsEnabled: Boolean, fromSend: Boolean): Boolean =
    receiptsEnabled || fromSend

/** Message requests must be accepted before they are marked read. */
internal val READ_REQUEST_FOLDERS = setOf("PENDING", "SPAM")

/** A read request folder takes no receipt at all, not even the one a reply would publish. */
fun publishesReadReceipt(folder: String, receiptsEnabled: Boolean, fromSend: Boolean): Boolean =
    folder !in READ_REQUEST_FOLDERS && shouldPublishReadReceipt(receiptsEnabled, fromSend)

/**
 * Applies another participant's read watermark to an open thread. A message the
 * viewer sent is "seen" once a participant's watermark reaches its timestamp.
 * Receipts from the viewer only mean the viewer has read the thread, so they
 * never produce seen ticks.
 */
fun applyReadReceiptToMessages(
    messages: List<ChatMessage>,
    watermarkMs: Long,
    fromViewer: Boolean,
): List<ChatMessage> {
    if (watermarkMs <= 0 || fromViewer) return messages

    var changed = false
    val updated = messages.map { message ->
        if (message.sender == MessageSender.Me &&
            message.timestampMs in 1..watermarkMs &&
            !message.seen
        ) {
            changed = true
            message.copy(seen = true)
        } else {
            message
        }
    }
    return if (changed) updated else messages
}

/**
 * The message that owns the persistent sent/seen receipt: the newest non-admin
 * message, and only while the viewer sent it. An incoming message after it
 * already proves the other side read everything before, so the receipt is
 * hidden until the viewer sends again. Activity notices are receipts for the
 * thread, not messages, so they neither own nor clear the receipt.
 */
fun readReceiptOwnerId(messages: List<ChatMessage>): String? =
    messages.lastOrNull { !it.isAdminNotice() }
        ?.takeIf { it.sender == MessageSender.Me }
        ?.id

/**
 * Whether this bubble shows the sent/seen read receipt. Only the newest
 * message, while it is an outgoing non-admin message, displays a receipt.
 */
fun ChatMessage.showsReadReceipt(ownerId: String?): Boolean =
    sender == MessageSender.Me && !isAdminNotice() && id == ownerId

/**
 * Whether tapping this bubble can reveal its timestamp. Any non-admin message
 * with a known timestamp or formatted time label supports tap-to-reveal.
 */
fun ChatMessage.canRevealTimestamp(): Boolean =
    !isAdminNotice() && (timestampMs > 0 || timestamp.isNotBlank())

/**
 * True when mark-read can target this message. Optimistic sends and mapped
 * messages without a server ID must not be sent to the protocol mutation, and
 * the viewer's own messages are already read.
 */
fun ChatMessage.canMarkRead(): Boolean =
    sender == MessageSender.Them && isServerMessage()

/**
 * The message a read receipt should name: the trimmed explicit id, resolved
 * against the transcript, and otherwise the newest incoming server message. An
 * explicit id the transcript no longer shows is still sent, because the server
 * already knows the message; blank means no receipt can be named, so none is
 * sent.
 */
fun readReceiptTarget(messages: List<ChatMessage>, explicitMessageId: String): String {
    val explicit = explicitMessageId.trim()
    val targetMessage = if (explicit.isNotBlank()) {
        messages.firstOrNull { it.id == explicit }
    } else {
        messages.lastOrNull { it.canMarkRead() }
    }
    return targetMessage?.id?.takeIf { it.isNotBlank() } ?: explicit
}

/**
 * Whether viewing the chat should mark it read. A visible target can name a
 * receipt; an unread count alone covers hidden activity rows, which the
 * transcript never shows and a receipt never names.
 */
fun shouldMarkReadOnView(visibleTargetId: String, unreadCount: Int): Boolean =
    visibleTargetId.isNotBlank() || unreadCount > 0

/**
 * Local read watermark for a thread Instagram will not accept a viewer receipt
 * for, such as a message request. The newest incoming message is what the user
 * has seen, and it is only used to clear the inbox badge.
 */
fun requestReadWatermark(messages: List<ChatMessage>): Long =
    messages.lastOrNull { it.sender == MessageSender.Them && it.timestampMs > 0 }
        ?.timestampMs
        ?: 0L
