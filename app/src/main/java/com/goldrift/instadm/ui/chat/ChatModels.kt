package com.goldrift.instadm.ui.chat

import com.goldrift.instadm.data.MessageEditEntry
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.MessageMention
import com.goldrift.instadm.data.ReplySnapshot
import com.goldrift.instadm.ui.search.SearchUser
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

enum class MessageSender { Me, Them }

/** A person the user can exchange direct messages with. */
data class Contact(
    val id: String,
    val name: String,
    val initials: String,
    /** Profile picture URL; empty when Instagram has none. */
    val avatarUrl: String = "",
)

/** A group member whose picture can appear in the conversation avatar. */
data class ConversationParticipant(
    val fbid: Long,
    val name: String,
    val initials: String,
    val avatarUrl: String = "",
    /** Instagram user ID; realtime events name people by this, not by FBID. */
    val igId: String = "",
    /** Instagram handle without leading `@`, used for mention autocomplete. */
    val username: String = "",
    /** Chat-specific nickname from Instagram; empty when none is set. */
    val nickname: String = "",
    /** True when this participant holds admin permissions in the group. */
    val isAdmin: Boolean = false,
) {
    /** Name shown inside this chat: the nickname when set, else the account name. */
    val displayName: String get() = nickname.ifBlank { name.ifBlank { username } }

    /**
     * Secondary line under [displayName] in member and mention lists: shows the
     * account name alongside `@username` when a nickname hides the real name.
     */
    val supportingLabel: String
        get() {
            val account = name.trim().takeIf {
                it.isNotEmpty() && !it.equals(displayName, ignoreCase = true)
            }
            val handle = username.trim().takeIf {
                it.isNotEmpty() && !it.equals(displayName, ignoreCase = true)
            }?.let { "@$it" }
            return listOfNotNull(account, handle).joinToString(" · ")
        }
}

/** Presence status value Instagram sends for a user who is active now. */
internal const val PRESENCE_STATUS_ACTIVE = 2

/** Latest presence for one user. Ephemeral: Instagram pushes it live and never persists it. */
data class UserPresence(
    val status: Int,
    val lastActiveSeconds: Long,
) {
    val isActive: Boolean get() = status == PRESENCE_STATUS_ACTIVE
}

/** How the chat header describes a direct participant's presence. */
sealed interface ActiveLabel {
    data object Now : ActiveLabel
    data class Minutes(val minutes: Int) : ActiveLabel
    data class Hours(val hours: Int) : ActiveLabel
}

/**
 * Label for [presence] at [nowMs], or null when nothing should show: an
 * active user reads "Active now", a recent one "Active X ago", and anyone
 * inactive for a day or more shows nothing, like the web client.
 */
internal fun activeLabel(presence: UserPresence, nowMs: Long): ActiveLabel? {
    if (presence.isActive) return ActiveLabel.Now
    val lastSeconds = presence.lastActiveSeconds
    if (lastSeconds <= 0) return null
    val ageMs = nowMs - lastSeconds * 1_000
    if (ageMs < 45_000) return ActiveLabel.Now
    val ageMinutes = ageMs / 60_000
    return when {
        ageMinutes < 60 -> ActiveLabel.Minutes(ageMinutes.toInt().coerceAtLeast(1))
        ageMinutes < 24 * 60 -> ActiveLabel.Hours((ageMinutes / 60).toInt())
        else -> null
    }
}

/** System folder shown in the inbox switcher. */
enum class InboxFolder(val protocolName: String) {
    Inbox("INBOX"),
    Requests("PENDING"),
    Spam("SPAM"),
}

