package com.goldrift.instadm.ui.chat

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.goldrift.instadm.R
import com.goldrift.instadm.data.ChatStore
import com.goldrift.instadm.data.ForwardMediaItem
import com.goldrift.instadm.data.ImageCompressor
import com.goldrift.instadm.data.MailboxSync
import com.goldrift.instadm.data.MediaReader
import io.github.mikeyphw.instadmx.appearance.inboxCursorAdvanced
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.OfflineThreadingIds
import com.goldrift.instadm.data.Outbox
import com.goldrift.instadm.data.PickedMedia
import com.goldrift.instadm.data.ProtocolApi
import com.goldrift.instadm.data.RealtimeBus
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeMessage
import com.goldrift.instadm.data.RecordedVoice
import com.goldrift.instadm.data.ReplySnapshot
import com.goldrift.instadm.data.SettingsStore
import com.goldrift.instadm.data.ShareEnqueueResult
import com.goldrift.instadm.data.db.BlockedUserEntity
import com.goldrift.instadm.data.db.ParticipantEntity
import io.github.mikeyphw.instadmx.media.currentSentCacheFile
import io.github.mikeyphw.instadmx.media.usableCacheFile
import com.goldrift.instadm.data.extractAudioWaveform
import com.goldrift.instadm.data.participants
import com.goldrift.instadm.service.AppVisibility
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.service.PresenceSubscriptions
import com.goldrift.instadm.service.RealtimeService
import com.goldrift.instadm.service.suppressesNotification
import com.goldrift.instadm.ui.inbox.InboxNote
import com.goldrift.instadm.ui.inbox.findNoteIdForQuote
import com.goldrift.instadm.ui.inbox.toInboxNote
import com.goldrift.instadm.ui.inbox.toNotesTray
import com.goldrift.instadm.ui.search.SearchUser
import com.goldrift.instadm.ui.search.toSearchUsers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.Collections

enum class InboxStatus { Loading, Ready, NoSession, Error }

/** Per-folder loading and cursor state for non-inbox folders (Requests and Spam). */
@Stable
data class FolderPagingState(
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    val moreError: Boolean = false,
    val cursor: String = "",
)

/** Active chat transcript state, isolated from inbox summary rows. */
@Stable
data class ActiveThreadState(
    val threadId: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val pinnedMessages: List<PinnedMessage> = emptyList(),
    val loaded: Boolean = false,
    val hasMoreLocal: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val olderError: Boolean = false,
    /** Live unread count for the open thread, or null to keep the row's. */
    val unreadCount: Int? = null,
    /** Live per-participant read watermarks for the open group thread. */
    val seenWatermarks: Map<Long, Long> = emptyMap(),
) {
    fun mergeInto(conversation: Conversation): Conversation {
        if (threadId != conversation.id) return conversation
        val markedMessages = if (pinnedMessages.isEmpty()) {
            messages
        } else {
            val pinnedIds = pinnedMessages.mapTo(HashSet(pinnedMessages.size)) { it.messageId }
            messages.map { message ->
                val pinned = message.id in pinnedIds
                if (message.isPinned == pinned) message else message.copy(isPinned = pinned)
            }
        }
        return conversation.copy(
            messages = markedMessages,
            pinnedMessages = pinnedMessages,
            messagesLoaded = loaded,
            hasMoreOlder = hasMoreLocal || conversation.hasMoreOlder,
            isLoadingOlder = isLoadingOlder,
            olderError = olderError,
            unreadCount = unreadCount ?: conversation.unreadCount,
            seenWatermarks = seenWatermarks,
        )
    }
}

/**
 * Turns a `LIMIT windowSize + 1` newest-first Room snapshot into chronological
 * order plus whether older local rows remain outside the window.
 */
internal fun <T> sliceThreadWindow(
    descRows: List<T>,
    windowSize: Int,
): Pair<List<T>, Boolean> {
    val hasMoreLocal = descRows.size > windowSize
    val count = if (hasMoreLocal) windowSize else descRows.size
    val chronological = ArrayList<T>(count)
    for (index in count - 1 downTo 0) {
        chronological += descRows[index]
    }
    return chronological to hasMoreLocal
}

/** A message that arrived in another chat while the reader was in one. */
/** Banner title for a realtime message: prefers the thread's title (direct nickname or group name). */
internal fun bannerTitleFor(
    message: RealtimeMessage,
    conversation: Conversation?,
    isGroup: Boolean,
    groupFallback: String,
    someoneFallback: String,
): String {
    val threadName = conversation?.contact?.name
        ?.takeIf { it.isNotBlank() && it != UNKNOWN_CONVERSATION_TITLE }
    return when {
        isGroup -> threadName ?: groupFallback
        else -> threadName
            ?: message.senderName.trim().ifBlank { someoneFallback }
    }
}

data class ChatBanner(
    val threadId: String,
    val title: String,
    val preview: String,
    val initials: String = initialsOf(title),
    val avatarUrl: String = "",
    val isGroup: Boolean = false,
    val participants: List<ConversationParticipant> = emptyList(),
)

/** Wait for a burst of incoming messages to settle before sending a receipt. */
private const val READ_DEBOUNCE_MS = 1_000L

/** Never send more than one read receipt per thread in this window. */
private const val READ_MIN_INTERVAL_MS = 3_000L

/** Re-fetch the newest page when it is older than this. */
private const val THREAD_STALE_MS = 30_000L

/** Pause after an older page that added no rows, so overlap walks back gently. */
private const val OVERLAP_PAGE_DELAY_MS = 400L

/** How long a started conversation waits for its inbox row before opening. */
private const val NEW_THREAD_WAIT_MS = 5_000L

/** Thread ID prefix of a chat opened from search before its first message. */
private const val DRAFT_THREAD_PREFIX = "draft:"

/** Group photos are re-encoded small enough for an avatar upload. */
private const val GROUP_AVATAR_MAX_BYTES = 2L * 1024 * 1024
private const val GROUP_AVATAR_MAX_EDGE = 1024

/** Instagram stops showing a typing signal about this long after the last one. */
private const val TYPING_TTL_MS = 6_000L

/** Send at most one typing signal per thread in this window. */
private const val TYPING_PING_MS = 5_000L

/** How long the in-app banner for another chat stays before it hides itself. */
private const val BANNER_TTL_MS = 5_000L

/** Initial local Room window for an open thread, and step per older expansion. */
private const val INITIAL_THREAD_WINDOW = 100
private const val THREAD_WINDOW_STEP = 100

/** Fetch extra candidates so the final substring filter can still fill the result cap. */
private const val SEARCH_CANDIDATE_LIMIT = MAX_MESSAGE_SEARCH_RESULTS * 3

/**
 * Compose state for the inbox and open threads. Network and Go calls run in
 * [ProtocolRepository]; this class only applies JSON and realtime results to UI
 * state.
 */
