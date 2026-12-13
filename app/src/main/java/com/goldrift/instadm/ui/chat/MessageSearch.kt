package com.goldrift.instadm.ui.chat

import java.util.Locale

/** One hit from messages found by the local index or already in memory. */
data class MessageSearchResult(
    val threadId: String,
    val conversationName: String,
    val isGroup: Boolean,
    val contact: Contact,
    val participants: List<ConversationParticipant>,
    val messageId: String,
    val text: String,
    val sender: MessageSender,
    val senderName: String,
    val timestampMs: Long,
)

/** A message paired with the conversation that supplies its display context. */
data class IndexedMessageHit(
    val conversation: Conversation,
    val message: ChatMessage,
)

/** Keeps a search bounded when a query matches many cached messages. */
internal const val MAX_MESSAGE_SEARCH_RESULTS = 50

private val FTS_TOKENS = Regex("[\\p{L}\\p{N}]+")

/** Collapses whitespace and case so a typed fragment matches stored text. */
internal fun normalizeMessageQuery(query: String): String =
    query.trim().lowercase(Locale.ROOT)

/** Builds a prefix MATCH expression for the FTS4 table, or null without a token. */
internal fun ftsMatchQuery(query: String): String? {
    val tokens = FTS_TOKENS.findAll(query.lowercase(Locale.ROOT))
        .map { "\"${it.value}*\"" }
        .joinToString(" ")
    return tokens.takeIf { it.isNotEmpty() }
}

/** Searches messages already loaded into the inbox's conversations. */
fun searchStoredMessages(
    conversations: List<Conversation>,
    query: String,
    limit: Int = MAX_MESSAGE_SEARCH_RESULTS,
): List<MessageSearchResult> = searchIndexedMessages(
    hits = conversations.flatMap { conversation ->
        conversation.messages.map { IndexedMessageHit(conversation, it) }
    },
    query = query,
    limit = limit,
)

/** Projects indexed hits into results without changing the case-insensitive contract. */
fun searchIndexedMessages(
    hits: List<IndexedMessageHit>,
    query: String,
    limit: Int = MAX_MESSAGE_SEARCH_RESULTS,
): List<MessageSearchResult> {
    val needle = normalizeMessageQuery(query)
    if (needle.isEmpty() || limit <= 0) return emptyList()
    return buildList {
        for (hit in hits) {
            val conversation = hit.conversation
            val message = hit.message
            val text = message.text.trim()
            if (text.isEmpty() || !normalizeMessageQuery(text).contains(needle)) continue
            add(
                MessageSearchResult(
                    threadId = conversation.id,
                    conversationName = conversation.contact.name,
                    isGroup = conversation.isGroup,
                    contact = conversation.contact,
                    participants = conversation.participants,
                    messageId = message.id,
                    text = text,
                    sender = message.sender,
                    senderName = if (message.sender == MessageSender.Me) {
                        message.senderName
                    } else {
                        // Search labels senders by account name, not their chat nickname.
                        conversation.participants.firstOrNull { it.fbid == message.senderFbid }?.name
                            ?.takeIf { it.isNotBlank() }
                            ?: message.senderName.ifBlank { conversation.contact.name }
                    },
                    timestampMs = message.timestampMs,
                ),
            )
        }
    }
        .sortedByDescending { it.timestampMs }
        .take(limit)
}