/** A single DM thread shown in the inbox. */
data class Conversation(
    val id: String,
    val contact: Contact,
    val messages: List<ChatMessage> = emptyList(),
    val lastActivityMs: Long = 0,
    /** Mailbox stub for threads whose messages are not loaded yet. */
    val preview: ConversationPreview = ConversationPreview(),
    val isGroup: Boolean = false,
    /** Other members, excluding the viewer; used for the group avatar collage. */
    val participants: List<ConversationParticipant> = emptyList(),
    /** Participant FBID to read watermark, used for the group seen avatars. */
    val seenWatermarks: Map<Long, Long> = emptyMap(),
    /** True when the logged-in account has admin permissions in this group. */
    val viewerIsAdmin: Boolean = false,
    val messagesLoaded: Boolean = false,
    val threadFbid: String = "",
    /** Numeric thread key used as the target FBID for `@everyone` commands. */
    val threadKey: Long = 0L,
    /** Instagram's long thread ID (`thread_id`), needed for read receipts. */
    val longThreadId: String = "",
    val systemFolder: String = "",
    /** When the newest page was fetched; 0 means it was never loaded. */
    val messagesSyncedAt: Long = 0,
    /** True while Instagram reports more messages older than [oldestCursor]. */
    val hasMoreOlder: Boolean = false,
    /** Cursor for the next older page; blank until the newest page is loaded. */
    val oldestCursor: String = "",
    val isLoadingOlder: Boolean = false,
    /** A failed older-page fetch; automatic paging pauses until the user retries. */
    val olderError: Boolean = false,
    /** Incoming messages newer than the viewer's read watermark. */
    val unreadCount: Int = 0,
    /** Instagram's own mark-unread flag, shown as a dot when nothing is cached. */
    val markedUnread: Boolean = false,
    /** True while notifications and in-app banners are silenced for this thread. */
    val isMuted: Boolean = false,
    /** True when this thread is pinned to the top of the inbox. */
    val isPinned: Boolean = false,
    /**
     * Recipient FBID of a chat opened from search that has no thread yet. The
     * thread is created by the first message, so this chat stays out of the
     * inbox until then.
     */
    val draftRecipientFbid: String = "",
    /** Messages pinned in this conversation, in display order. */
    val pinnedMessages: List<PinnedMessage> = emptyList(),
    /** Instagram's active chat theme ID; empty when no theme is set. */
    val chatThemeId: String = "",
    /** Cached resolved theme colors and background for this chat. */
    val chatTheme: ChatTheme? = null,
) {
    /** Whether the inbox row should stand out as having unseen messages. */
    val hasUnread: Boolean get() = unreadCount > 0 || markedUnread

    /** True when the thread is still in the pending message requests or spam folder. */
    val isMessageRequest: Boolean get() = systemFolder in READ_REQUEST_FOLDERS

    /** True when Instagram filtered this message request as spam. */
    val isSpamRequest: Boolean get() = systemFolder == InboxFolder.Spam.protocolName
}

/** True when group membership actions (add, remove, leave) apply to this conversation. */
fun Conversation.canManageMembership(): Boolean =
    isGroup && draftRecipientFbid.isBlank()

/** True when this conversation has a real thread whose theme can be changed. */
fun Conversation.canCustomizeTheme(): Boolean =
    draftRecipientFbid.isBlank() && threadFbid.isNotBlank() && longThreadId.isNotBlank()

/** The account a direct conversation row can block. */
data class BlockTarget(
    val igId: String,
    val fbid: Long,
    val name: String,
    val username: String,
    val avatarUrl: String,
)

/** An account listed under the account menu's blocked users. */
data class BlockedUser(
    val igId: String,
    val fbid: Long,
    val name: String,
    val username: String,
    val avatarUrl: String,
    val blockedAt: Long,
)

/**
 * Resolves the other account in a direct conversation. Groups and draft chats
 * opened from search cannot be blocked from the inbox row.
 */
fun Conversation.blockTarget(): BlockTarget? {
    if (isGroup || draftRecipientFbid.isNotBlank()) return null
    val participant = participants.firstOrNull { it.igId.isNotBlank() } ?: return null
    return BlockTarget(
        igId = participant.igId,
        fbid = participant.fbid,
        name = participant.name.ifBlank { participant.username },
        username = participant.username,
        avatarUrl = participant.avatarUrl,
    )
}

/** True when mute/unmute applies to this conversation (drafts have no server thread yet). */
fun Conversation.canToggleMute(): Boolean =
    draftRecipientFbid.isBlank()

/** Keeps pinned threads on top, ordered newest activity first within each group. */
fun List<Conversation>.sortedForInbox(): List<Conversation> =
    sortedWith(
        compareByDescending<Conversation> { it.isPinned }
            .thenByDescending { it.lastActivityMs },
    )

/** Preset mute durations matching Instagram's `mute_seconds` contract (-1 = forever, 0 = unmute). */
enum class MuteDuration(val seconds: Int) {
    OneHour(3_600),
    EightHours(28_800),
    TwentyFourHours(86_400),
    Forever(-1),
}