@Stable
class InboxState(
    private val repository: ProtocolApi,
    private val chatStore: ChatStore,
    private val mailboxSync: MailboxSync,
    private val outbox: Outbox,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val mediaReader: MediaReader,
    private val appContext: Context,
) {
    // Observable snapshot state so open chat destinations recompose when a
    // conversation's metadata (such as group participants or admin permissions)
    // updates while the chat is on screen.
    private var conversationsById by mutableStateOf<Map<String, Conversation>>(emptyMap())
    private val loadingThreads = mutableStateMapOf<String, Boolean>()
    private val markedRead = mutableMapOf<String, String>()
    private val readJobs = mutableMapOf<String, Job>()
    private val activityJobs = mutableMapOf<String, Job>()
    private val lastReadAt = mutableMapOf<String, Long>()
    private val typingSenders = mutableStateMapOf<String, List<Long>>()
    private val presenceByFbid = mutableStateMapOf<Long, UserPresence>()
    private val typingExpiry = mutableMapOf<String, Job>()
    private val typingPingedAt = mutableMapOf<String, Long>()
    private val typingIdleJobs = mutableMapOf<String, Job>()
    private val waveformRequested = Collections.synchronizedSet(mutableSetOf<String>())
    private val waveformExtracting = Collections.synchronizedSet(mutableSetOf<String>())
    private var openThreadId: String? = null
    private var messageCollector: Job? = null
    private var unreadCollector: Job? = null
    private var pinnedCollector: Job? = null
    private var receiptCollector: Job? = null
    private var threadWindowSize = MutableStateFlow(INITIAL_THREAD_WINDOW)
    private var networkLoadOlderInFlight = false
    private var refreshInFlight = false

    var conversations by mutableStateOf<List<Conversation>>(emptyList())
        private set
    var requestConversations by mutableStateOf<List<Conversation>>(emptyList())
        private set
    var spamConversations by mutableStateOf<List<Conversation>>(emptyList())
        private set
    var selectedFolder by mutableStateOf(InboxFolder.Inbox)
        private set
    var blockedUsers by mutableStateOf<List<BlockedUser>>(emptyList())
        private set
    var requestsPaging by mutableStateOf(FolderPagingState())
        private set
    var spamPaging by mutableStateOf(FolderPagingState())
        private set
    private var activeThread by mutableStateOf(ActiveThreadState())

    var status by mutableStateOf(InboxStatus.Loading)
        private set
    val mediaProcessingProgress: StateFlow<Map<String, Float>>
        get() = outbox.mediaProcessingProgress
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var viewerName by mutableStateOf("")
        private set
    var viewerAvatarUrl by mutableStateOf("")
        private set
    var viewerFbid by mutableStateOf(0L)
        private set
    var viewerIgId by mutableStateOf("")
        private set

    /** Instagram Notes tray items; empty hides the tray. */
    var notes by mutableStateOf<List<InboxNote>>(emptyList())
        private set
    private var notesJob: Job? = null
    private var notesGeneration = 0L

    /** Message in another chat, shown as a banner over the screen; null when none. */
    var banner by mutableStateOf<ChatBanner?>(null)
        private set
    private var bannerJob: Job? = null

    /** True while Instagram reports more conversations older than [inboxCursor]. */
    var hasMoreConversations by mutableStateOf(false)
        private set
    var isLoadingMoreConversations by mutableStateOf(false)
        private set
    /** A failed older page; automatic paging pauses until the user retries. */
    var moreConversationsError by mutableStateOf(false)
        private set

    private var inboxCursor = ""
    private var inboxPageEpoch = 0L

    /** Conversations for the currently selected folder. */
    val visibleConversations: List<Conversation>
        get() = conversationsFor(selectedFolder)

    fun conversationsFor(folder: InboxFolder): List<Conversation> = when (folder) {
        InboxFolder.Inbox -> conversations
        InboxFolder.Requests -> requestConversations
        InboxFolder.Spam -> spamConversations
    }

    val pendingRequestCount: Int get() = requestConversations.size
    val spamRequestCount: Int get() = spamConversations.size

    val activeFolderStatus: InboxStatus
        get() = statusFor(selectedFolder)

    fun statusFor(folder: InboxFolder): InboxStatus = when (folder) {
        InboxFolder.Inbox -> status
        InboxFolder.Requests -> folderStatus(requestsPaging, requestConversations)
        InboxFolder.Spam -> folderStatus(spamPaging, spamConversations)
    }

    val activeHasMoreConversations: Boolean
        get() = hasMoreConversationsFor(selectedFolder)

    fun hasMoreConversationsFor(folder: InboxFolder): Boolean = when (folder) {
        InboxFolder.Inbox -> hasMoreConversations
        InboxFolder.Requests -> requestsPaging.hasMore
        InboxFolder.Spam -> spamPaging.hasMore
    }

    val activeIsLoadingMore: Boolean
        get() = isLoadingMoreConversationsFor(selectedFolder)

    fun isLoadingMoreConversationsFor(folder: InboxFolder): Boolean = when (folder) {
        InboxFolder.Inbox -> isLoadingMoreConversations
        InboxFolder.Requests -> requestsPaging.isLoadingMore
        InboxFolder.Spam -> spamPaging.isLoadingMore
    }

    val activeMoreError: Boolean
        get() = moreConversationsErrorFor(selectedFolder)

    fun moreConversationsErrorFor(folder: InboxFolder): Boolean = when (folder) {
        InboxFolder.Inbox -> moreConversationsError
        InboxFolder.Requests -> requestsPaging.moreError
        InboxFolder.Spam -> spamPaging.moreError
    }

    private fun folderStatus(
        paging: FolderPagingState,
        items: List<Conversation>,
    ): InboxStatus = when {
        status == InboxStatus.NoSession -> InboxStatus.NoSession
        paging.loading -> InboxStatus.Loading
        errorMessage != null && items.isEmpty() -> InboxStatus.Error
        else -> InboxStatus.Ready
    }

    init {
        scope.launch { loadViewer() }
        scope.launch {
            chatStore.observeBlockedUsers()
                .map { rows ->
                    rows.map { row ->
                        BlockedUser(
                            igId = row.igId,
                            fbid = row.fbid,
                            name = row.name,
                            username = row.username,
                            avatarUrl = row.avatarUrl,
                            blockedAt = row.blockedAt,
                        )
                    }
                }
                .flowOn(Dispatchers.Default)
                .collect { blockedUsers = it }
        }
        scope.launch {
            RealtimeBus.events.collect { event ->
                if (event.type == "typing") applyTyping(event)
                if (event.type == "presence") applyPresence(event)
                if (event.type == "message.new" || event.type == "message.admin") {
                    showBannerFor(event)
                }
                if (event.type == "thread.delete" && event.threadId.isNotBlank()) {
                    clearThreadLocalState(event.threadId)
                }
            }
        }
        scope.launch {
            // Thread rows and unread counts come from two tables, so an
            // incoming message (or an accepted read receipt) re-emits one of
            // these before the row shows the other.
            combine(
                chatStore.observeInbox().distinctUntilChanged(),
                chatStore.observeFolder(InboxFolder.Requests.protocolName).distinctUntilChanged(),
                chatStore.observeFolder(InboxFolder.Spam.protocolName).distinctUntilChanged(),
                chatStore.observeUnreadCounts().distinctUntilChanged(),
            ) { inboxRows, requestRows, spamRows, counts ->
                val unreadByThread = counts.associate { it.threadId to it.unreadCount }
                val mappedInbox = inboxRows.map { row ->
                    row.toConversation(
                        previous = null,
                        unreadCount = unreadByThread[row.thread.id] ?: 0,
                    )
                }
                val mappedRequests = requestRows.map { row ->
                    row.toConversation(
                        previous = null,
                        unreadCount = unreadByThread[row.thread.id] ?: 0,
                    )
                }
                val mappedSpam = spamRows.map { row ->
                    row.toConversation(
                        previous = null,
                        unreadCount = unreadByThread[row.thread.id] ?: 0,
                    )
                }
                val byId = LinkedHashMap<String, Conversation>(
                    mappedInbox.size + mappedRequests.size + mappedSpam.size,
                )
                mappedSpam.forEach { byId[it.id] = it }
                mappedRequests.forEach { byId[it.id] = it }
                mappedInbox.forEach { byId[it.id] = it }
                Triple(mappedInbox, mappedRequests, mappedSpam) to byId
            }
                .flowOn(Dispatchers.Default)
                .collect { (lists, byId) ->
                    applyFolderRows(lists.first, lists.second, lists.third, byId)
                }
        }
    }

    /**
     * A chat opened from search that has no thread yet. It is deliberately not
     * part of [conversations]: the inbox only lists conversations that exist on
     * Instagram, which is true only once the first message is sent.
     */
    private var draftThread: Conversation? by mutableStateOf(null)

    fun conversation(threadId: String): Conversation? =
        conversationsById[threadId] ?: draftThread?.takeIf { it.id == threadId }

    /** Combines a summary conversation with the open thread's messages. */
    fun withActiveMessages(conversation: Conversation): Conversation =
        activeThread.mergeInto(conversation)

    private fun messagesFor(threadId: String): List<ChatMessage> =
        if (activeThread.threadId == threadId) activeThread.messages else emptyList()

    fun isLoading(threadId: String): Boolean = loadingThreads[threadId] == true

    /** True while another participant is typing in [threadId]. */
    fun isTyping(threadId: String): Boolean = typingSenders.containsKey(threadId)

    /**
     * Members whose picture belongs beside the typing bubble. Direct chats have
     * one other person and no picture, like the reaction bubbles.
     */
    fun typingParticipants(threadId: String): List<ConversationParticipant> {
        val senders = typingSenders[threadId].orEmpty()
        if (senders.isEmpty()) return emptyList()
        val conversation = conversation(threadId) ?: return emptyList()
        if (!conversation.isGroup) return emptyList()
        return senders.mapNotNull { igId ->
            conversation.participants.firstOrNull { it.igId == igId.toString() }
        }
    }

    fun clearError() {
        errorMessage = null
    }

    /**
     * Opens a chat for a search result with no existing thread and returns its
     * draft thread ID. Nothing is written until the first message is sent.
     */
    fun startDraft(
        recipientFbid: String,
        name: String,
        username: String,
        avatarUrl: String,
    ): String {
        val displayName = name.ifBlank { username }
        val draft = Conversation(
            id = "$DRAFT_THREAD_PREFIX$recipientFbid",
            contact = Contact(
                id = recipientFbid,
                name = displayName,
                initials = initialsOf(displayName),
                avatarUrl = avatarUrl,
            ),
            draftRecipientFbid = recipientFbid,
        )
        draftThread = draft
        recipientFbid.toLongOrNull()?.takeIf { it != 0L }?.let { fbid ->
            sendPresenceRequest(listOf(fbid))
        }
        return draft.id
    }

    /** The direct inbox conversation that already contains the account, if any. */
    fun conversationForRecipient(recipientFbid: String, igId: String = ""): Conversation? =
        conversations.directConversationForRecipient(recipientFbid, igId)

    /** Searches cached message text through Room's index; no protocol call is made. */
    suspend fun searchMessages(query: String): List<MessageSearchResult> {
        val needle = normalizeMessageQuery(query)
        if (needle.isEmpty()) return emptyList()
        val matchQuery = ftsMatchQuery(needle)
        var rows = matchQuery
            ?.let { chatStore.searchMessages(it, SEARCH_CANDIDATE_LIMIT) }
            .orEmpty()
        // An infix match or a query with no indexable token needs a scan.
        if (rows.isEmpty()) rows = chatStore.searchMessagesLike(needle, SEARCH_CANDIDATE_LIMIT)
        val hits = rows.mapNotNull { row ->
            conversation(row.message.threadId)?.let { IndexedMessageHit(it, row.toChatMessage()) }
        }
        return searchIndexedMessages(hits, query)
    }

    private suspend fun loadViewer() {
        val profile = chatStore.viewerProfile()
        viewerName = profile.name
        viewerAvatarUrl = profile.avatarUrl
        viewerFbid = chatStore.viewerFbid()
        viewerIgId = chatStore.viewerIgId()
    }

    /** Fetches the notes tray unless notes are disabled in settings. A failed
     * fetch keeps the last tray instead of surfacing an inbox error. */
    fun loadNotes() {
        if (!settings.current.notesEnabled || notesJob?.isActive == true) return
        val generation = notesGeneration
        notesJob = scope.launch {
            runCatching { repository.loadNotesTray() }
                .onSuccess { tray ->
                    if (notesGeneration == generation && settings.current.notesEnabled) {
                        notes = tray.toNotesTray()
                    }
                }
        }
    }

    fun clearNotes() {
        notesGeneration++
        notesJob?.cancel()
        notesJob = null
        notes = emptyList()
    }

    /**
     * The tray item a note quote refers to, matched by author side and note
     * text (the delivered XMA carries no tray ID). Null when the note is gone.
     */
    fun noteIdForQuote(reply: ReplySnapshot): String? = notes.findNoteIdForQuote(reply)

    /** The direct chat with a note's author, when one is already in the inbox. */
    fun conversationForNoteAuthor(note: InboxNote): Conversation? =
        conversations.directConversationForRecipient(
            if (note.authorFbid > 0) note.authorFbid.toString() else "",
            note.authorIgId,
        )

    /** Posts a note, replacing the viewer's own tray item. Returns null on success. */
    suspend fun createNote(text: String): String? {
        return runCatching {
            val trimmed = text.trim()
            require(trimmed.isNotEmpty()) { "Note text is required" }
            val created = repository.createNote(trimmed).toInboxNote()
                ?: error("Instagram returned an empty note")
            notes = listOf(created) + notes.filterNot { it.isViewer }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /** Deletes the viewer's own note. Returns null on success. */
    suspend fun deleteNote(trayItemId: String): String? {
        return runCatching {
            repository.deleteNote(trayItemId)
            notes = notes.filterNot { it.trayItemId == trayItemId }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Replies to a note through the note reply mutation, which delivers the
     * note as a quoted attachment and creates the thread when none exists.
     * [onThreadReady] receives the author's thread ID (possibly empty when
     * the inbox has not reported it yet); [onError] receives the failure.
     */
    fun replyToNote(
        note: InboxNote,
        rawText: String,
        onThreadReady: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val text = rawText.trim()
        if (text.isEmpty()) {
            onError("Reply text is required")
            return
        }
        if (note.trayItemId.isBlank() || note.authorIgId.isBlank()) {
            onError("Cannot reply to this note")
            return
        }
        scope.launch {
            runCatching {
                repository.replyNote(note.trayItemId, note.authorIgId, text)
                mailboxSync.fetchAndStore()
                var targetId = conversationForNoteAuthor(note)?.id.orEmpty()
                if (targetId.isEmpty()) {
                    withTimeoutOrNull(NEW_THREAD_WAIT_MS) {
                        while (targetId.isEmpty()) {
                            delay(50)
                            targetId = conversationForNoteAuthor(note)?.id.orEmpty()
                        }
                    }
                }
                if (targetId.isNotEmpty()) loadThread(targetId)
                targetId
            }.onSuccess { targetId -> onThreadReady(targetId) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    onError(describeError(error))
                }
        }
    }

    /** Forgets the session and empties every screen backed by it. */
    fun logout() {
        scope.launch {
            runCatching { repository.signOut() }
            viewerName = ""
            viewerAvatarUrl = ""
            viewerFbid = 0L
            viewerIgId = ""
            clearNotes()
            draftThread = null
            // refresh() wipes the cached inbox, outbox, and media of the old account.
            dismissBanner()
            refresh()
        }
    }

    /** Loads the inbox once per process; rotations reuse the retained state. */
    fun refreshIfNeeded() {
        if (status == InboxStatus.Loading && conversations.isEmpty()) refresh()
    }

    /**
     * Announces a message that arrived in a chat the reader is not in. The
     * notification rule decides whether the open chat already shows it, and a
     * muted thread stays as quiet here as it does in the shade; everything else
     * is the notification's in-app counterpart while the app is in front.
     */
    internal fun showBannerFor(event: RealtimeEvent) {
        val message = event.message ?: return
        val foreground = AppVisibility.isForeground
        if (!foreground || message.isFromViewer) return
        if (event.threadId.isBlank() || message.id.isBlank()) return
        if (suppressesNotification(foreground, AppVisibility.openThreadId, event.threadId)) return

        scope.launch {
            val thread = chatStore.threadWithParticipants(event.threadId)
            if (thread?.thread?.isMuted == true) return@launch
            if (thread?.thread?.systemFolder == InboxFolder.Spam.protocolName) return@launch
            val conversation = thread?.toConversation(previous = null)
            val isGroup = conversation?.isGroup == true
            val previewSender = conversation?.senderDisplayName(
                senderFbid = message.senderFbid,
                fallbackName = message.senderName,
            ) ?: message.senderName
            val preview = ConversationPreview(
                kind = message.kind,
                text = message.text,
                fromViewer = false,
                senderName = previewSender,
            ).label(isGroup)
                ?.render { id, args -> appContext.getString(id, *args.toTypedArray()) }
                ?: appContext.getString(R.string.notification_message)

            val title = bannerTitleFor(
                message = message,
                conversation = conversation,
                isGroup = isGroup,
                groupFallback = appContext.getString(R.string.notification_group_chat),
                someoneFallback = appContext.getString(R.string.chat_someone),
            )
            val senderParticipant = if (!isGroup) {
                conversation?.participants?.firstOrNull()
            } else {
                null
            }
            val avatarUrl = conversation?.contact?.avatarUrl?.takeIf { it.isNotBlank() }
                ?: senderParticipant?.avatarUrl.orEmpty()
            banner = ChatBanner(
                threadId = event.threadId,
                title = title,
                preview = preview,
                initials = initialsOf(title),
                avatarUrl = avatarUrl,
                isGroup = isGroup,
                participants = conversation?.participants.orEmpty(),
            )
            bannerJob?.cancel()
            bannerJob = scope.launch {
                delay(BANNER_TTL_MS)
                banner = null
            }
        }
    }

    fun dismissBanner() {
        bannerJob?.cancel()
        banner = null
    }

    fun refresh() {
        if (refreshInFlight) return
        refreshInFlight = true
        inboxPageEpoch++
        scope.launch {
            try {
                status = InboxStatus.Loading
                errorMessage = null

                if (!repository.hasCookies()) {
                    runCatching {
                        chatStore.clear()
                        outbox.clear()
                        repository.clearMediaCache()
                    }
                    conversations = emptyList()
                    requestConversations = emptyList()
                    spamConversations = emptyList()
                    conversationsById = emptyMap()
                    clearNotes()
                    selectedFolder = InboxFolder.Inbox
                    requestsPaging = FolderPagingState()
                    spamPaging = FolderPagingState()
                    activeThread = ActiveThreadState()
                    waveformRequested.clear()
                    waveformExtracting.clear()
                    presenceByFbid.clear()
                    PresenceSubscriptions.shared.clear()
                    hasMoreConversations = false
                    moreConversationsError = false
                    inboxCursor = ""
                    status = InboxStatus.NoSession
                    return@launch
                }

                runCatching {
                    mailboxSync.fetchAndStore()
                }
                    .onSuccess { mailbox ->
                        applyInboxPage(mailbox)
                        loadViewer()
                        loadNotes()
                        status = InboxStatus.Ready
                        scope.launch { mailboxSync.reconcileUnreadThreads() }
                        if (!requestsPaging.loadedOnce) {
                            scope.launch {
                                runCatching {
                                    mailboxSync.fetchFolder(InboxFolder.Requests.protocolName)
                                }.onSuccess { page ->
                                    updateFolderPaging(InboxFolder.Requests) { current ->
                                        applyFolderPage(current, page)
                                    }
                                }
                            }
                        }
                    }
                    .onFailure { error ->
                        errorMessage = describeError(error)
                        status = if (conversations.isEmpty()) InboxStatus.Error else InboxStatus.Ready
                    }
            } finally {
                refreshInFlight = false
            }
        }
    }

    /** Applies the mailbox returned by login validation without another fetch. */
    fun applyMailbox(mailbox: JSONObject) {
        // A mailbox means the session is live. Leaving the inbox on NoSession
        // until the ingest finishes would bounce the reader back to login.
        inboxPageEpoch++
        status = InboxStatus.Loading
        scope.launch {
            runCatching { chatStore.ingestMailbox(mailbox) }
                .onSuccess {
                    applyInboxPage(mailbox)
                    loadViewer()
                    loadNotes()
                    errorMessage = null
                    status = InboxStatus.Ready
                }
                .onFailure { error ->
                    errorMessage = describeError(error)
                    status = if (conversations.isEmpty()) InboxStatus.Error else InboxStatus.Ready
                }
        }
    }

    /** Applies mapped folder summary rows without touching open-thread messages. */
    private fun applyFolderRows(
        inbox: List<Conversation>,
        requests: List<Conversation>,
        spam: List<Conversation>,
        byId: Map<String, Conversation>,
    ) {
        if (inbox != conversations) conversations = inbox
        if (requests != requestConversations) requestConversations = requests
        if (spam != spamConversations) spamConversations = spam
        if (byId != conversationsById) conversationsById = byId
        if (inbox.isNotEmpty() && status == InboxStatus.Loading) {
            status = InboxStatus.Ready
        }
        requestPresenceFor(inbox, requests, spam)
    }

    fun selectFolder(folder: InboxFolder) {
        if (selectedFolder == folder) return
        selectedFolder = folder
        errorMessage = null
        if (folder != InboxFolder.Inbox && !pagingFor(folder).loadedOnce) {
            refreshFolder(folder)
        }
    }

    fun refreshActiveFolder() {
        when (selectedFolder) {
            InboxFolder.Inbox -> refresh()
            InboxFolder.Requests, InboxFolder.Spam -> refreshFolder(selectedFolder)
        }
    }

    fun refreshFolder(folder: InboxFolder) {
        if (folder == InboxFolder.Inbox) {
            refresh()
            return
        }
        val current = pagingFor(folder)
        if (current.loading) return
        updateFolderPaging(folder) { it.copy(loading = true, moreError = false) }
        errorMessage = null
        scope.launch {
            runCatching { mailboxSync.fetchFolder(folder.protocolName, cursor = "") }
                .onSuccess { page ->
                    updateFolderPaging(folder) { applyFolderPage(it.copy(loading = false), page) }
                }
                .onFailure { error ->
                    errorMessage = describeError(error)
                    updateFolderPaging(folder) { it.copy(loading = false) }
                }
        }
    }

    fun loadMoreActiveFolder() {
        when (selectedFolder) {
            InboxFolder.Inbox -> loadMoreConversations()
            InboxFolder.Requests, InboxFolder.Spam -> loadMoreFolder(selectedFolder)
        }
    }

    fun retryMoreActiveFolder() {
        when (selectedFolder) {
            InboxFolder.Inbox -> retryMoreConversations()
            InboxFolder.Requests, InboxFolder.Spam -> {
                updateFolderPaging(selectedFolder) { it.copy(moreError = false) }
                loadMoreFolder(selectedFolder)
            }
        }
    }

    private fun loadMoreFolder(folder: InboxFolder) {
        val current = pagingFor(folder)
        if (current.loading || current.isLoadingMore || !current.hasMore) return
        if (current.cursor.isBlank()) return
        updateFolderPaging(folder) { it.copy(isLoadingMore = true, moreError = false) }
        scope.launch {
            runCatching { mailboxSync.fetchFolder(folder.protocolName, cursor = current.cursor) }
                .onSuccess { page ->
                    updateFolderPaging(folder) {
                        applyFolderPage(it.copy(isLoadingMore = false), page)
                    }
                }
                .onFailure { error ->
                    errorMessage = describeError(error)
                    updateFolderPaging(folder) {
                        it.copy(isLoadingMore = false, moreError = true)
                    }
                }
        }
    }

    private fun pagingFor(folder: InboxFolder): FolderPagingState = when (folder) {
        InboxFolder.Requests -> requestsPaging
        InboxFolder.Spam -> spamPaging
        InboxFolder.Inbox -> FolderPagingState()
    }

    private fun updateFolderPaging(
        folder: InboxFolder,
        transform: (FolderPagingState) -> FolderPagingState,
    ) {
        when (folder) {
            InboxFolder.Requests -> requestsPaging = transform(requestsPaging)
            InboxFolder.Spam -> spamPaging = transform(spamPaging)
            InboxFolder.Inbox -> Unit
        }
    }

    private fun applyFolderPage(
        current: FolderPagingState,
        page: JSONObject,
    ): FolderPagingState {
        val cursor = page.optString("end_cursor").trim()
        return current.copy(
            loadedOnce = true,
            cursor = cursor,
            hasMore = hasOlderConversations(cursor, page.optBoolean("has_next_page")),
            moreError = false,
        )
    }

    private val themeSyncedAt = mutableMapOf<String, Long>()

    fun loadThread(threadId: String) {
        val conversation = conversation(threadId) ?: return
        openThread(threadId)
        syncChatTheme(threadId)
        if (isLoading(threadId)) return

        val now = System.currentTimeMillis()
        val syncedAt = conversation.messagesSyncedAt
        if (syncedAt > 0 && now - syncedAt < THREAD_STALE_MS) return

        loadingThreads[threadId] = true
        scope.launch {
            runCatching { repository.loadThread(threadId) }
                .onSuccess { json -> chatStore.ingestThread(json) }
                .onFailure { error ->
                    errorMessage = describeError(error)
                    // Cached messages stay visible; only a thread with nothing
                    // to show falls back to the empty/loading state.
                    if (messagesFor(threadId).isEmpty()) {
                        updateActiveThread(threadId) { it.copy(loaded = false) }
                    }
                }
            loadingThreads.remove(threadId)
        }
    }

    /**
     * Makes [threadId] the one open chat fed by the database. Opening another
     * thread releases the previous observer, so chats do not accumulate.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun openThread(threadId: String) {
        if (banner?.threadId == threadId) dismissBanner()
        if (openThreadId == threadId &&
            messageCollector?.isActive == true &&
            unreadCollector?.isActive == true &&
            pinnedCollector?.isActive == true &&
            receiptCollector?.isActive == true
        ) {
            return
        }
        messageCollector?.cancel()
        unreadCollector?.cancel()
        pinnedCollector?.cancel()
        receiptCollector?.cancel()
        openThreadId = threadId
        networkLoadOlderInFlight = false
        threadWindowSize = MutableStateFlow(INITIAL_THREAD_WINDOW)
        if (activeThread.threadId != threadId) {
            activeThread = ActiveThreadState(threadId = threadId)
        }
        val windowFlow = threadWindowSize
        messageCollector = scope.launch {
            windowFlow
                .flatMapLatest { limit ->
                    chatStore.observeThreadWindow(threadId, limit + 1)
                        .map { rows ->
                            val (windowed, hasMoreLocal) = sliceThreadWindow(rows, limit)
                            windowed.map { it.toChatMessage() } to hasMoreLocal
                        }
                }
                .flowOn(Dispatchers.Default)
                .collect { (stored, hasMoreLocal) ->
                    applyThreadMessages(threadId, stored, hasMoreLocal)
                }
        }
        unreadCollector = scope.launch {
            chatStore.observeUnreadCounts()
                .map { counts -> counts.firstOrNull { it.threadId == threadId }?.unreadCount ?: 0 }
                .distinctUntilChanged()
                .collect { count ->
                    updateActiveThread(threadId) { it.copy(unreadCount = count) }
                }
        }
        pinnedCollector = scope.launch {
            chatStore.observePinnedMessages(threadId)
                .map { rows -> rows.map { it.toPinnedMessage() } }
                .flowOn(Dispatchers.Default)
                .collect { pins ->
                    updateActiveThread(threadId) { it.copy(pinnedMessages = pins) }
                }
        }
        receiptCollector = scope.launch {
            chatStore.observeReadReceipts(threadId)
                .map { rows -> rows.associate { it.participantFbid to it.watermarkMs } }
                .flowOn(Dispatchers.Default)
                .collect { watermarks ->
                    updateActiveThread(threadId) { it.copy(seenWatermarks = watermarks) }
                }
        }
    }

    /** Stops the database observer, unless the reader already moved to another thread. */
    fun closeThread(threadId: String) {
        if (openThreadId != threadId) return
        openThreadId = null
        networkLoadOlderInFlight = false
        messageCollector?.cancel()
        messageCollector = null
        unreadCollector?.cancel()
        unreadCollector = null
        pinnedCollector?.cancel()
        pinnedCollector = null
        receiptCollector?.cancel()
        receiptCollector = null
        if (activeThread.threadId == threadId) {
            activeThread = ActiveThreadState()
        }
    }

    /**
     * Applies mapped messages for the open thread on the UI thread.
     */
    private fun applyThreadMessages(
        threadId: String,
        stored: List<ChatMessage>,
        hasMoreLocal: Boolean,
    ) {
        updateActiveThread(threadId) { current ->
            current.copy(
                messages = stored,
                loaded = stored.isNotEmpty() || current.loaded,
                hasMoreLocal = hasMoreLocal,
                isLoadingOlder = if (networkLoadOlderInFlight) current.isLoadingOlder else false,
            )
        }
    }

    /**
     * Fetches the next page of older messages, expanding the local Room window
     * first before pulling another page from Instagram.
     */
    fun loadOlder(threadId: String) {
        val conversation = conversation(threadId) ?: return
        val threadState = activeThread.takeIf { it.threadId == threadId } ?: return
        if (!threadState.loaded || threadState.isLoadingOlder) return

        if (threadState.hasMoreLocal) {
            updateActiveThread(threadId) { it.copy(isLoadingOlder = true, olderError = false) }
            threadWindowSize.value += THREAD_WINDOW_STEP
            return
        }
        if (!conversation.hasMoreOlder || conversation.oldestCursor.isBlank()) return

        val cursor = conversation.oldestCursor
        networkLoadOlderInFlight = true
        updateActiveThread(threadId) { it.copy(isLoadingOlder = true, olderError = false) }
        scope.launch {
            try {
                runCatching {
                    val json = repository.loadOlder(threadId, cursor)
                    // Expand the local window before ingesting so the new page lands in one emission.
                    if (openThreadId == threadId) {
                        threadWindowSize.value += THREAD_WINDOW_STEP
                    }
                    chatStore.ingestOlderPage(json)
                }.onSuccess { page ->
                    if (page != null && page.added > THREAD_WINDOW_STEP && openThreadId == threadId) {
                        threadWindowSize.value += page.added - THREAD_WINDOW_STEP
                    }
                    // Apply the page's cursor before clearing the in-flight flag: the
                    // list re-arms as soon as it clears, and a stale cursor would
                    // request the same page again.
                    if (page != null && page.added == 0) delay(OVERLAP_PAGE_DELAY_MS)
                    updateConversation(threadId) { current ->
                        current.copy(
                            oldestCursor = page?.oldestCursor ?: current.oldestCursor,
                            hasMoreOlder = page?.hasMoreOlder ?: false,
                        )
                    }
                    networkLoadOlderInFlight = false
                    updateActiveThread(threadId) { it.copy(isLoadingOlder = false) }
                }.onFailure { error ->
                    errorMessage = describeError(error)
                    networkLoadOlderInFlight = false
                    updateActiveThread(threadId) {
                        it.copy(isLoadingOlder = false, olderError = true)
                    }
                }
            } finally {
                networkLoadOlderInFlight = false
            }
        }
    }

    /** Retries a failed older page; automatic paging stays paused until then. */
    fun retryOlder(threadId: String) {
        updateActiveThread(threadId) { it.copy(olderError = false) }
        loadOlder(threadId)
    }

    /**
     * Fetches the next older inbox page. The Go core addresses pages by the
     * `end_cursor` of the previous one and reports its own `has_next_page`.
     */
    fun loadMoreConversations() {
        if (refreshInFlight || status == InboxStatus.Loading || isLoadingMoreConversations || !hasMoreConversations) return
        val requestedCursor = inboxCursor
        val requestedEpoch = inboxPageEpoch
        if (requestedCursor.isBlank()) return

        isLoadingMoreConversations = true
        moreConversationsError = false
        scope.launch {
            try {
                val page = mailboxSync.fetchOlder(requestedCursor)
                // A fresh mailbox owns its pagination cursor, even if the value is unchanged.
                if (inboxPageEpoch != requestedEpoch || inboxCursor != requestedCursor) return@launch
                val nextCursor = page.optString("end_cursor").trim()
                if (page.optBoolean("has_next_page") && !inboxCursorAdvanced(requestedCursor, nextCursor)) {
                    moreConversationsError = true
                } else {
                    applyInboxPage(page)
                    scope.launch { mailboxSync.reconcileUnreadThreads() }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (inboxPageEpoch == requestedEpoch && inboxCursor == requestedCursor) {
                    errorMessage = describeError(error)
                    moreConversationsError = true
                }
            } finally {
                isLoadingMoreConversations = false
            }
        }
    }

    /** Retries a failed older inbox page; automatic paging stays paused until then. */
    fun retryMoreConversations() {
        loadMoreConversations()
    }

    private fun applyInboxPage(page: JSONObject) {
        moreConversationsError = false
        inboxCursor = page.optString("end_cursor").trim()
        hasMoreConversations = hasOlderConversations(inboxCursor, page.optBoolean("has_next_page"))
    }

    fun send(
        threadId: String,
        rawText: String,
        reply: ReplySnapshot? = null,
        mentions: List<com.goldrift.instadm.data.MessageMention> = emptyList(),
    ) {
        val text = rawText.trim()
        if (text.isEmpty() || conversation(threadId) == null) return
        stopTyping(threadId)
        errorMessage = null
        scope.launch {
            runCatching { outbox.enqueueText(threadId, text, reply, mentions) }
                .onSuccess { markRead(threadId, fromSend = true) }
                .onFailure { error -> errorMessage = describeError(error) }
        }
    }

    /**
     * Starts a conversation with a search result: Instagram creates the thread
     * with the first message, so this cannot go through the outbox and needs a
     * live connection. [onStarted] receives the thread once the inbox row is
     * there and the chat route can open it.
     */
    fun startConversation(
        recipientFbid: String,
        rawText: String,
        onStarted: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val text = rawText.trim()
        if (text.isEmpty() || recipientFbid.isBlank()) return
        scope.launch {
            runCatching {
                val result = repository.sendNewDm(recipientFbid, text)
                mailboxSync.fetchAndStore()
                // The Go core resolves the thread from the mailbox it queries
                // after the send; a participant match covers a late reorder.
                val threadId = result.optString("thread_id").trim()
                    .ifEmpty { inboxThreadFor(recipientFbid) }
                // shortcut: a delivered message whose thread Instagram does not
                // report cannot be opened from here, revisit if that happens.
                if (threadId.isEmpty()) {
                    error("The message was sent, but Instagram did not report the conversation.")
                }
                // Shows the bubble before the thread page loads and creates the
                // row, so the chat route finds a thread missing from the inbox.
                chatStore.ingestSentText(threadId, result, text)
                // The inbox list is fed by a Room flow, so wait for the row.
                withTimeoutOrNull(NEW_THREAD_WAIT_MS) {
                    while (conversation(threadId) == null) delay(50)
                }
                threadId
            }
                .onSuccess { threadId -> onStarted(threadId) }
                .onFailure { error -> onError(describeError(error)) }
        }
    }

    private fun inboxThreadFor(recipientFbid: String): String =
        conversationForRecipient(recipientFbid)?.id.orEmpty()

    /**
     * Reads a picked attachment's metadata so the composer can stage it. A file
     * the policy rejects reports through [errorMessage] and stages nothing.
     */
    suspend fun prepareMedia(uri: Uri): PickedMedia? =
        runCatching { mediaReader.prepare(uri) }
            .onFailure { error -> errorMessage = describeError(error) }
            .getOrNull()

    /** Reads shared attachment metadata without polluting inbox [errorMessage]. */
    suspend fun prepareShareMedia(uri: Uri): Result<PickedMedia> = try {
        Result.success(mediaReader.prepare(uri))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        Result.failure(error)
    }

    /** Queues shared content across every selected existing conversation. */
    suspend fun sendShare(
        threadIds: List<String>,
        rawText: String,
        media: List<PickedMedia>,
    ): ShareEnqueueResult {
        val targets = threadIds
            .distinct()
            .filter { id ->
                val existing = conversation(id)
                existing != null && existing.draftRecipientFbid.isBlank()
            }
        if (targets.isEmpty()) return ShareEnqueueResult(emptyList())
        targets.forEach(::stopTyping)
        errorMessage = null
        return outbox.enqueueShare(targets, rawText, media)
    }

    /**
     * Forwards [message] from [sourceThreadId] to every selected existing
     * conversation through the durable outbox, carrying Instagram's
     * `forwarded_from_thread_id` (long thread ID) and ownership flag.
     */
    suspend fun forwardMessage(
        sourceThreadId: String,
        message: ChatMessage,
        targetThreadIds: List<String>,
    ): ShareEnqueueResult {
        if (!message.canForward()) return ShareEnqueueResult(emptyList())
        val targets = targetThreadIds
            .distinct()
            .filter { id ->
                val existing = conversation(id)
                existing != null && existing.draftRecipientFbid.isBlank()
            }
        if (targets.isEmpty()) return ShareEnqueueResult(emptyList())

        val source = conversation(sourceThreadId)
        val forwardedFromThreadId = source?.longThreadId
            ?.ifBlank { source.threadFbid.ifBlank { sourceThreadId } }
            ?: sourceThreadId
        val forwardedFromOwn = message.sender == MessageSender.Me
        val text = forwardText(message)
        val attachments = forwardableMedia(message)

        val mediaItems = mutableListOf<ForwardMediaItem>()
        var failedMediaCount = 0
        var lastMediaError: String? = null

        for (media in attachments) {
            try {
                // Always revalidate the stored attachment; a stale UI snapshot may
                // have become restricted since the forward sheet was opened.
                val file = downloadMedia(sourceThreadId, message.id, media)
                val mimeType = inferForwardMimeType(file, media)
                val kind = when {
                    media.isAudio -> "audio"
                    media.isVideo -> "video"
                    else -> "image"
                }
                mediaItems += ForwardMediaItem(
                    sourceFile = file,
                    kind = kind,
                    fileName = file.name.ifBlank { "forward.$kind" },
                    mimeType = mimeType,
                    width = media.width,
                    height = media.height,
                    durationMs = media.durationMs,
                    voice = media.isAudio,
                    waveform = media.waveform,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                failedMediaCount++
                lastMediaError = error.message?.takeIf { it.isNotBlank() }
                    ?: error.javaClass.simpleName
            }
        }

        if (mediaItems.isEmpty() && text.isBlank()) {
            return ShareEnqueueResult(
                queuedThreadIds = emptyList(),
                failedMediaCount = failedMediaCount,
                lastMediaError = lastMediaError,
            )
        }

        targets.forEach(::stopTyping)
        errorMessage = null
        val enqueued = outbox.enqueueForward(
            threadIds = targets,
            text = text,
            media = mediaItems,
            forwardedFromThreadId = forwardedFromThreadId,
            forwardedFromOwn = forwardedFromOwn,
        )
        return enqueued.copy(
            failedMediaCount = enqueued.failedMediaCount + failedMediaCount,
            lastMediaError = enqueued.lastMediaError ?: lastMediaError,
        )
    }

    private fun inferForwardMimeType(file: File, media: MessageMedia): String {
        val ext = file.extension.lowercase()
        if (ext.isNotEmpty()) {
            val fromMap = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            if (!fromMap.isNullOrBlank()) return fromMap
        }
        return when {
            media.isAudio -> "audio/mp4"
            media.isVideo -> "video/mp4"
            else -> "image/jpeg"
        }
    }

    /**
     * Copies picked attachments into the durable outbox and shows them as
     * pending bubbles, in the order the viewer arranged them. One failed file
     * does not drop the rest of the batch.
     */
    fun sendMedia(
        threadId: String,
        media: List<PickedMedia>,
        reply: ReplySnapshot? = null,
    ) {
        if (conversation(threadId) == null || media.isEmpty()) return
        errorMessage = null
        scope.launch {
            var stamp = System.currentTimeMillis()
            var enqueued = false
            var pendingReply = reply
            media.forEach { picked ->
                runCatching { outbox.enqueueMedia(threadId, picked, pendingReply, stamp++) }
                    .onSuccess {
                        enqueued = true
                        pendingReply = null
                    }
                    .onFailure { error -> errorMessage = describeError(error) }
            }
            if (enqueued) markRead(threadId, fromSend = true)
        }
    }

    /**
     * Queues a finished voice recording. The outbox writes the optimistic
     * bubble first, so the note is playable before the upload completes.
     */
    fun sendVoiceNote(
        threadId: String,
        recording: RecordedVoice,
        reply: ReplySnapshot? = null,
    ) {
        if (conversation(threadId) == null) return
        errorMessage = null
        scope.launch {
            runCatching { outbox.enqueueVoiceNote(threadId, recording, reply) }
                .onSuccess { markRead(threadId, fromSend = true) }
                .onFailure { error -> errorMessage = describeError(error) }
        }
    }

    /** Re-queues a failed outgoing message with the same OTID. */
    fun retryMedia(threadId: String, messageId: String) {
        if (conversation(threadId) == null) return
        errorMessage = null
        scope.launch {
            runCatching { outbox.retry(messageId) }
                .onSuccess { markRead(threadId, fromSend = true) }
                .onFailure { error -> errorMessage = describeError(error) }
        }
    }

    /**
     * Toggles the viewer's reaction optimistically. Instagram allows one
     * reaction per sender, so choosing a different emoji replaces the old one.
     */
    fun react(threadId: String, messageId: String, emoji: String) {
        val message = messagesFor(threadId)
            .firstOrNull { it.id == messageId }
            ?: return
        if (!message.canReact()) return

        val original = message.reactions.firstOrNull { it.isFromViewer }
        val (optimistic, remove) = toggleViewerReaction(message, emoji)
        if (optimistic === message.reactions) return

        updateActiveMessage(threadId, messageId) { it.copy(reactions = optimistic) }
        errorMessage = null

        scope.launch {
            runCatching { outbox.enqueueReaction(threadId, messageId, emoji, remove) }
                .onFailure { error ->
                    updateActiveMessage(threadId, messageId) { current ->
                        current.copy(
                            reactions = restoreViewerReaction(current.reactions, original),
                        )
                    }
                    errorMessage = describeError(error)
                }
        }
    }

    /** Edits one of the viewer's own messages, queueing retries in the outbox. */
    fun edit(threadId: String, messageId: String, rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return

        val message = messagesFor(threadId)
            .firstOrNull { it.id == messageId }
            ?: return
        if (!message.canEdit() || message.text == text) return

        val originalText = message.text
        val originalEditedAt = message.editedAt
        val originalHistory = message.editHistory
        val optimisticEditedAt = System.currentTimeMillis()
        val previousTs = originalEditedAt.takeIf { it > 0 } ?: message.timestampMs
        val optimisticHistory = com.goldrift.instadm.data.appendEditHistory(
            existing = originalHistory,
            previousText = originalText,
            previousTimestampMs = previousTs,
        )
        updateActiveMessage(threadId, messageId) {
            it.copy(
                text = text,
                editedAt = optimisticEditedAt,
                editHistory = optimisticHistory,
            )
        }
        errorMessage = null

        scope.launch {
            runCatching { outbox.enqueueEdit(threadId, messageId, text, optimisticEditedAt) }
                .onFailure { error ->
                    updateActiveMessage(threadId, messageId) { current ->
                        if (current.text == text) {
                            current.copy(
                                text = originalText,
                                editedAt = originalEditedAt,
                                editHistory = originalHistory,
                            )
                        } else {
                            current
                        }
                    }
                    errorMessage = describeError(error)
                }
        }
    }

    /**
     * Removes one of the viewer's own messages for everyone, queueing retries
     * in the outbox.
     */
    fun unsend(threadId: String, messageId: String) {
        val currentMessages = messagesFor(threadId)
        val index = currentMessages.indexOfFirst { it.id == messageId }
        if (index < 0) return

        val message = currentMessages[index]
        if (!message.canUnsend()) return

        val remaining = currentMessages.filterNot { it.id == messageId }
        updateActiveThread(threadId) { it.copy(messages = remaining) }
        errorMessage = null

        scope.launch {
            runCatching { outbox.enqueueUnsend(threadId, messageId) }
                .onFailure { error ->
                    updateActiveThread(threadId) { current ->
                        if (current.messages.any { it.id == messageId }) {
                            current
                        } else {
                            val restored = current.messages.toMutableList()
                            restored.add(index.coerceIn(0, restored.size), message)
                            current.copy(messages = restored)
                        }
                    }
                    errorMessage = describeError(error)
                }
        }
    }

    /** Pins a message in [threadId], replacing the oldest pin when at the limit. */
    fun pinMessage(threadId: String, messageId: String) {
        val message = messagesFor(threadId).firstOrNull { it.id == messageId }
        if (message != null && !message.canPin()) return
        errorMessage = null

        scope.launch {
            runCatching { outbox.enqueuePin(threadId, messageId, pinned = true, replaceOldest = true) }
                .onFailure { error ->
                    errorMessage = describeError(error)
                }
        }
    }

    /** Unpins a message in [threadId]. */
    fun unpinMessage(threadId: String, messageId: String) {
        val previous = activeThread.pinnedMessages
        updateActiveThread(threadId) { current ->
            current.copy(pinnedMessages = current.pinnedMessages.filterNot { it.messageId == messageId })
        }
        errorMessage = null

        scope.launch {
            runCatching { outbox.enqueuePin(threadId, messageId, pinned = false) }
                .onFailure { error ->
                    updateActiveThread(threadId) { it.copy(pinnedMessages = previous) }
                    errorMessage = describeError(error)
                }
        }
    }

    private fun responseAdminIds(json: JSONObject): List<String> {
        val array = json.optJSONArray("admin_user_ids") ?: return emptyList()
        return buildList(array.length()) {
            for (index in 0 until array.length()) {
                val id = array.optString(index).trim()
                if (id.isNotEmpty()) add(id)
            }
        }
    }

    /** Searches Instagram accounts for the group member picker. */
    suspend fun searchUsers(query: String): List<SearchUser> =
        repository.searchUsers(query).toSearchUsers()

    /**
     * Adds one or more accounts to a group thread. Returns null on success or
     * a user-facing error message on failure.
     */
    suspend fun addMembers(threadId: String, users: List<SearchUser>): String? {
        val igIds = users.map { it.igId.trim() }.filter { it.isNotEmpty() }.distinct()
        if (igIds.isEmpty()) {
            return appContext.getString(R.string.group_add_missing_id)
        }
        return runCatching {
            val response = repository.addMembers(threadId, igIds)
            val returned = participants(response, threadId)
            val toPersist = returned.ifEmpty {
                users.mapNotNull { user ->
                    val igId = user.igId.trim()
                    if (igId.isEmpty()) {
                        null
                    } else {
                        ParticipantEntity(
                            threadId = threadId,
                            igUserId = igId,
                            fbid = user.fbid.toLongOrNull() ?: 0L,
                            username = user.username,
                            name = user.name,
                            avatarUrl = user.avatarUrl,
                            isViewer = false,
                        )
                    }
                }
            }
            val title = response.optString("title")
            chatStore.addParticipants(
                threadId = threadId,
                participants = toPersist,
                title = title,
            )
            val addedModels = toPersist.filterNot { it.isViewer }.map { entity ->
                val displayName = entity.name.ifBlank { entity.username }
                ConversationParticipant(
                    fbid = entity.fbid,
                    name = displayName,
                    initials = initialsOf(displayName),
                    avatarUrl = entity.avatarUrl,
                    igId = entity.igUserId,
                    username = entity.username,
                )
            }
            updateConversationSummary(threadId) { current ->
                current.withAddedParticipants(addedModels, title = title)
            }
            syncThreadNow(threadId)
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Creates a group with the picked accounts and an optional [title]. Returns
     * the new thread ID, or a user-facing error.
     */
    suspend fun createGroup(recipients: List<SearchUser>, title: String): GroupCreationResult {
        val fbids = recipients.mapNotNull { user ->
            user.fbid.trim().takeIf { it.isNotEmpty() }
        }.distinct()
        if (!isGroupRecipientCountValid(fbids.size)) {
            return GroupCreationResult(
                error = appContext.getString(R.string.group_create_invalid_count),
            )
        }
        return runCatching {
            val response = repository.createGroup(
                recipientFbids = fbids,
                title = title.trim(),
                otid = OfflineThreadingIds.next(),
            )
            val threadId = response.optString("thread_id").trim()
            if (threadId.isEmpty()) {
                error(appContext.getString(R.string.group_create_missing_thread))
            }
            // Build the row from the create response so the chat opens even
            // before the next inbox page arrives. The thread page fills in the
            // rest once the chat destination loads it.
            val requestedTitle = title.trim()
            val titleError = response.optString("title_error").trim()
            val titleApplied = if (response.has("title_applied")) {
                response.optBoolean("title_applied")
            } else {
                null
            }
            val titleRejected = groupTitleWasRejected(
                requestedTitle = requestedTitle,
                titleApplied = titleApplied,
                titleError = titleError,
            )
            val serverTitle = response.optString("thread_title").trim()
                .ifBlank { requestedTitle.takeUnless { titleRejected }.orEmpty() }
            val roster = participants(response, threadId).ifEmpty {
                recipients.mapNotNull { user ->
                    val fbid = user.fbid.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    ParticipantEntity(
                        threadId = threadId,
                        igUserId = user.igId.trim(),
                        fbid = fbid.toLongOrNull() ?: 0L,
                        username = user.username,
                        name = user.name,
                        avatarUrl = user.avatarUrl,
                        isViewer = false,
                    )
                }
            }
            val adminIds = responseAdminIds(response).ifEmpty {
                viewerIgId.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
            }
            chatStore.insertCreatedGroup(
                threadId = threadId,
                title = serverTitle,
                participants = roster,
                adminUserIds = adminIds,
                viewerIsAdmin = true,
                threadFbid = response.optString("thread_fbid"),
            )
            withTimeoutOrNull(NEW_THREAD_WAIT_MS) {
                while (conversation(threadId) == null) delay(50)
            }
            GroupCreationResult(
                threadId = threadId,
                error = when {
                    !titleRejected -> ""
                    titleError.isNotEmpty() -> titleError
                    else -> appContext.getString(R.string.group_title_failed)
                },
            )
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            GroupCreationResult(error = describeError(error))
        }
    }

    /** Renames a group thread. Returns null on success or an error message. */
    suspend fun renameGroup(threadId: String, title: String): String? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return appContext.getString(R.string.group_name_required)
        return runCatching {
            repository.editGroupTitle(threadId, trimmed)
            chatStore.updateTitle(threadId, trimmed)
            updateConversationSummary(threadId) { current -> current.withTitle(trimmed) }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /** Uploads a new group photo. Returns null on success or an error message. */
    suspend fun editGroupAvatar(threadId: String, uri: Uri): String? {
        val avatar = readGroupAvatar(uri)
            ?: return appContext.getString(R.string.group_avatar_failed)
        return runCatching {
            repository.editGroupAvatar(threadId, avatar)
            // The uploaded photo only gets a usable URL from a thread refresh.
            if (!refreshThreadMetadata(threadId)) {
                appContext.getString(R.string.group_avatar_refresh_failed)
            } else {
                null
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /** Removes the group photo. Returns null on success or an error message. */
    suspend fun removeGroupAvatar(threadId: String): String? = runCatching {
        repository.removeGroupAvatar(threadId)
        chatStore.updateAvatar(threadId, "")
        updateConversationSummary(threadId) { current ->
            current.copy(contact = current.contact.copy(avatarUrl = ""))
        }
        null
    }.getOrElse { error ->
        if (error is CancellationException) throw error
        describeError(error)
    }

    /**
     * Promotes or demotes one group member. Instagram enforces admin permissions
     * for this action. Returns null on success or an error message.
     */
    suspend fun setGroupAdmin(
        threadId: String,
        participant: ConversationParticipant,
        admin: Boolean,
    ): String? {
        val conversation = conversation(threadId)
            ?: return appContext.getString(R.string.group_admin_requires_admin)
        if (!canChangeAdminRole(conversation.isGroup, conversation.viewerIsAdmin, participant)) {
            return appContext.getString(R.string.group_admin_requires_admin)
        }
        val localAdminIds = conversation
            .withParticipantAdmin(participant.igId, admin)
            .adminIgIds(viewerIgId)
        return runCatching {
            val response = if (admin) {
                repository.addAdmins(threadId, listOf(participant.igId))
            } else {
                repository.removeAdmins(threadId, listOf(participant.igId))
            }
            // Prefer Instagram's full list when the response carries one.
            val nextAdminIds = responseAdminIds(response).ifEmpty { localAdminIds }
            chatStore.updateAdminUserIds(threadId, nextAdminIds)
            val nextSet = nextAdminIds.toSet()
            updateConversationSummary(threadId) { current ->
                current.copy(
                    participants = current.participants.map { member ->
                        member.copy(isAdmin = member.igId in nextSet)
                    },
                    viewerIsAdmin = viewerIgId.isNotBlank() && viewerIgId in nextSet,
                )
            }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Removes one member from a group thread. Instagram enforces admin
     * permissions for this action. Returns null on success or an error message.
     */
    suspend fun removeMember(threadId: String, participant: ConversationParticipant): String? {
        val conversation = conversation(threadId)
            ?: return appContext.getString(R.string.group_remove_requires_admin)
        if (!canRemoveMember(conversation.isGroup, conversation.viewerIsAdmin, participant)) {
            return appContext.getString(R.string.group_remove_requires_admin)
        }
        return runCatching {
            repository.removeMember(threadId, participant.igId)
            chatStore.removeParticipant(
                threadId = threadId,
                userIgId = participant.igId,
                userFbid = participant.fbid,
            )
            updateConversationSummary(threadId) { current ->
                current.withoutParticipant(userIgId = participant.igId, userFbid = participant.fbid)
            }
            syncThreadNow(threadId)
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Mutes or unmutes a thread on Instagram and updates local storage.
     * [muteSeconds] is `-1` for forever, `0` to unmute, or a positive duration
     * in seconds. Returns null on success or an error message on failure.
     */
    suspend fun setMuted(threadId: String, muteSeconds: Int): String? {
        return runCatching {
            val response = repository.setMuted(threadId, muteSeconds)
            val muted = response.optBoolean("is_muted", muteSeconds != UNMUTE_SECONDS)
            chatStore.updateMuted(threadId, muted)
            updateConversationSummary(threadId) { it.copy(isMuted = muted) }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Pins or unpins a thread on Instagram and updates local storage, keeping
     * pinned threads at the top of the inbox. Returns null on success or an
     * error message on failure.
     */
    suspend fun setPinned(threadId: String, pinned: Boolean): String? {
        return runCatching {
            val response = repository.setPinned(threadId, pinned)
            val actualPinned = response.optBoolean("pinned", pinned)
            chatStore.updatePinned(threadId, actualPinned)
            val current = conversationsById[threadId]
            if (current != null && current.isPinned != actualPinned) {
                val updated = current.copy(isPinned = actualPinned)
                conversations = conversations
                    .map { if (it.id == threadId) updated else it }
                    .sortedForInbox()
                conversationsById = conversationsById + (threadId to updated)
            }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Fetches the thread's live chat theme from Instagram when stale so theme
     * changes made on other clients or by other participants appear in InstaDM.
     */
    private fun syncChatTheme(threadId: String) {
        val conversation = conversation(threadId) ?: return
        if (!conversation.canCustomizeTheme() || conversation.isMessageRequest) return
        val now = System.currentTimeMillis()
        val lastSynced = themeSyncedAt[threadId] ?: 0L
        if (lastSynced > 0L && now - lastSynced < THREAD_STALE_MS) return
        themeSyncedAt[threadId] = now
        scope.launch {
            runCatching {
                val catalog = parseChatThemeCatalog(
                    repository.loadChatThemes(conversation.threadFbid),
                )
                persistChatTheme(threadId, catalog.activeTheme)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                // Allow retry on next open when offline or transient failure.
                themeSyncedAt.remove(threadId)
            }
        }
    }

    private suspend fun persistChatTheme(threadId: String, rawTheme: ChatTheme?) {
        val theme = rawTheme?.takeUnless { it.themeId == DefaultChatThemeID }
        val storedId = theme?.themeId.orEmpty()
        chatStore.updateChatTheme(threadId, storedId, storedChatThemeJson(theme))
        updateConversationSummary(threadId) {
            if (it.chatThemeId == storedId && it.chatTheme == theme) {
                it
            } else {
                it.copy(chatThemeId = storedId, chatTheme = theme)
            }
        }
    }

    /**
     * Loads the global chat theme catalog plus this conversation's active
     * theme. Returns null when the request fails or the thread is a draft.
     */
    suspend fun loadChatThemes(threadId: String): ChatThemeCatalog? {
        val conversation = conversation(threadId) ?: return null
        if (!conversation.canCustomizeTheme()) return null
        return runCatching {
            val catalog = parseChatThemeCatalog(repository.loadChatThemes(conversation.threadFbid))
            themeSyncedAt[threadId] = System.currentTimeMillis()
            persistChatTheme(threadId, catalog.activeTheme)
            catalog
        }.getOrNull()
    }

    /**
     * Applies a chat theme to a conversation and caches the resolved colors.
     * Passing [DefaultChatThemeID] removes the theme. Returns null on success
     * or an error message on failure.
     */
    suspend fun setChatTheme(threadId: String, themeId: String): String? {
        val conversation = conversation(threadId)
            ?: return appContext.getString(R.string.chat_theme_failed)
        if (!conversation.canCustomizeTheme()) {
            return appContext.getString(R.string.chat_theme_failed)
        }
        return runCatching {
            val response = if (themeId == DefaultChatThemeID) {
                repository.clearChatTheme(conversation.longThreadId)
            } else {
                repository.setChatTheme(conversation.longThreadId, themeId)
            }
            themeSyncedAt[threadId] = System.currentTimeMillis()
            persistChatTheme(threadId, parseChatThemeResponse(response))
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Leaves a group thread and removes it from local storage. Returns null on
     * success or an error message on failure.
     */
    suspend fun leaveGroup(threadId: String): String? {
        return runCatching {
            repository.leaveGroup(threadId)
            clearThreadLocalState(threadId)
            chatStore.deleteThread(threadId)
            removeConversationSummary(threadId)
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Blocks the other account in a direct conversation and removes its DM
     * from local storage. Returns null on success or an error message.
     */
    suspend fun blockUser(threadId: String): String? {
        return runCatching {
            val target = resolveBlockTarget(threadId)
                ?: error("No account to block in this chat")
            repository.setUserBlocked(target.igId, true)
            chatStore.saveBlockedUser(
                BlockedUserEntity(
                    igId = target.igId,
                    fbid = target.fbid,
                    name = target.name,
                    username = target.username,
                    avatarUrl = target.avatarUrl,
                ),
            )
            clearThreadLocalState(threadId)
            chatStore.deleteThread(threadId)
            removeConversationSummary(threadId)
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /** Unblocks an account from the account menu list. Returns null on success or an error message. */
    suspend fun unblockUser(igId: String): String? {
        return runCatching {
            repository.setUserBlocked(igId, false)
            chatStore.removeBlockedUser(igId)
            scope.launch { runCatching { mailboxSync.fetchAndStore() } }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    private suspend fun resolveBlockTarget(threadId: String): BlockTarget? {
        val current = conversation(threadId) ?: return null
        if (current.isGroup || current.draftRecipientFbid.isNotBlank()) return null
        current.blockTarget()?.let { return it }
        chatStore.ingestThread(repository.loadThread(threadId))
        return chatStore.threadWithParticipants(threadId)
            ?.toConversation(previous = current)
            ?.blockTarget()
    }

    /**
     * Deletes a thread from the viewer's inbox on Instagram and removes it from
     * local storage. When [markAsSpam] is true, future requests from the sender
     * are routed to spam. Returns null on success or an error message on failure.
     */
    suspend fun deleteThread(threadId: String, markAsSpam: Boolean = false): String? {
        return runCatching {
            repository.deleteThread(threadId, markAsSpam)
            clearThreadLocalState(threadId)
            chatStore.deleteThread(threadId)
            removeConversationSummary(threadId)
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    /**
     * Accepts a pending or spam message request on Instagram and moves it into
     * the main inbox. Returns null on success or an error message on failure.
     */
    suspend fun acceptMessageRequest(threadId: String): String? {
        return runCatching {
            val response = repository.acceptMessageRequest(threadId)
            val systemFolder = response.optString("system_folder").trim().uppercase()
                .ifBlank { InboxFolder.Inbox.protocolName }
            val folder = response.optString("folder").trim()
            chatStore.updateFolder(threadId, systemFolder, folder)
            val current = conversationsById[threadId]
            if (current != null && current.systemFolder != systemFolder) {
                val updated = current.copy(systemFolder = systemFolder)
                requestConversations = requestConversations.filterNot { it.id == threadId }
                spamConversations = spamConversations.filterNot { it.id == threadId }
                if (systemFolder !in READ_REQUEST_FOLDERS) {
                    val merged = (conversations.filterNot { it.id == threadId } + updated)
                        .sortedForInbox()
                    conversations = merged
                }
                conversationsById = conversationsById + (threadId to updated)
            }
            null
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            describeError(error)
        }
    }

    private fun clearThreadLocalState(threadId: String) {
        readJobs.remove(threadId)?.cancel()
        activityJobs.remove(threadId)?.cancel()
        typingIdleJobs.remove(threadId)?.cancel()
        clearTyping(threadId)
        markedRead.remove(threadId)
        closeThread(threadId)
    }

    private fun updateConversationSummary(
        threadId: String,
        transform: (Conversation) -> Conversation,
    ) {
        val current = conversationsById[threadId] ?: return
        val updated = transform(current)
        if (updated == current) return
        conversations = conversations.map { if (it.id == threadId) updated else it }
        requestConversations = requestConversations.map { if (it.id == threadId) updated else it }
        spamConversations = spamConversations.map { if (it.id == threadId) updated else it }
        conversationsById = conversationsById + (threadId to updated)
    }

    private fun removeConversationSummary(threadId: String) {
        if (!conversationsById.containsKey(threadId)) return
        conversations = conversations.filterNot { it.id == threadId }
        requestConversations = requestConversations.filterNot { it.id == threadId }
        spamConversations = spamConversations.filterNot { it.id == threadId }
        conversationsById = conversationsById - threadId
    }

    /**
     * Refetches thread detail in the background after a membership mutation so
     * server-generated activity notices and unnamed-group titles appear right
     * away instead of waiting for the staleness window.
     */
    private fun syncThreadNow(threadId: String) {
        scope.launch {
            runCatching { repository.loadThread(threadId) }
                .onSuccess { json -> chatStore.ingestThread(json) }
        }
    }

    /**
     * Reloads a thread after an upload. Reports failure instead of hiding it,
     * so the caller can tell the user the group details are stale.
     */
    private suspend fun refreshThreadMetadata(threadId: String): Boolean = try {
        chatStore.ingestThread(repository.loadThread(threadId))
        true
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        false
    }

    /** Decodes a picked photo, shrinks it, and returns the bytes for the avatar upload. */
    private suspend fun readGroupAvatar(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        val target = File(appContext.cacheDir, "group-avatar-${System.nanoTime()}.jpg")
        try {
            val compressed = ImageCompressor.compressToJpeg(
                context = appContext,
                uri = uri,
                target = target,
                maxBytes = GROUP_AVATAR_MAX_BYTES,
                maxEdge = GROUP_AVATAR_MAX_EDGE,
            )
            if (compressed == null) null else target.readBytes()
        } finally {
            target.delete()
        }
    }

    /**
     * Marks the thread read up to [messageId], or the newest incoming server
     * message when blank. Bursts are coalesced: a newer target replaces the
     * pending receipt, the receipt is sent after the burst settles, and one
     * thread is not read more than once per [READ_MIN_INTERVAL_MS].
     * Failures clear the marker so the next view or incoming message can retry.
     *
     * [fromSend] keeps the server's read state consistent with a reply: a
     * thread the viewer replies to is marked read even when the viewer hides
     * receipts, because replying would otherwise leave an unseen message with
     * a sent message after it.
     *
     * Hidden reaction-log rows clear locally, immediately when no visible
     * incoming message is unread and otherwise with the accepted receipt;
     * they never name a receipt.
     */
    fun markRead(threadId: String, messageId: String = "", fromSend: Boolean = false) {
        if (!AppVisibility.isForeground) return
        val conversation = conversation(threadId) ?: return
        if (conversation.systemFolder in READ_REQUEST_FOLDERS) {
            // Instagram rejects a viewer receipt until the request is accepted,
            // but the message has still been seen; clear the local badge.
            markLocallyRead(threadId)
            return
        }
        if (!shouldPublishReadReceipt(settings.current.sendReadReceipts, fromSend)) {
            markLocallyRead(threadId)
            return
        }
        // Hidden reaction-log rows have no receipt Instagram accepts, so the
        // viewer's look at the chat is the only signal that clears them; with
        // a visible message still unread, the accepted receipt clears them.
        markActivityRead(threadId)

        val target = readReceiptTarget(messagesFor(threadId), messageId)
        if (target.isBlank() || markedRead[threadId] == target) return

        markedRead[threadId] = target
        readJobs.remove(threadId)?.cancel()

        var sent = false
        val job = scope.launch {
            try {
                delay(READ_DEBOUNCE_MS)
                if (markedRead[threadId] != target) return@launch

                val sinceLast = System.currentTimeMillis() - (lastReadAt[threadId] ?: 0L)
                if (sinceLast < READ_MIN_INTERVAL_MS) {
                    delay(READ_MIN_INTERVAL_MS - sinceLast)
                }
                if (!AppVisibility.isForeground || markedRead[threadId] != target) return@launch
                if (!shouldPublishReadReceipt(settings.current.sendReadReceipts, fromSend)) {
                    return@launch
                }

                val current = conversation(threadId) ?: return@launch
                val currentTarget = messagesFor(threadId).firstOrNull { it.id == target }
                val targetTimestamp = currentTarget?.timestampMs ?: 0L
                lastReadAt[threadId] = System.currentTimeMillis()
                sent = true
                runCatching {
                    outbox.enqueueMarkRead(
                        threadId = threadId,
                        messageId = target,
                        longThreadId = current.longThreadId,
                        timestampMs = targetTimestamp,
                    )
                }.onFailure {
                    if (markedRead[threadId] == target) {
                        markedRead.remove(threadId)
                    }
                }
            } finally {
                // A coalesced or deferred target was never sent, so leave it
                // eligible for the next view or foreground transition.
                if (!sent && markedRead[threadId] == target) {
                    markedRead.remove(threadId)
                }
            }
        }
        readJobs[threadId] = job
    }

    /** Cancels a debounced receipt and lets the next view send it once receipts return. */
    fun cancelPendingReadReceipts() {
        readJobs.values.forEach { it.cancel() }
        readJobs.clear()
        markedRead.clear()
        scope.launch { runCatching { outbox.cancelPendingReadReceipts() } }
    }

    /** Clears the inbox badge without asking Instagram to publish a receipt. */
    private fun markLocallyRead(threadId: String) {
        val watermark = requestReadWatermark(messagesFor(threadId))
        scope.launch { chatStore.markThreadReadIncludingActivity(threadId, watermark) }
    }

    /** Clears settled hidden activity; see [ChatStore.markActivityReadIfSettled]. */
    private fun markActivityRead(threadId: String) {
        activityJobs.remove(threadId)?.cancel()
        activityJobs[threadId] = scope.launch {
            if (!AppVisibility.isForeground) return@launch
            chatStore.markActivityReadIfSettled(threadId)
        }
    }

    /**
     * Applies an incoming typing signal. Instagram sends one while the other
     * person types and a stop signal when they send, but either can be missed,
     * so each sender expires on its own.
     */
    private fun applyTyping(event: RealtimeEvent) {
        val threadId = conversations
            .firstOrNull { conversation ->
                (event.threadId.isNotBlank() && conversation.id == event.threadId) ||
                    (event.longThreadId.isNotBlank() &&
                        conversation.longThreadId == event.longThreadId)
            }
            ?.id
            ?: return

        val igId = event.participantIgId
        // A group can have several people typing at once, so each sender keeps
        // its own expiry instead of one timer per thread.
        val key = "$threadId/$igId"
        typingExpiry.remove(key)?.cancel()

        if (event.activityStatus == 0) {
            setTypingSenders(threadId, typingSenders[threadId].orEmpty().withoutTypingSender(igId))
            return
        }

        setTypingSenders(threadId, typingSenders[threadId].orEmpty().withTypingSender(igId))
        typingExpiry[key] = scope.launch {
            delay(TYPING_TTL_MS)
            typingExpiry.remove(key)
            setTypingSenders(threadId, typingSenders[threadId].orEmpty().withoutTypingSender(igId))
        }
    }

    private fun setTypingSenders(threadId: String, senders: List<Long>) {
        if (senders.isEmpty()) {
            typingSenders.remove(threadId)
        } else {
            typingSenders[threadId] = senders
        }
    }

    private fun applyPresence(event: RealtimeEvent) {
        if (!settings.current.showOnlineStatus) return
        val fbid = event.participantFbid
        if (fbid == 0L) return
        presenceByFbid[fbid] = UserPresence(event.presenceStatus, event.lastActiveSeconds)
    }

    fun clearPresence() {
        presenceByFbid.clear()
    }

    /** Latest known presence for [fbid], or null when disabled or unknown. */
    fun presenceFor(fbid: Long): UserPresence? =
        if (settings.current.showOnlineStatus) presenceByFbid[fbid] else null

    /** Latest known presence for a one-to-one thread's other participant, or null. */
    fun presenceForThread(threadId: String): UserPresence? {
        if (!settings.current.showOnlineStatus) return null
        val conversation = conversation(threadId) ?: return null
        if (conversation.isGroup) return null
        val otherFbid = conversation.participants.firstOrNull()?.fbid?.takeIf { it != 0L }
            ?: conversation.draftRecipientFbid.toLongOrNull()?.takeIf { it != 0L }
            ?: return null
        return presenceByFbid[otherFbid]
    }

    /**
     * Registers direct-chat FBIDs for presence updates. [PresenceSubscriptions]
     * deduplicates and replays them whenever a watch client starts or restarts.
     */
    private fun requestPresenceFor(
        inbox: List<Conversation>,
        requests: List<Conversation>,
        spam: List<Conversation>,
    ) {
        val fbids = mutableListOf<Long>()
        for (conversation in inbox + requests + spam) {
            if (conversation.isGroup) continue
            val fbid = conversation.participants.firstOrNull()?.fbid?.takeIf { it != 0L } ?: continue
            fbids += fbid
        }
        if (fbids.isNotEmpty()) sendPresenceRequest(fbids)
    }

    private fun sendPresenceRequest(fbids: List<Long>) {
        val app = appContext.applicationContext as? InstaDmApplication
        if (app != null) {
            app.backgroundSync.requestPresence(fbids)
        } else {
            RealtimeService.requestPresence(fbids)
        }
    }

    /**
     * Reports that the viewer is typing. The signal is rate limited to one ping
     * per [TYPING_PING_MS] and cleared after [TYPING_TTL_MS] without a keystroke,
     * which is roughly when Instagram forgets it anyway.
     */
    fun notifyTyping(threadId: String) {
        if (!settings.current.sendTypingIndicators) return
        if (conversation(threadId) == null) return

        typingIdleJobs.remove(threadId)?.cancel()
        typingIdleJobs[threadId] = scope.launch {
            delay(TYPING_TTL_MS)
            typingIdleJobs.remove(threadId)
            clearTyping(threadId)
        }

        val now = System.currentTimeMillis()
        if (now - (typingPingedAt[threadId] ?: 0L) < TYPING_PING_MS) return
        typingPingedAt[threadId] = now
        sendTyping(threadId, true)
    }

    /** Clears typing signals that were already sent when the viewer turns them off. */
    fun stopSendingTypingIndicators() {
        typingIdleJobs.values.forEach { it.cancel() }
        typingIdleJobs.clear()
        typingPingedAt.keys.toList().forEach { clearTyping(it) }
    }

    /** Clears a typing signal that was already sent, if any. */
    private fun clearTyping(threadId: String) {
        if (typingPingedAt.remove(threadId) == null) return
        sendTyping(threadId, false)
    }

    private fun sendTyping(threadId: String, typing: Boolean) {
        val app = appContext.applicationContext as? InstaDmApplication
        if (app != null) {
            app.backgroundSync.setTyping(threadId, typing)
        } else {
            RealtimeService.setTyping(threadId, typing)
        }
    }

    private fun stopTyping(threadId: String) {
        typingIdleJobs.remove(threadId)?.cancel()
        clearTyping(threadId)
    }

    internal fun observeRestrictedParts(threadId: String) = chatStore.observeRestrictedParts(threadId)

    /** Downloads an attachment through the Go client into the app cache. */
    suspend fun downloadMedia(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ): File {
        require(!media.isRestricted) { "Attachment is unavailable or restricted" }
        suspend fun current(): MessageMedia {
            val stored = requireNotNull(chatStore.downloadableAttachment(threadId, messageId, media.partIndex)) {
                "Attachment is unavailable or restricted"
            }.toMessageMedia()
            require(!stored.isRestricted && stored.type == media.type && stored.targetId == media.targetId) {
                "Attachment identity changed; reopen the media"
            }
            return stored
        }
        val stored = current()
        val sentFile = withContext(Dispatchers.IO) {
            currentSentCacheFile(File(appContext.cacheDir, "media"), stored.localPath)
        }
        val file = sentFile ?: repository.downloadMedia(threadId, messageId, stored)
        current()
        require(withContext(Dispatchers.IO) { usableCacheFile(file) }) { "Media cache file is unavailable" }
        chatStore.markAttachmentReady(messageId, media.partIndex, file.absolutePath)
        current()
        if (media.isVoiceNote && media.waveform.isEmpty()) {
            launchWaveformExtraction(messageId, media.partIndex, file)
        }
        return file
    }

    /** Asks Instagram to transcribe one voice-note attachment and persists the result in Room. */
    suspend fun transcribeAudio(
        threadId: String,
        messageId: String,
        partIndex: Int,
        attachmentFbid: String,
    ): String {
        suspend fun verify() {
            require(settings.current.voiceTranscriptionConsent) { "Voice transcription requires consent" }
            val stored = requireNotNull(chatStore.downloadableAttachment(threadId, messageId, partIndex))
            require(stored.kind == "audio" && attachmentFbid.isNotBlank() && stored.remoteFbid == attachmentFbid) {
                "Voice attachment changed or is unavailable"
            }
        }
        verify()
        val text = repository.transcribeAudio(attachmentFbid)
        verify()
        require(chatStore.setAttachmentTranscript(threadId, messageId, partIndex, attachmentFbid, text)) { "Voice attachment changed or transcription was empty" }
        verify()
        return text
    }

    /** Ensures a visible voice note without a server waveform gets one decoded on device. */
    fun ensureVoiceWaveform(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ) {
        if (!media.isVoiceNote || media.waveform.isNotEmpty()) return
        val key = "$messageId:${media.partIndex}"
        if (!waveformRequested.add(key)) return

        scope.launch {
            if (!messageId.startsWith("local:")) {
                try {
                    downloadMedia(threadId, messageId, media)
                } catch (cancelled: CancellationException) {
                    waveformRequested.remove(key)
                    throw cancelled
                } catch (_: Exception) {
                    waveformRequested.remove(key)
                }
            } else {
                val localFile = withContext(Dispatchers.IO) { localVoiceFile(media) }
                if (localFile != null) launchWaveformExtraction(messageId, media.partIndex, localFile)
                else waveformRequested.remove(key)
            }
        }
    }

    private fun launchWaveformExtraction(
        messageId: String,
        partIndex: Int,
        file: File,
    ) {
        val key = "$messageId:$partIndex"
        if (!waveformExtracting.add(key)) return
        scope.launch {
            try {
                val bars = extractAudioWaveform(file)
                if (bars.isNotEmpty()) {
                    chatStore.setAttachmentWaveform(messageId, partIndex, bars)
                }
            } finally {
                waveformExtracting.remove(key)
            }
        }
    }

    private fun updateConversation(threadId: String, transform: (Conversation) -> Conversation) {
        val current = conversations
        val index = current.indexOfFirst { it.id == threadId }
        if (index < 0) return
        val updated = transform(current[index])
        if (updated == current[index]) return
        val next = current.toMutableList()
        next[index] = updated
        conversations = next
        conversationsById = next.associateBy { it.id }
    }

    private fun updateActiveThread(
        threadId: String,
        transform: (ActiveThreadState) -> ActiveThreadState,
    ) {
        val current = activeThread
        if (current.threadId != threadId) return
        val updated = transform(current)
        if (updated != current) {
            activeThread = updated
        }
    }

    private fun updateActiveMessage(
        threadId: String,
        messageId: String,
        transform: (ChatMessage) -> ChatMessage,
    ) {
        updateActiveThread(threadId) { current ->
            val index = current.messages.indexOfFirst { it.id == messageId }
            if (index < 0) return@updateActiveThread current

            val message = current.messages[index]
            val updated = transform(message)
            if (updated == message) return@updateActiveThread current

            val messages = current.messages.toMutableList()
            messages[index] = updated
            current.copy(messages = messages)
        }
    }

    private fun describeError(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
}

/**
 * The direct chat that already contains the account, if any. A group lists its
 * members as participants too, so matching one would open the group instead of
 * the person's DM.
 */
internal fun List<Conversation>.directConversationForRecipient(
    recipientFbid: String,
    igId: String,
): Conversation? = firstOrNull { conversation ->
    !conversation.isGroup && conversation.participants.any { participant ->
        (recipientFbid.isNotBlank() && participant.fbid.toString() == recipientFbid) ||
            (igId.isNotBlank() && participant.igId == igId)
    }
}

/** Typing senders in arrival order, without duplicates. */
internal fun List<Long>.withTypingSender(igId: Long): List<Long> =
    if (igId in this) this else this + igId

internal fun List<Long>.withoutTypingSender(igId: Long): List<Long> = filterNot { it == igId }