const val UNMUTE_SECONDS = 0

/**
 * True when the viewer can remove [target] from a group. Instagram enforces
 * admin permissions for removals and requires the target's IG user ID.
 */
fun canRemoveMember(
    isGroup: Boolean,
    viewerIsAdmin: Boolean,
    target: ConversationParticipant,
): Boolean = isGroup && viewerIsAdmin && target.igId.isNotBlank()

/** Instagram creates a group only with at least two other accounts. */
internal const val GROUP_MIN_RECIPIENTS = 2

/** Instagram's cap on accounts picked while creating a group. */
internal const val GROUP_MAX_RECIPIENTS = 250

/** True when a group creation pick has enough recipients and stays under Instagram's cap. */
fun isGroupRecipientCountValid(count: Int): Boolean =
    count in GROUP_MIN_RECIPIENTS..GROUP_MAX_RECIPIENTS

/**
 * True when the caller asked for a group name but Instagram did not store it.
 * [titleApplied] is null when the response omits the field, which is not a failure.
 */
fun groupTitleWasRejected(
    requestedTitle: String,
    titleApplied: Boolean?,
    titleError: String,
): Boolean = requestedTitle.isNotBlank() &&
    (titleError.isNotBlank() || titleApplied == false)

/**
 * True when the viewer can promote or demote [target] in a group. Instagram
 * enforces admin permissions and needs the target's IG user ID.
 */
fun canChangeAdminRole(
    isGroup: Boolean,
    viewerIsAdmin: Boolean,
    target: ConversationParticipant,
): Boolean = isGroup && viewerIsAdmin && target.igId.isNotBlank()

/** True when [candidate] is already the viewer or an active participant in the group. */
fun isAlreadyGroupMember(
    candidate: SearchUser,
    participants: List<ConversationParticipant>,
    viewerFbid: Long,
    viewerIgId: String,
): Boolean {
    val candidateIgId = candidate.igId.trim()
    val candidateFbid = candidate.fbid.trim().toLongOrNull() ?: 0L
    if (candidateIgId.isNotEmpty() && candidateIgId == viewerIgId.trim()) return true
    if (candidateFbid != 0L && candidateFbid == viewerFbid) return true
    return participants.any { participant ->
        (candidateIgId.isNotEmpty() && participant.igId == candidateIgId) ||
            (candidateFbid != 0L && participant.fbid == candidateFbid)
    }
}

/** Returns a copy of this conversation with the matching participant removed. */
fun Conversation.withoutParticipant(userIgId: String = "", userFbid: Long = 0L): Conversation {
    val trimmedIgId = userIgId.trim()
    if (trimmedIgId.isEmpty() && userFbid == 0L) return this
    val remaining = participants.filterNot { participant ->
        (trimmedIgId.isNotEmpty() && participant.igId == trimmedIgId) ||
            (userFbid != 0L && participant.fbid == userFbid)
    }
    return if (remaining.size == participants.size) this else copy(participants = remaining)
}

/**
 * Display name for another participant's message or pin inside this chat.
 * Prefers the participant's current chat nickname (or the direct thread's
 * title, which carries the direct nickname) over a cached account name.
 */
fun Conversation.senderDisplayName(
    senderFbid: Long,
    fallbackName: String = "",
): String {
    if (senderFbid != 0L) {
        participants.firstOrNull { it.fbid == senderFbid }
            ?.displayName
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
    }
    if (!isGroup) {
        contact.name
            .takeIf { it.isNotBlank() && it != UNKNOWN_CONVERSATION_TITLE }
            ?.let { return it }
    }
    return fallbackName.trim()
}

/** Returns a copy of this conversation with [added] merged into [participants]. */
fun Conversation.withAddedParticipants(
    added: List<ConversationParticipant>,
    title: String = "",
): Conversation {
    if (added.isEmpty() && title.isBlank()) return this
    val merged = LinkedHashMap<String, ConversationParticipant>(participants.size + added.size)
    for (participant in participants) {
        val key = participant.igId.ifBlank { "fbid:${participant.fbid}" }
        merged[key] = participant
    }
    for (participant in added) {
        val key = participant.igId.ifBlank { "fbid:${participant.fbid}" }
        val existing = merged[key]
        merged[key] = if (existing != null) {
            participant.copy(
                isAdmin = existing.isAdmin || participant.isAdmin,
                nickname = participant.nickname.ifBlank { existing.nickname },
            )
        } else {
            participant
        }
    }
    val nextContact = if (title.isNotBlank()) {
        val trimmed = title.trim()
        contact.copy(name = trimmed, initials = initialsOf(trimmed))
    } else {
        contact
    }
    return copy(contact = nextContact, participants = merged.values.toList())
}

/** Admin IG user IDs for a group, including the viewer when they are an admin. */
fun Conversation.adminIgIds(viewerIgId: String): List<String> {
    val ids = LinkedHashSet<String>()
    for (participant in participants) {
        if (participant.isAdmin && participant.igId.isNotBlank()) ids += participant.igId
    }
    val viewer = viewerIgId.trim()
    if (viewerIsAdmin && viewer.isNotEmpty()) ids += viewer
    return ids.toList()
}

/**
 * Outcome of a group creation request. A non-blank [threadId] means the group
 * exists; [error] then describes a problem such as a rejected title. With no
 * thread ID, [error] is the failure that stopped creation.
 */
data class GroupCreationResult(
    val threadId: String = "",
    val error: String = "",
)

/** Returns a copy of this conversation renamed to [title]. */
fun Conversation.withTitle(title: String): Conversation {
    val trimmed = title.trim()
    if (trimmed.isEmpty() || trimmed == contact.name) return this
    return copy(contact = contact.copy(name = trimmed, initials = initialsOf(trimmed)))
}

/** Returns a copy of this conversation with one participant's admin flag changed. */
fun Conversation.withParticipantAdmin(igId: String, isAdmin: Boolean): Conversation {
    val trimmed = igId.trim()
    if (trimmed.isEmpty()) return this
    var changed = false
    val updated = participants.map { participant ->
        if (participant.igId == trimmed && participant.isAdmin != isAdmin) {
            changed = true
            participant.copy(isAdmin = isAdmin)
        } else {
            participant
        }
    }
    return if (changed) copy(participants = updated) else this
}

/** A message pinned in a DM, shown in the pinned messages sheet. */
data class PinnedMessage(
    val messageId: String,
    val text: String,
    val sender: MessageSender,
    val senderFbid: Long = 0L,
    val senderName: String = "",
    val timestamp: String = "",
    val timestampMs: Long = 0,
    val kind: String = "",
    val mediaCount: Int = 0,
)

data class ChatMessage(
    val id: String,
    val text: String,
    val sender: MessageSender,
    val timestamp: String,
    val timestampMs: Long = 0,
    /** Content kind, used by inbox previews (`text`, `image`, `video`, ...). */
    val kind: String = "",
    val seen: Boolean = false,
    val pending: Boolean = false,
    val failed: Boolean = false,
    /** FBID of the participant who sent an incoming message (0 for the viewer). */
    val senderFbid: Long = 0,
    /** Display name of an incoming sender, for the bubble avatar fallback. */
    val senderName: String = "",
    val media: List<MessageMedia> = emptyList(),
    val reactions: List<MessageReaction> = emptyList(),
    /** Quoted message when this message is a reply. */
    val reply: ReplySnapshot? = null,
    /** Local preview for media that has not reached the server yet. */
    val localMedia: PendingMedia? = null,
    /** Offline threading ID used to match the realtime echo of a send. */
    val offlineThreadingId: String = "",
    /** True when this message is currently pinned in the conversation. */
    val isPinned: Boolean = false,
    /** Normalized mention spans inside [text], in UTF-16 code units. */
    val mentions: List<MessageMention> = emptyList(),
    /** Epoch ms of the most recent edit, or 0 when unedited. */
    val editedAt: Long = 0,
    /** Recorded prior revisions from Instagram's edit history, oldest first. */
    val editHistory: List<MessageEditEntry> = emptyList(),
    /** True when Instagram flagged this message as forwarded. */
    val isForwarded: Boolean = false,
)

/**
 * A picked attachment shown optimistically in an outgoing bubble. The content
 * URI stays readable for the lifetime of the activity, which is long enough for
 * the upload and a retry.
 */
data class PendingMedia(
    val uri: String,
    val kind: String,
    val fileName: String,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Int = 0,
) {
    val aspectRatio: Float
        get() {
            if (width <= 0 || height <= 0) return 1f
            return (width.toFloat() / height.toFloat()).coerceIn(0.6f, 1.8f)
        }
}


/** True for a message Instagram has assigned an ID to. */
fun ChatMessage.isServerMessage(): Boolean =
    !pending &&
        id.isNotBlank() &&
        !id.startsWith("local:") &&
        !id.startsWith("local-") &&
        !id.startsWith("message-")

/** Fixed demo conversations used by Compose previews. */
fun sampleConversations(now: Long = System.currentTimeMillis()): List<Conversation> = listOf(
    Conversation(
        id = "maya",
        contact = Contact(id = "maya", name = "Maya Chen", initials = "MC"),
        messages = listOf(
            message("maya-1", "hey! are we still on for tonight?", MessageSender.Them, now, 18),
            message("maya-2", "absolutely. I found that little place on 5th", MessageSender.Me, now, 17, seen = true),
            message("maya-3", "the one with the string lights?", MessageSender.Them, now, 16),
            message(
                id = "maya-4",
                text = "that's the one ✨",
                sender = MessageSender.Me,
                now = now,
                minutesAgo = 15,
                seen = true,
                reactions = listOf(MessageReaction("❤️", isFromViewer = true)),
            ),
            message("maya-5", "perfect. 8pm?", MessageSender.Them, now, 14),
            message("maya-6", "I'll be there", MessageSender.Me, now, 13, seen = true),
        ),
        lastActivityMs = now - 13 * 60_000L,
        messagesLoaded = true,
    ),
    Conversation(
        id = "dev",
        contact = Contact(id = "dev", name = "Dev Patel", initials = "DP"),
        messages = listOf(
            message("dev-101", "did you get a chance to look at the deck?", MessageSender.Them, now, 42),
            message("dev-102", "skimming it now — the intro slide is great", MessageSender.Me, now, 40, seen = true),
            message("dev-103", "awesome, ping me with notes", MessageSender.Them, now, 38),
            message("dev-104", "", MessageSender.Them, now, 37, kind = "image"),
        ),
        lastActivityMs = now - 37 * 60_000L,
        messagesLoaded = true,
        unreadCount = 2,
    ),
    Conversation(
        id = "sofia",
        contact = Contact(id = "sofia", name = "Sofia Rossi", initials = "SR"),
        messages = listOf(
            message("sofia-201", "the photos came out so good 📸", MessageSender.Me, now, 95, seen = true),
            message("sofia-202", "right?? the light was perfect", MessageSender.Them, now, 92),
            message("sofia-203", "sending you the raws tonight", MessageSender.Me, now, 90, seen = true),
            message("sofia-204", "you're the best", MessageSender.Them, now, 88),
        ),
        lastActivityMs = now - 88 * 60_000L,
        messagesLoaded = true,
    ),
    Conversation(
        id = "liam",
        contact = Contact(id = "liam", name = "Liam O'Brien", initials = "LO"),
        messages = listOf(
            message("liam-301", "running 10 late, sorry!", MessageSender.Them, now, 180),
            message("liam-302", "no worries, got us a table", MessageSender.Me, now, 178, seen = true),
            message("liam-303", "you're a legend", MessageSender.Them, now, 175),
        ),
        lastActivityMs = now - 175 * 60_000L,
        messagesLoaded = true,
    ),
)

private fun message(
    id: String,
    text: String,
    sender: MessageSender,
    now: Long,
    minutesAgo: Int,
    kind: String = "",
    seen: Boolean = false,
    reactions: List<MessageReaction> = emptyList(),
): ChatMessage = ChatMessage(
    id = id,
    text = text,
    sender = sender,
    timestamp = timeLabel(now, minutesAgo),
    timestampMs = now - minutesAgo * 60_000L,
    kind = kind,
    seen = seen,
    reactions = reactions,
)

private class DateFormatCache {
    private val patterns = HashMap<String, SimpleDateFormat>()
    private val mediumDates = HashMap<String, DateFormat>()
    private val shortTimes = HashMap<String, DateFormat>()
    private val calendar: Calendar = Calendar.getInstance()

    fun formatPattern(pattern: String, ms: Long, zone: TimeZone, locale: Locale): String {
        val key = "$pattern|${locale.toLanguageTag()}|${zone.id}"
        val formatter = patterns.getOrPut(key) {
            SimpleDateFormat(pattern, locale).apply { timeZone = zone }
        }
        return formatter.format(Date(ms))
    }

    fun formatMediumDate(ms: Long, zone: TimeZone, locale: Locale): String {
        val key = "${locale.toLanguageTag()}|${zone.id}"
        val formatter = mediumDates.getOrPut(key) {
            DateFormat.getDateInstance(DateFormat.MEDIUM, locale).apply { timeZone = zone }
        }
        return formatter.format(Date(ms))
    }

    fun formatShortTime(ms: Long, zone: TimeZone, locale: Locale): String {
        val key = "${locale.toLanguageTag()}|${zone.id}"
        val formatter = shortTimes.getOrPut(key) {
            DateFormat.getTimeInstance(DateFormat.SHORT, locale).apply { timeZone = zone }
        }
        return formatter.format(Date(ms))
    }

    fun yearOf(ms: Long, zone: TimeZone): Int {
        calendar.timeZone = zone
        calendar.timeInMillis = ms
        return calendar.get(Calendar.YEAR)
    }
}

private val ThreadLocalDateFormats = object : ThreadLocal<DateFormatCache>() {
    override fun initialValue(): DateFormatCache = DateFormatCache()
}

internal fun formatDatePattern(
    pattern: String,
    ms: Long,
    zone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): String = ThreadLocalDateFormats.get()!!.formatPattern(pattern, ms, zone, locale)

internal fun formatMediumDate(
    ms: Long,
    zone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): String = ThreadLocalDateFormats.get()!!.formatMediumDate(ms, zone, locale)

internal fun formatShortTime(
    ms: Long,
    zone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): String = ThreadLocalDateFormats.get()!!.formatShortTime(ms, zone, locale)

internal fun yearOfTimestamp(ms: Long, zone: TimeZone = TimeZone.getDefault()): Int =
    ThreadLocalDateFormats.get()!!.yearOf(ms, zone)

private fun timeLabel(now: Long, minutesAgo: Int): String =
    formatDatePattern("h:mm a", now - minutesAgo * 60_000L)

fun currentTimeLabel(): String =
    formatDatePattern("h:mm a", System.currentTimeMillis())

private const val DAY_MS = 24L * 60L * 60L * 1000L

private fun epochDay(ms: Long, zone: TimeZone): Long =
    Math.floorDiv(ms + zone.getOffset(ms), DAY_MS)

/**
 * Whole calendar days between two instants in [zone]; 0 means the same day and
 * 1 means [fromMs] was yesterday relative to [toMs]. Used for chat date headers,
 * which must follow the device's day boundary rather than a fixed 24h window.
 */
fun calendarDaysBetween(
    fromMs: Long,
    toMs: Long,
    zone: TimeZone = TimeZone.getDefault(),
): Long = epochDay(toMs, zone) - epochDay(fromMs, zone)

/**
 * Whether a group incoming bubble starts a sender run (avatar and name). A
 * notice or time divider between bubbles breaks the run even when the actor
 * matches the previous sender, so the next bubble is attributed again.
 */
fun startsGroupSenderRun(
    previous: ChatMessage?,
    message: ChatMessage,
    isGroup: Boolean,
    showDayHeader: Boolean,
    showTimeGap: Boolean = false,
): Boolean =
    isGroup &&
        message.sender == MessageSender.Them &&
        (
            showDayHeader ||
                showTimeGap ||
                previous == null ||
                previous.isAdminNotice() ||
                previous.sender != MessageSender.Them ||
                previous.senderFbid != message.senderFbid
            )

/** Moves the item at [from] to [to]; a move outside the list changes nothing. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from == to || from !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** Slot a dragged item lands on after [offsetPx] of travel, clamped to the list. */
fun stagedDragTarget(index: Int, offsetPx: Float, stepPx: Float, lastIndex: Int): Int {
    if (stepPx <= 0f) return index
    return (index + (offsetPx / stepPx).roundToInt()).coerceIn(0, lastIndex)
}

private val WhitespaceRegex = Regex("\\s+")

/** Two-letter initials used by avatars, or "?" for an empty name. */
fun initialsOf(name: String): String {
    val parts = name.trim().split(WhitespaceRegex).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "?"
    return parts.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "?" }
}

/** Badge text for an unread count, capped so the row keeps its width. */
fun unreadBadgeLabel(count: Int): String = if (count > 99) "99+" else count.toString()
