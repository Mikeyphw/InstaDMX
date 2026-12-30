package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.media.limitedMediaPolicy
import io.github.mikeyphw.instadmx.media.limitedPolicy
import io.github.mikeyphw.instadmx.media.reconcileAttachmentPolicies
import io.github.mikeyphw.instadmx.media.restrictedNotice
import androidx.room.withTransaction
import com.goldrift.instadm.data.db.AppMetaEntity
import com.goldrift.instadm.data.db.AttachmentEntity
import com.goldrift.instadm.data.db.BlockedUserEntity
import com.goldrift.instadm.data.db.InstaDmDatabase
import com.goldrift.instadm.data.db.MessageEntity
import com.goldrift.instadm.data.db.MessageStatus
import com.goldrift.instadm.data.db.MessageWithMedia
import com.goldrift.instadm.data.db.ReadReceiptEntity
import com.goldrift.instadm.data.db.ParticipantEntity
import com.goldrift.instadm.data.db.PinnedMessageEntity
import com.goldrift.instadm.data.db.ReactionEntity
import com.goldrift.instadm.data.db.ThreadEntity
import com.goldrift.instadm.data.db.ThreadUnreadCount
import com.goldrift.instadm.data.db.ThreadWithParticipants
import com.goldrift.instadm.service.SyncIncomingMessage
import com.goldrift.instadm.service.ThreadSyncSnapshot
import com.goldrift.instadm.service.ThreadUnreadResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Messages kept per thread; older rows are pruned after each ingest. */
private const val MESSAGE_RETENTION = 10_000

/** SQLite caps bound parameters per statement at 999 on API 24; stay well under. */
internal const val SQLITE_BIND_CHUNK = 500

/** Kind the Go core assigns to like/reaction activity entries. */
internal const val REACTION_LOG_KIND = "reaction-log"

/**
 * Watermark a read of the chat records: the visible message a receipt
 * names, and hidden activity rows cleared by the same write. The max
 * keeps the watermark monotonic when the hidden row is older.
 */
internal fun coveredReadWatermark(visibleWatermarkMs: Long, activityWatermarkMs: Long): Long =
    maxOf(visibleWatermarkMs, activityWatermarkMs)

private const val META_INBOX_SYNCED_AT = "inbox_synced_at"
private const val META_VIEWER_ID = "viewer_ig_id"
private const val META_VIEWER_USERNAME = "viewer_username"
private const val META_VIEWER_NAME = "viewer_name"
private const val META_VIEWER_FBID = "viewer_fbid"
private const val META_VIEWER_AVATAR = "viewer_avatar"

/** The logged-in account's display data, used by the inbox header. */
data class ViewerProfile(
    val name: String = "",
    val avatarUrl: String = "",
)

/** The persisted paging state after an older page, for the UI state to apply. */
data class OlderPageResult(
    /** Messages that survived the retention prune. */
    val added: Int,
    val oldestCursor: String,
    val hasMoreOlder: Boolean,
)

/**
 * Whether an older page leaves history behind it.
 *
 * Messages the page stored prove the history continues, because Instagram
 * sometimes ends a page early with `has_next_page = false` while older
 * messages remain. Trusting that flag there stranded the reader at the page's
 * start for good. A page that stored nothing (an overlap) only continues while
 * the server still claims more, and a page whose rows the retention prune
 * removed ends it because the history can no longer be shown.
 */
internal fun olderPageHasMore(
    cursorAdvanced: Boolean,
    pageMessageCount: Int,
    added: Int,
    retained: Int,
    serverHasMore: Boolean,
): Boolean {
    if (!cursorAdvanced) return false
    return when {
        retained > 0 -> true
        added > 0 -> false
        else -> serverHasMore && pageMessageCount > 0
    }
}

/**
 * Owns the Room database and turns normalized Go JSON into entities. The UI
 * observes flows from here; nothing in this class talks to the network.
 *
 * Ingesting is idempotent: the same mailbox, thread page, or realtime message
 * can be applied repeatedly without duplicating rows. Messages arriving from
 * Instagram never resurrect a tombstone.
 */
class ChatStore(
    private val db: InstaDmDatabase,
    /** Per-thread message cap; tests lower it to exercise the prune path. */
    private val retention: Int = MESSAGE_RETENTION,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val threadDao = db.threads()
    private val messageDao = db.messages()
    private val pinnedMessageDao = db.pinnedMessages()
    private val readReceiptDao = db.readReceipts()
    private val blockedUserDao = db.blockedUsers()
    private val metaDao = db.appMeta()

    @Volatile
    private var cachedViewerFbid: Long? = null

    @Volatile
    private var cachedViewerIgId: String? = null

    fun observeInbox(): Flow<List<ThreadWithParticipants>> = threadDao.observeInbox()

    fun observeFolder(folder: String): Flow<List<ThreadWithParticipants>> =
        threadDao.observeFolder(folder)

    fun observeFolderCount(folder: String): Flow<Int> = threadDao.observeFolderCount(folder)

    /** Unread incoming messages per thread, used by the inbox badges. */
    fun observeUnreadCounts(): Flow<List<ThreadUnreadCount>> = threadDao.observeUnreadCounts()

    /** Incoming messages newer than the viewer's read watermark in one thread. */
    suspend fun unreadCount(threadId: String): Int = threadDao.unreadCount(threadId)

    /**
     * Threads with cached unread rows, newest activity first. The inbox
     * reconcile pass refetches them to learn reads made outside this app.
     */
    suspend fun unreadThreadIds(limit: Int): List<String> = threadDao.unreadThreadIds(limit)

    /**
     * Threads whose incoming preview is newer than the watermark and the cache:
     * a message this process never fetched, so the badge cannot be computed
     * locally. Newest activity first.
     */
    suspend fun threadIdsWithUnseenPreview(limit: Int): List<String> =
        threadDao.threadIdsWithUnseenPreview(limit)

    suspend fun threadSyncSnapshots(): Map<String, ThreadSyncSnapshot> =
        threadDao.syncSnapshots().associate { row ->
            row.id to ThreadSyncSnapshot(
                lastMessageTs = row.lastMessageTs,
                messagesSyncedAt = row.messagesSyncedAt,
            )
        }

    suspend fun knownMessageIds(threadId: String): Set<String> =
        if (threadId.isBlank()) emptySet() else messageDao.messageIds(threadId).toHashSet()

    suspend fun unreadIncomingForSync(
        threadId: String,
    ): ThreadUnreadResult {
        val thread = threadDao.thread(threadId)
            ?: return ThreadUnreadResult(
                isMuted = false,
                unreadIncoming = emptyList(),
            )
        val unread = messageDao.unreadIncoming(threadId).map { entity ->
            SyncIncomingMessage(
                id = entity.id,
                text = entity.text,
                senderName = entity.senderName,
                senderFbid = entity.senderFbid,
                timestampMs = entity.timestampMs,
                kind = entity.kind,
            )
        }
        return ThreadUnreadResult(
            isMuted = thread.isMuted,
            unreadIncoming = unread,
        )
    }

    fun observeThread(threadId: String): Flow<List<MessageWithMedia>> =
        messageDao.observeThread(threadId)

    /** Observes the newest [limit] visible messages in descending order. */
    fun observeThreadWindow(threadId: String, limit: Int): Flow<List<MessageWithMedia>> =
        messageDao.observeThreadWindowDesc(threadId, limit)

    suspend fun searchMessages(matchQuery: String, limit: Int): List<MessageWithMedia> =
        messageDao.searchMessages(matchQuery, limit)

    suspend fun searchMessagesLike(needle: String, limit: Int): List<MessageWithMedia> =
        messageDao.searchMessagesLike(needle, limit)

    fun observePinnedMessages(threadId: String): Flow<List<PinnedMessageEntity>> =
        pinnedMessageDao.observeThread(threadId)

    /** Per-participant read watermarks, used for the group seen avatars. */
    fun observeReadReceipts(threadId: String): Flow<List<ReadReceiptEntity>> =
        readReceiptDao.observeThread(threadId)

    /** Accounts blocked from this app, newest first. */
    fun observeBlockedUsers(): Flow<List<BlockedUserEntity>> = blockedUserDao.observeAll()

    fun observeThreadMeta(threadId: String): Flow<ThreadWithParticipants?> =
        threadDao.observeThread(threadId)

    suspend fun threadWithParticipants(threadId: String): ThreadWithParticipants? =
        threadDao.threadWithParticipants(threadId)

    suspend fun viewer(key: String): String? = metaDao.get(key)

    /** Name and profile picture of the logged-in account. */
    suspend fun viewerProfile(): ViewerProfile = ViewerProfile(
        name = metaDao.get(META_VIEWER_NAME).orEmpty(),
        avatarUrl = metaDao.get(META_VIEWER_AVATAR).orEmpty(),
    )

    suspend fun threadExists(threadId: String): Boolean =
        threadId.isNotBlank() && threadDao.thread(threadId) != null

    suspend fun message(messageId: String): MessageEntity? =
        if (messageId.isBlank()) null else messageDao.message(messageId)

    /**
     * The activity entry Instagram wrote for a reaction, matched by the
     * reaction's own timestamp because the realtime delta carries no entry ID.
     */
    suspend fun reactionLog(threadId: String, timestampMs: Long): MessageEntity? =
        messageDao.activityLog(threadId, REACTION_LOG_KIND, timestampMs)

    suspend fun inboxSyncedAt(): Long? = metaDao.get(META_INBOX_SYNCED_AT)?.toLongOrNull()

    /** Applies `PolarisDirectInboxQuery` output: thread metadata and previews. */
    suspend fun ingestMailbox(json: JSONObject) {
        ingestFolderInternal(json, defaultSystemFolder = "", markInboxSynced = true)
    }

    /** Applies `IGDThreadListOffMsysPaginationQuery` output for a specific folder (`PENDING`, `SPAM`, or `INBOX`). */
    suspend fun ingestFolder(json: JSONObject, folder: String) {
        val normalized = folder.trim().uppercase()
        ingestFolderInternal(
            json = json,
            defaultSystemFolder = normalized,
            markInboxSynced = normalized == "INBOX",
        )
    }

    private suspend fun ingestFolderInternal(
        json: JSONObject,
        defaultSystemFolder: String,
        markInboxSynced: Boolean,
    ) {
        val parsed = withContext(Dispatchers.Default) { parseMailboxPayload(json) } ?: return
        val now = clock()

        db.withTransaction {
            val ids = parsed.threads.map { it.id }
            val existing = chunkedQuery(ids) { threadDao.threads(it) }.associateBy { it.id }

            val rows = parsed.threads.map { parsedThread ->
                val resolved = if (parsedThread.systemFolder.isBlank() && defaultSystemFolder.isNotBlank()) {
                    parsedThread.copy(systemFolder = defaultSystemFolder)
                } else {
                    parsedThread
                }
                resolved.toEntity(existing[resolved.id], now)
            }
            if (rows.isNotEmpty()) threadDao.upsertAll(rows)

            // Participants reference the thread row, so replace them afterwards.
            if (ids.isNotEmpty()) {
                chunkedForEach(ids) { threadDao.deleteParticipantsForThreads(it) }
            }
            if (parsed.participants.isNotEmpty()) {
                threadDao.upsertParticipants(parsed.participants)
            }

            parsed.viewerFbid?.let { cachedViewerFbid = it.takeIf { id -> id > 0 } }
            parsed.viewerIgId?.takeIf { it.isNotBlank() }?.let { cachedViewerIgId = it }
            val metaEntries = if (markInboxSynced) {
                parsed.viewerMeta + AppMetaEntity(META_INBOX_SYNCED_AT, now.toString())
            } else {
                parsed.viewerMeta
            }
            if (metaEntries.isNotEmpty()) metaDao.putAll(metaEntries)
        }
    }

    /** Applies `IGDThreadDetailQuery` output: thread metadata, messages, receipts. */
    suspend fun ingestThread(json: JSONObject) {
        val parsed = withContext(Dispatchers.Default) { parseThreadPayload(json) } ?: return
        val threadId = parsed.threadId

        val now = clock()
        db.withTransaction {
            val previous = threadDao.thread(threadId)
            val resolvedViewerIsAdmin = when {
                !parsed.hasAdminInfo -> previous?.viewerIsAdmin ?: false
                parsed.hasViewerIsAdmin -> parsed.viewerIsAdmin
                else -> {
                    val viewerIg = viewerIgId()
                    viewerIg.isNotBlank() && viewerIg in parsed.adminUserIds
                }
            }
            val resolvedAdminIds = if (parsed.hasAdminInfo) {
                encodeAdminUserIds(parsed.adminUserIds)
            } else {
                previous?.adminUserIds.orEmpty()
            }

            if (parsed.thread != null) {
                threadDao.upsert(
                    parsed.thread.toEntity(previous, now).copy(
                        adminUserIds = resolvedAdminIds,
                        viewerIsAdmin = resolvedViewerIsAdmin,
                    ),
                )
                threadDao.deleteParticipants(threadId)
                if (parsed.participants.isNotEmpty()) {
                    threadDao.upsertParticipants(parsed.participants)
                }
            } else if (previous == null) {
                threadDao.upsert(
                    ThreadEntity(
                        id = threadId,
                        adminUserIds = resolvedAdminIds,
                        viewerIsAdmin = resolvedViewerIsAdmin,
                        updatedAt = now,
                    ),
                )
            } else if (parsed.hasAdminInfo) {
                threadDao.updateAdminInfo(threadId, resolvedAdminIds, resolvedViewerIsAdmin, now)
            }

            upsertServerMessages(threadId, parsed.messages)
            pinnedMessageDao.deleteForThread(threadId)
            if (parsed.pinnedMessages.isNotEmpty()) {
                pinnedMessageDao.upsertAll(parsed.pinnedMessages)
            }
            if (previous == null || previous.oldestCursor.isBlank()) {
                threadDao.updateNewestPage(
                    threadId = threadId,
                    // A cursor names where the page stopped, so older messages
                    // may follow even when the server ends this page early; only
                    // an older page that returns nothing proves the start.
                    cursor = parsed.oldestCursor,
                    hasMore = parsed.hasMoreOlder || parsed.oldestCursor.isNotBlank(),
                    syncedAt = now,
                    now = now,
                )
            } else {
                // Refreshing the newest page must not rewind a cursor that older
                // pages have already advanced; only the sync time changes.
                threadDao.markSynced(threadId = threadId, syncedAt = now, now = now)
            }
            applyReadReceipts(threadId, parsed.readReceipts, now)
            updatePreviewFromNewest(threadId, now)
            messageDao.prune(threadId, retention)
        }
    }

    /**
     * Applies an `IGDMessageListOffMsysQuery` page: older messages only.
     * Returns null when the page does not name a thread. A page can overlap
     * what is cached and add nothing while its cursor still moves.
     */
    suspend fun ingestOlderPage(json: JSONObject): OlderPageResult? {
        val parsed = withContext(Dispatchers.Default) { parseOlderPagePayload(json) } ?: return null
        val threadId = parsed.threadId

        val now = clock()
        return db.withTransaction {
            val previous = threadDao.thread(threadId)
            if (previous == null) {
                threadDao.upsert(ThreadEntity(id = threadId, updatedAt = now))
            }
            val requestedCursor = previous?.oldestCursor.orEmpty()
            val before = messageDao.count(threadId)
            upsertServerMessages(threadId, parsed.messages)
            val added = messageDao.count(threadId) - before
            val cursor = parsed.oldestCursor
            // A page can overlap what is cached and add nothing while the cursor
            // still moves; only a cursor that fails to advance would make the
            // scroll loader retry the same page forever.
            val cursorAdvanced = cursor.isNotBlank() &&
                (requestedCursor.isBlank() || cursor != requestedCursor)
            messageDao.prune(threadId, retention)
            val retained = (messageDao.count(threadId) - before).coerceAtLeast(0)
            val hasMore = olderPageHasMore(
                cursorAdvanced = cursorAdvanced,
                pageMessageCount = parsed.messages.size,
                added = added,
                retained = retained,
                serverHasMore = parsed.hasMoreOlder,
            )
            // An empty last page names no cursor; keeping the one that was asked
            // for leaves the thread readable as "history ends here" instead of
            // blanking it, which would re-arm paging from the newest page.
            val nextCursor = cursor.ifBlank { requestedCursor }
            threadDao.updateOlderPage(
                threadId = threadId,
                cursor = nextCursor,
                hasMore = hasMore,
                now = now,
            )
            OlderPageResult(added = retained, oldestCursor = nextCursor, hasMoreOlder = hasMore)
        }
    }

    /** Records the viewer's own read watermark for a thread. */
    suspend fun markThreadRead(threadId: String, watermarkMs: Long) {
        if (threadId.isBlank() || watermarkMs <= 0) return
        threadDao.updateReadWatermark(threadId, watermarkMs, clock())
    }

    /**
     * Advances the read watermark to [visibleWatermarkMs] and over reaction-log
     * rows already unread at call time. Called where the viewer's read is
     * already established (an accepted receipt, or a folder Instagram will not
     * take a receipt for), so the write lands with that read, not before it.
     */
    suspend fun markThreadReadIncludingActivity(threadId: String, visibleWatermarkMs: Long) {
        if (threadId.isBlank()) return
        db.withTransaction {
            val activityMs = messageDao.newestUnreadActivity(threadId, REACTION_LOG_KIND) ?: 0L
            val watermark = coveredReadWatermark(visibleWatermarkMs, activityMs)
            if (watermark > 0) threadDao.updateReadWatermark(threadId, watermark, clock())
        }
    }

    /**
     * Clears reaction-log rows already unread at call time, but only when no
     * visible incoming message is unread: while a receipt is pending, that
     * receipt's own covering write clears the activity, so the badge keeps
     * matching the server until the receipt is accepted.
     */
    suspend fun markActivityReadIfSettled(threadId: String) {
        if (threadId.isBlank()) return
        db.withTransaction {
            if (threadDao.unreadMessageCount(threadId, REACTION_LOG_KIND) > 0) return@withTransaction
            val activityMs = messageDao.newestUnreadActivity(threadId, REACTION_LOG_KIND) ?: 0L
            if (activityMs > 0) threadDao.updateReadWatermark(threadId, activityMs, clock())
        }
    }

    /** The viewer's own FBID, used to key optimistic reactions. */
    suspend fun viewerFbid(): Long {
        cachedViewerFbid?.let { return it }
        return (metaDao.get(META_VIEWER_FBID)?.toLongOrNull() ?: 0L)
            .also { cachedViewerFbid = it }
    }

    /** The viewer's own Instagram user ID, used to evaluate group admin permissions. */
    suspend fun viewerIgId(): String {
        cachedViewerIgId?.let { return it }
        return metaDao.get(META_VIEWER_ID).orEmpty().also { cachedViewerIgId = it }
    }

    /** Adds or updates participants in a group thread and optionally updates its title. */
    suspend fun addParticipants(
        threadId: String,
        participants: List<ParticipantEntity>,
        title: String = "",
    ) {
        if (threadId.isBlank()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            val existing = threadDao.participants(threadId).associateBy { it.igUserId }
            val normalized = participants.mapNotNull { participant ->
                val igId = participant.igUserId.trim()
                if (igId.isEmpty()) {
                    null
                } else {
                    // Realtime membership deltas carry no nickname, so keep the
                    // one a thread fetch already stored for this member.
                    participant.copy(
                        threadId = threadId,
                        igUserId = igId,
                        nickname = participant.nickname.ifBlank {
                            existing[igId]?.nickname.orEmpty()
                        },
                    )
                }
            }
            if (normalized.isNotEmpty()) {
                threadDao.upsertParticipants(normalized)
            }
            if (title.isNotBlank()) {
                threadDao.updateTitle(threadId, title.trim(), now)
            }
        }
    }

    /** Removes one participant from a group thread by IG user ID and/or FBID. */
    suspend fun removeParticipant(
        threadId: String,
        userIgId: String = "",
        userFbid: Long = 0L,
    ) {
        if (threadId.isBlank()) return
        val trimmedIgId = userIgId.trim()
        if (trimmedIgId.isEmpty() && userFbid == 0L) return
        val now = clock()
        db.withTransaction {
            val resolvedIgId = trimmedIgId.ifBlank {
                if (userFbid != 0L) threadDao.participantByFbid(threadId, userFbid)?.igUserId.orEmpty() else ""
            }
            if (resolvedIgId.isNotEmpty()) {
                threadDao.deleteParticipantByIgId(threadId, resolvedIgId)
            }
            if (userFbid != 0L) {
                threadDao.deleteParticipantByFbid(threadId, userFbid)
            }
            if (resolvedIgId.isNotEmpty()) {
                val thread = threadDao.thread(threadId)
                if (thread != null) {
                    val admins = parseAdminUserIds(thread.adminUserIds)
                    if (resolvedIgId in admins) {
                        val remaining = admins.filterNot { it == resolvedIgId }
                        val viewerIg = viewerIgId()
                        threadDao.updateAdminInfo(
                            threadId = threadId,
                            adminUserIds = encodeAdminUserIds(remaining),
                            viewerIsAdmin = viewerIg.isNotBlank() && viewerIg in remaining,
                            now = now,
                        )
                    }
                }
            }
        }
    }

    /** Replaces the cached admin list for a group thread and updates `viewer_is_admin`. */
    suspend fun updateAdminUserIds(threadId: String, adminUserIds: List<String>) {
        if (threadId.isBlank()) return
        val now = clock()
        val cleaned = normalizeAdminUserIds(adminUserIds)
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            val viewerIg = viewerIgId()
            threadDao.updateAdminInfo(
                threadId = threadId,
                adminUserIds = encodeAdminUserIds(cleaned),
                viewerIsAdmin = viewerIg.isNotBlank() && viewerIg in cleaned,
                now = now,
            )
        }
    }

    /** Renames a group thread, for a local edit or a realtime `thread.name` delta. */
    suspend fun updateTitle(threadId: String, title: String) {
        val trimmed = title.trim()
        if (threadId.isBlank() || trimmed.isEmpty()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            threadDao.updateTitle(threadId, trimmed, now)
        }
    }

    /**
     * Sets a group photo, for a local edit or a realtime `thread.image` delta.
     * An empty URL removes the photo.
     */
    suspend fun updateAvatar(threadId: String, avatarUrl: String) {
        if (threadId.isBlank()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            threadDao.updateAvatar(threadId, avatarUrl.trim(), now)
        }
    }

    /** Updates a thread's mute flag from a local toggle or a realtime `thread.mute` delta. */
    suspend fun updateMuted(threadId: String, isMuted: Boolean) {
        if (threadId.isBlank()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            threadDao.updateMuted(threadId, isMuted, now)
        }
    }

    /** Updates a thread's pin flag from a local toggle or a realtime `thread.pin` delta. */
    suspend fun updatePinned(threadId: String, isPinned: Boolean) {
        if (threadId.isBlank()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            threadDao.updatePinned(threadId, isPinned, now)
        }
    }

    /** Returns the short thread FBID used by web GraphQL queries, or empty if unknown. */
    suspend fun threadFbid(threadId: String): String {
        if (threadId.isBlank()) return ""
        return threadDao.thread(threadId)?.let { it.threadFbid.ifBlank { it.id } }.orEmpty()
    }

    /** Caches the active chat theme for a conversation; an empty ID clears it. */
    suspend fun updateChatTheme(threadId: String, themeId: String, themeJson: String) {
        if (threadId.isBlank()) return
        val normalizedId = themeId.trim()
        val now = clock()
        db.withTransaction {
            val existing = threadDao.thread(threadId) ?: return@withTransaction
            if (existing.chatThemeId == normalizedId && existing.chatThemeJson == themeJson) {
                return@withTransaction
            }
            threadDao.updateChatTheme(threadId, normalizedId, themeJson, now)
        }
    }

    /** Moves a thread between system folders (`INBOX`, `PENDING`, `SPAM`). */
    suspend fun updateFolder(threadId: String, systemFolder: String, folder: String = "") {
        val normalized = systemFolder.trim().uppercase()
        if (threadId.isBlank() || normalized.isBlank()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            threadDao.updateFolder(threadId, normalized, folder.trim(), now)
        }
    }

    /**
     * Inserts the group a create call just made, so the chat opens before the
     * inbox page is fetched again. An existing row is left untouched.
     */
    suspend fun insertCreatedGroup(
        threadId: String,
        title: String,
        participants: List<ParticipantEntity>,
        adminUserIds: List<String>,
        viewerIsAdmin: Boolean,
        threadFbid: String = "",
    ) {
        if (threadId.isBlank()) return
        val now = clock()
        db.withTransaction {
            if (threadDao.thread(threadId) != null) return@withTransaction
            threadDao.upsert(
                ThreadEntity(
                    id = threadId,
                    threadFbid = threadFbid,
                    isGroup = true,
                    subtype = "IG_GROUP",
                    title = title.trim(),
                    lastActivityMs = now,
                    adminUserIds = encodeAdminUserIds(adminUserIds),
                    viewerIsAdmin = viewerIsAdmin,
                    updatedAt = now,
                ),
            )
            val normalized = participants.mapNotNull { participant ->
                val igId = participant.igUserId.trim()
                if (igId.isEmpty()) null else participant.copy(threadId = threadId, igUserId = igId)
            }
            if (normalized.isNotEmpty()) {
                threadDao.upsertParticipants(normalized)
            }
        }
    }

    /** Removes a thread and all its local rows after deletion or leaving a group. */
    suspend fun deleteThread(threadId: String) {
        if (threadId.isBlank()) return
        db.withTransaction {
            db.outbox().deleteForThread(threadId)
            threadDao.deleteThread(threadId)
        }
    }

    suspend fun saveBlockedUser(user: BlockedUserEntity) {
        if (user.igId.isBlank()) return
        blockedUserDao.upsert(user.copy(blockedAt = user.blockedAt.takeIf { it > 0 } ?: clock()))
    }

    suspend fun removeBlockedUser(igId: String) {
        if (igId.isBlank()) return
        blockedUserDao.delete(igId)
    }

    /** Applies a `message.new` realtime event. */
    suspend fun ingestRealtimeMessage(threadId: String, message: RealtimeMessage) {
        if (threadId.isBlank() || message.id.isBlank()) return

        val now = clock()
        val serverTimestamp = message.timestampMs.takeIf { it > 0 } ?: now
        db.withTransaction {
            if (threadDao.thread(threadId) == null) {
                threadDao.upsert(ThreadEntity(id = threadId, updatedAt = now))
            }
            val existing = messageDao.message(message.id)
            if (existing?.status == MessageStatus.DELETED) return@withTransaction

            val duplicate = message.offlineThreadingId
                .takeIf { it.isNotBlank() }
                ?.let { messageDao.byOtid(it) }
            // Read the pending row's attachments before deleting it: ON DELETE CASCADE
            // would otherwise drop locally recorded voice waveforms and cached paths.
            val duplicateMedia = duplicate
                ?.takeIf { it.id != message.id }
                ?.let { messageDao.attachments(it.id).associateBy { attachment -> attachment.partIndex } }
                .orEmpty()
            if (duplicate != null && duplicate.id != message.id) {
                messageDao.delete(duplicate.id)
            }

            // The echo of an optimistic reply may omit the quoted snapshot, so
            // fall back to the pending row that was just matched by OTID.
            val previous = existing?.withReplySnapshotFrom(duplicate) ?: duplicate
            val hasPendingSiblings = message.isFromViewer &&
                messageDao.hasPendingMessages(threadId, message.id)
            val timestamp = sentTimestamp(
                previous = previous,
                fromViewer = message.isFromViewer,
                serverMs = serverTimestamp,
                hasPendingSiblings = hasPendingSiblings,
            )
            val replyToId = message.replyToId.ifBlank { previous?.replyToId.orEmpty() }
            val storedReply = previous?.takeIf { it.replyToId == replyToId }
            val reply = message.reply
            val realtimeEditHistory = editHistoryToJson(message.editHistory)
            val realtimeEditedAt = message.editedAtMs.takeIf { it > 0 }
                ?: message.editHistory.maxOfOrNull { it.timestampMs }?.takeIf { it > 0 }
                ?: 0L
            // Realtime deltas do not carry nicknames; prefer the stored chat nickname
            // so cached search, replies, and pins stay consistent with the thread fetch.
            val resolvedSenderName = if (!message.isFromViewer && message.senderFbid != 0L) {
                val participant = threadDao.participantByFbid(threadId, message.senderFbid)
                participant?.nickname?.takeIf { it.isNotBlank() }
                    ?: message.senderName.ifBlank {
                        participant?.name?.ifBlank { participant.username }.orEmpty()
                    }
            } else {
                message.senderName
            }
            val entity = MessageEntity(
                id = message.id,
                localId = previous?.localId,
                threadId = threadId,
                senderFbid = message.senderFbid,
                senderName = resolvedSenderName,
                timestampMs = timestamp,
                kind = message.kind.ifBlank {
                    if (message.media.isEmpty()) "text" else "media"
                },
                text = message.text,
                mentionsJson = mentionsToJson(message.mentions)
                    .ifBlank { previous?.mentionsJson.orEmpty() },
                replyToId = replyToId,
                replyToText = reply?.text ?: storedReply?.replyToText.orEmpty(),
                replyToSender = reply?.senderName ?: storedReply?.replyToSender.orEmpty(),
                replyToIsFromViewer = reply?.isFromViewer
                    ?: storedReply?.replyToIsFromViewer
                    ?: false,
                replyToKind = reply?.kind ?: storedReply?.replyToKind.orEmpty(),
                replyToMediaCount = reply?.mediaCount ?: storedReply?.replyToMediaCount ?: 0,
                otid = message.offlineThreadingId,
                isFromViewer = message.isFromViewer,
                status = MessageStatus.SENT,
                seen = previous?.seen ?: false,
                mediaCount = message.media.size,
                editedAt = realtimeEditedAt.takeIf { it > 0 } ?: previous?.editedAt ?: 0,
                editHistoryJson = realtimeEditHistory.ifBlank {
                    previous?.editHistoryJson.orEmpty()
                },
                isForwarded = message.isForwarded || (previous?.isForwarded == true),
            )
            messageDao.upsertMessage(entity)

            if (message.media.isNotEmpty()) {
                val existingMedia = messageDao.attachments(message.id).associateBy { it.partIndex }
                messageDao.deleteAttachments(message.id)
                val incoming = message.media.map { media ->
                    media.toAttachmentEntity(message.id, media.partIndex)
                }
                messageDao.upsertAttachments(reconcileAttachmentPolicies(incoming, existingMedia, duplicateMedia))
            }

            updatePreviewAfterReplace(
                threadId = threadId,
                supersededId = duplicate?.id?.takeIf { it != message.id },
                messageId = entity.id,
                timestampMs = timestamp,
                text = entity.text,
                kind = entity.kind,
                fromViewer = entity.isFromViewer,
                senderFbid = entity.senderFbid,
                now = now,
            )
            messageDao.prune(threadId, retention)
        }
    }

    /** Stores the server message returned by a successful text send. */
    suspend fun ingestSentText(threadId: String, result: JSONObject, fallbackText: String) {
        val messageId = result.optString("message_id").ifBlank { result.optString("id") }
        if (threadId.isBlank() || messageId.isBlank()) return

        val now = clock()
        val timestamp = result.optLong("timestamp_ms").takeIf { it > 0 } ?: now
        val text = result.optString("text").ifBlank { fallbackText }
        db.withTransaction {
            if (threadDao.thread(threadId) == null) {
                threadDao.upsert(ThreadEntity(id = threadId, updatedAt = now))
            }
            messageDao.upsertMessage(
                MessageEntity(
                    id = messageId,
                    threadId = threadId,
                    timestampMs = timestamp,
                    kind = "text",
                    text = text,
                    otid = result.optString("offline_threading_id"),
                    isFromViewer = true,
                    status = MessageStatus.SENT,
                    isForwarded = result.optBoolean("is_forwarded"),
                ),
            )
            threadDao.updateLastMessage(
                threadId = threadId,
                messageId = messageId,
                timestampMs = timestamp,
                text = text,
                kind = "text",
                fromViewer = true,
                senderFbid = viewerFbid(),
                now = now,
            )
            messageDao.prune(threadId, retention)
        }
    }

    /** Replaces a pending text message with the server message after a send. */
    suspend fun completeOutgoingText(
        localMessageId: String,
        threadId: String,
        result: JSONObject,
        fallbackText: String,
    ) {
        val messageId = result.optString("message_id").ifBlank { result.optString("id") }
        val now = clock()
        val serverTimestamp = result.optLong("timestamp_ms").takeIf { it > 0 } ?: now
        val text = result.optString("text").ifBlank { fallbackText }
        db.withTransaction {
            if (messageId.isBlank()) {
                // Without a server ID the row stays local but becomes a normal
                // sent message; a later refresh reconciles it by OTID.
                messageDao.setStatus(localMessageId, MessageStatus.SENT)
                return@withTransaction
            }
            // A realtime echo can land before the HTTP response and replace the
            // pending row with the server one. Reuse whichever row still holds
            // the reply snapshot so the quote never drops out of the bubble.
            val pending = messageDao.message(localMessageId)
            val previous = pending
                ?: messageDao.message(messageId)
                ?: result.optString("offline_threading_id").trim()
                    .takeIf { it.isNotEmpty() }
                    ?.let { messageDao.byOtid(it) }
            val supersededId = previous?.id?.takeIf { it != messageId }
            if (supersededId != null) {
                messageDao.delete(supersededId)
            }
            val hasPendingSiblings = messageDao.hasPendingMessages(threadId, messageId)
            val timestamp = sentTimestamp(
                previous = previous,
                fromViewer = true,
                serverMs = serverTimestamp,
                hasPendingSiblings = hasPendingSiblings,
            )
            val responseMentions = mentionsToJson(parseMentions(result.optJSONArray("mentions")))
            messageDao.upsertMessage(
                MessageEntity(
                    id = messageId,
                    threadId = threadId,
                    timestampMs = timestamp,
                    kind = "text",
                    text = text,
                    mentionsJson = responseMentions.ifBlank { previous?.mentionsJson.orEmpty() },
                    replyToId = previous?.replyToId.orEmpty(),
                    replyToText = previous?.replyToText.orEmpty(),
                    replyToSender = previous?.replyToSender.orEmpty(),
                    replyToIsFromViewer = previous?.replyToIsFromViewer ?: false,
                    replyToKind = previous?.replyToKind.orEmpty(),
                    replyToMediaCount = previous?.replyToMediaCount ?: 0,
                    otid = result.optString("offline_threading_id"),
                    isFromViewer = true,
                    status = MessageStatus.SENT,
                    isForwarded = result.optBoolean("is_forwarded") ||
                        (previous?.isForwarded == true),
                ),
            )
            updatePreviewAfterReplace(
                threadId = threadId,
                supersededId = supersededId,
                messageId = messageId,
                timestampMs = timestamp,
                text = text,
                kind = "text",
                fromViewer = true,
                senderFbid = viewerFbid(),
                now = now,
            )
            messageDao.prune(threadId, retention)
        }
    }

    /**
     * Replaces a pending attachment with the server message. The local file is
     * kept until the realtime echo or the next refresh supplies CDN URLs, so
     * the bubble keeps its image instead of flashing empty.
     */
    suspend fun completeOutgoingMedia(
        localMessageId: String,
        threadId: String,
        result: JSONObject,
        kind: String,
        localPath: String,
        width: Int,
        height: Int,
        durationMs: Long,
        waveform: String = "",
    ) {
        val messageId = result.optString("message_id").ifBlank { result.optString("id") }
        val now = clock()
        val serverTimestamp = result.optLong("timestamp_ms").takeIf { it > 0 } ?: now
        db.withTransaction {
            if (messageId.isBlank()) {
                messageDao.setStatus(localMessageId, MessageStatus.SENT)
                val localUri = File(localPath).toURI().toString()
                messageDao.setAttachmentFile(localMessageId, 0, localPath, localUri)
                return@withTransaction
            }
            // An echo may already have swapped the pending row for the server
            // one, so reuse whichever row still holds the send time and quote.
            val pending = messageDao.message(localMessageId)
            val otid = result.optString("offline_threading_id")
            val previous = pending
                ?: messageDao.message(messageId)
                ?: otid.trim()
                    .takeIf { it.isNotEmpty() }
                    ?.let { messageDao.byOtid(it) }
            val supersededId = previous?.id?.takeIf { it != messageId }
            if (supersededId != null) {
                messageDao.delete(supersededId)
            }
            val hasPendingSiblings = messageDao.hasPendingMessages(threadId, messageId)
            val timestamp = sentTimestamp(
                previous = previous,
                fromViewer = true,
                serverMs = serverTimestamp,
                hasPendingSiblings = hasPendingSiblings,
            )
            messageDao.upsertMessage(
                completedMediaMessage(
                    messageId = messageId,
                    threadId = threadId,
                    timestampMs = timestamp,
                    kind = kind,
                    otid = otid,
                    previous = previous,
                ),
            )
            val localUri = File(localPath).toURI().toString()
            messageDao.upsertAttachments(
                listOf(
                    AttachmentEntity(
                        messageId = messageId,
                        partIndex = 0,
                        kind = kind,
                        url = localUri,
                        previewUrl = localUri,
                        width = width,
                        height = height,
                        durationMs = durationMs,
                        waveform = waveform.takeIf { it.isNotBlank() },
                        localPath = localPath,
                        downloadState = AttachmentEntity.DOWNLOAD_READY,
                    ),
                ),
            )
            updatePreviewAfterReplace(
                threadId = threadId,
                supersededId = supersededId,
                messageId = messageId,
                timestampMs = timestamp,
                text = "",
                kind = kind,
                fromViewer = true,
                senderFbid = viewerFbid(),
                now = now,
            )
            messageDao.prune(threadId, retention)
        }
    }

    /** Applies an edit (local action or realtime `message.edit`). */
    suspend fun editMessageText(messageId: String, text: String, editedAtMs: Long = 0L) {
        val now = clock()
        val at = editedAtMs.takeIf { it > 0 } ?: now
        db.withTransaction {
            val existing = messageDao.message(messageId) ?: return@withTransaction
            val existingHistory = parseEditHistoryJson(existing.editHistoryJson)
            val updatedHistory = if (existing.text != text && existing.text.isNotBlank()) {
                val previousTs = existing.editedAt.takeIf { it > 0 } ?: existing.timestampMs
                appendEditHistory(existingHistory, existing.text, previousTs)
            } else {
                existingHistory
            }
            val effectiveEditedAt = if (existing.text != text || existing.editedAt == 0L) {
                at
            } else {
                existing.editedAt
            }
            messageDao.editText(
                messageId = messageId,
                text = text,
                at = effectiveEditedAt,
                editHistoryJson = editHistoryToJson(updatedHistory),
            )
            pinnedMessageDao.updateText(messageId, text)
            threadDao.setLastMessage(
                threadId = existing.threadId,
                messageId = existing.id,
                timestampMs = existing.timestampMs,
                text = text,
                kind = existing.kind,
                fromViewer = existing.isFromViewer,
                senderFbid = existing.senderFbid,
                now = now,
            )
        }
    }

    /** Applies a local unsend or a realtime `message.delete`. */
    suspend fun tombstoneMessage(messageId: String) {
        val now = clock()
        db.withTransaction {
            val message = messageDao.message(messageId) ?: return@withTransaction
            messageDao.tombstone(messageId, now)
            pinnedMessageDao.deleteByMessageId(messageId)
            val newest = messageDao.newest(message.threadId)
            if (newest != null) {
                threadDao.setLastMessage(
                    threadId = message.threadId,
                    messageId = newest.id,
                    timestampMs = newest.timestampMs,
                    text = newest.text,
                    kind = newest.kind,
                    fromViewer = newest.isFromViewer,
                    senderFbid = newest.senderFbid,
                    now = now,
                )
            } else {
                threadDao.clearLastMessage(message.threadId, now)
            }
        }
    }

    /** Upserts one reaction, replacing the sender's previous emoji. */
    suspend fun setReaction(
        messageId: String,
        senderFbid: Long,
        emoji: String,
        isFromViewer: Boolean,
    ) {
        if (messageId.isBlank() || emoji.isBlank()) return
        if (senderFbid == 0L && !isFromViewer) return
        db.withTransaction {
            // Viewer reactions can carry a 0 placeholder FBID before metadata
            // loads or a different ID across sync paths; clearing prior viewer
            // rows keeps the one-reaction-per-viewer invariant intact.
            if (isFromViewer) {
                messageDao.deleteViewerReaction(messageId)
            }
            messageDao.upsertReactions(
                listOf(
                    ReactionEntity(
                        messageId = messageId,
                        senderFbid = senderFbid,
                        emoji = emoji,
                        isFromViewer = isFromViewer,
                        timestampMs = clock(),
                    ),
                ),
            )
        }
    }

    suspend fun removeReaction(messageId: String, senderFbid: Long) {
        if (messageId.isBlank()) return
        messageDao.deleteReaction(messageId, senderFbid)
    }

    suspend fun removeViewerReaction(messageId: String) {
        if (messageId.isBlank()) return
        messageDao.deleteViewerReaction(messageId)
    }

    /**
     * Records a local pin or unpin mutation. When Instagram returns the
     * authoritative [pinnedIds] list (for example after replacing the oldest
     * pin at the 3-pin cap), the table is reconciled to that exact order.
     */
    suspend fun setPinnedMessage(
        threadId: String,
        messageId: String,
        pinned: Boolean,
        pinnedIds: List<String> = emptyList(),
    ) {
        if (threadId.isBlank() || messageId.isBlank()) return
        db.withTransaction {
            val existing = pinnedMessageDao.forThread(threadId).associateBy { it.messageId }
            if (pinnedIds.isNotEmpty()) {
                val ordered = pinnedIds.mapIndexed { index, id ->
                    buildPinnedEntity(threadId, id, index, existing[id])
                }
                pinnedMessageDao.deleteForThread(threadId)
                pinnedMessageDao.upsertAll(ordered)
            } else if (pinned) {
                val nextOrder = (existing.values.maxOfOrNull { it.pinnedOrder } ?: -1) + 1
                pinnedMessageDao.upsert(buildPinnedEntity(threadId, messageId, nextOrder, existing[messageId]))
            } else {
                pinnedMessageDao.delete(threadId, messageId)
            }
        }
    }

    /**
     * Applies a realtime `message.pin` delta. Returns true when any newly
     * pinned message is not yet in Room so the caller can fetch the thread to
     * populate its preview text.
     */
    suspend fun applyPinEvent(
        threadId: String,
        pinnedIds: List<String>,
        unpinnedIds: List<String>,
    ): Boolean {
        if (threadId.isBlank()) return false
        var missingMetadata = false
        db.withTransaction {
            if (threadDao.thread(threadId) == null) return@withTransaction
            unpinnedIds.forEach { id ->
                if (id.isNotBlank()) pinnedMessageDao.delete(threadId, id)
            }
            if (pinnedIds.isNotEmpty()) {
                val existing = pinnedMessageDao.forThread(threadId).associateBy { it.messageId }
                var nextOrder = (existing.values.maxOfOrNull { it.pinnedOrder } ?: -1) + 1
                for (id in pinnedIds) {
                    if (id.isBlank()) continue
                    val entity = buildPinnedEntity(threadId, id, existing[id]?.pinnedOrder ?: nextOrder++, existing[id])
                    if (entity.text.isBlank() && entity.kind.isBlank() && entity.timestampMs == 0L) {
                        missingMetadata = true
                    }
                    pinnedMessageDao.upsert(entity)
                }
            }
        }
        return missingMetadata
    }

    private suspend fun buildPinnedEntity(
        threadId: String,
        messageId: String,
        order: Int,
        fallback: PinnedMessageEntity?,
    ): PinnedMessageEntity {
        val msg = messageDao.message(messageId)
        if (msg != null) {
            return PinnedMessageEntity(
                threadId = threadId,
                messageId = messageId,
                senderFbid = msg.senderFbid,
                senderName = msg.senderName,
                isFromViewer = msg.isFromViewer,
                timestampMs = msg.timestampMs,
                kind = msg.kind,
                text = msg.text,
                mediaCount = msg.mediaCount,
                pinnedOrder = order,
            )
        }
        return fallback?.copy(pinnedOrder = order) ?: PinnedMessageEntity(
            threadId = threadId,
            messageId = messageId,
            pinnedOrder = order,
        )
    }

    /** Applies another participant's read receipt to the viewer's messages. */
    suspend fun markMessagesSeen(threadId: String, watermarkMs: Long) {
        if (threadId.isBlank() || watermarkMs <= 0) return
        messageDao.markSeen(threadId, watermarkMs)
    }

    fun observeRestrictedParts(threadId: String): Flow<Set<Pair<String, Int>>> =
        messageDao.observeRestrictedParts(threadId).map { parts ->
            parts.mapTo(HashSet()) { it.messageId to it.partIndex }
        }

    /** Checks the current stored policy, not just the caller's UI snapshot. */
    internal suspend fun downloadableAttachment(threadId: String, messageId: String, partIndex: Int): AttachmentEntity? =
        messageDao.downloadableAttachment(threadId, messageId, partIndex)

    /** Records the local file for an attachment downloaded on demand. */
    suspend fun markAttachmentReady(messageId: String, partIndex: Int, path: String) {
        if (messageId.isBlank() || path.isBlank()) return
        messageDao.markAttachmentReady(messageId, partIndex, path)
    }

    /** Persists a locally extracted waveform for a voice attachment. */
    suspend fun setAttachmentWaveform(messageId: String, partIndex: Int, waveform: List<Float>) {
        if (messageId.isBlank() || waveform.isEmpty()) return
        val encoded = waveformJson(waveform)
        if (encoded.isBlank()) return
        messageDao.setAttachmentWaveform(messageId, partIndex, encoded)
    }

    /** Persists a fetched transcription for a voice attachment. */
    suspend fun setAttachmentTranscript(threadId: String, messageId: String, partIndex: Int, attachmentFbid: String, transcript: String): Boolean {
        val trimmed = transcript.trim()
        if (messageId.isBlank() || attachmentFbid.isBlank() || trimmed.isEmpty()) return false
        return messageDao.setAttachmentTranscript(threadId, messageId, partIndex, attachmentFbid, trimmed) == 1
    }

    /** Drops delivered attachments' local paths after the media cache is cleared. */
    suspend fun clearDownloadedMediaFiles() = withContext(Dispatchers.IO) {
        messageDao.clearAttachmentFiles()
    }

    suspend fun diagnosticsStats(): DiagnosticsStoreStats = withContext(Dispatchers.IO) {
        val outboxCounts = db.outbox().stateCounts().associate { it.state to it.count }
        DiagnosticsStoreStats(
            threadCount = threadDao.countAll(),
            messageCount = messageDao.countAll(),
            outboxPending = outboxCounts["pending"] ?: 0,
            outboxSending = outboxCounts["sending"] ?: 0,
            outboxFailed = outboxCounts["failed"] ?: 0,
        )
    }

    /** Removes every cached thread, message, and queue entry. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        cachedViewerFbid = null
        cachedViewerIgId = null
        db.clearAllTables()
    }

    private suspend fun upsertServerMessages(
        threadId: String,
        messages: List<ParsedServerMessage>,
    ) {
        if (messages.isEmpty()) return

        val ids = messages.map { it.id }
        val existingById = chunkedQuery(ids) { messageDao.messagesByIds(it) }.associateBy { it.id }

        val activeMessages = messages.filter { existingById[it.id]?.status != MessageStatus.DELETED }
        if (activeMessages.isEmpty()) return

        val otids = activeMessages.asSequence()
            .mapNotNull { it.otid.takeIf { otid -> otid.isNotEmpty() } }
            .distinct()
            .toList()
        val existingByOtid = if (otids.isEmpty()) {
            emptyMap()
        } else {
            chunkedQuery(otids) { messageDao.messagesByOtids(it) }.groupBy { it.otid }
        }

        val duplicateIds = activeMessages.asSequence()
            .mapNotNull { msg ->
                msg.otid.takeIf { it.isNotEmpty() }
                    ?.let { otid -> existingByOtid[otid]?.firstOrNull { it.id != msg.id }?.id }
            }
            .distinct()
            .toList()
        val duplicateAttachmentsByMsgId = if (duplicateIds.isEmpty()) {
            emptyMap()
        } else {
            chunkedQuery(duplicateIds) { messageDao.attachmentsForMessages(it) }
                .groupBy { it.messageId }
        }

        val activeIds = activeMessages.map { it.id }
        val existingAttachmentsByMsgId = chunkedQuery(activeIds) { messageDao.attachmentsForMessages(it) }
            .groupBy { it.messageId }
        val existingReactionMsgIds = chunkedQuery(activeIds) { messageDao.reactionMessageIds(it) }
            .toHashSet()

        val plan = planServerMessageUpsert(
            threadId = threadId,
            parsed = activeMessages,
            existingById = existingById,
            existingByOtid = existingByOtid,
            duplicateAttachmentsByMsgId = duplicateAttachmentsByMsgId,
            existingAttachmentsByMsgId = existingAttachmentsByMsgId,
            existingReactionMsgIds = existingReactionMsgIds,
        )
        if (plan.messages.isEmpty()) return

        // Delete superseded pending rows after reading their cached attachments
        // and before upserting so ON DELETE CASCADE cannot touch the new rows.
        if (plan.duplicateIdsToDelete.isNotEmpty()) {
            chunkedForEach(plan.duplicateIdsToDelete) { messageDao.deleteMessages(it) }
        }

        // Messages first: attachments and reactions reference the message row.
        messageDao.upsertMessages(plan.messages)

        if (plan.attachmentIdsToDelete.isNotEmpty()) {
            chunkedForEach(plan.attachmentIdsToDelete) { messageDao.deleteAttachmentsForMessages(it) }
        }
        if (plan.attachments.isNotEmpty()) {
            messageDao.upsertAttachments(plan.attachments)
        }

        if (plan.reactionIdsToDelete.isNotEmpty()) {
            chunkedForEach(plan.reactionIdsToDelete) { messageDao.deleteReactionsForMessages(it) }
        }
        if (plan.reactions.isNotEmpty()) {
            messageDao.upsertReactions(plan.reactions)
        }
    }

    private suspend fun updatePreviewAfterReplace(
        threadId: String,
        supersededId: String?,
        messageId: String,
        timestampMs: Long,
        text: String,
        kind: String,
        fromViewer: Boolean,
        senderFbid: Long,
        now: Long,
    ) {
        // When a local pending row is replaced by an earlier server timestamp
        // (device clock ahead of Instagram), recompute the preview unconditionally
        // so last_message_ts does not stay pinned above incoming replies.
        val currentPreviewId = supersededId?.let { threadDao.thread(threadId)?.lastMessageId }
        if (supersededId != null && currentPreviewId == supersededId) {
            val newest = messageDao.newest(threadId)
            if (newest != null) {
                threadDao.setLastMessage(
                    threadId = threadId,
                    messageId = newest.id,
                    timestampMs = newest.timestampMs,
                    text = newest.text,
                    kind = newest.kind,
                    fromViewer = newest.isFromViewer,
                    senderFbid = newest.senderFbid,
                    now = now,
                )
                return
            }
        }
        threadDao.updateLastMessage(
            threadId = threadId,
            messageId = messageId,
            timestampMs = timestampMs,
            text = text,
            kind = kind,
            fromViewer = fromViewer,
            senderFbid = senderFbid,
            now = now,
        )
    }

    private suspend fun updatePreviewFromNewest(threadId: String, now: Long) {
        val newest = messageDao.newest(threadId) ?: return
        threadDao.updateLastMessage(
            threadId = threadId,
            messageId = newest.id,
            timestampMs = newest.timestampMs,
            text = newest.text,
            kind = newest.kind,
            fromViewer = newest.isFromViewer,
            senderFbid = newest.senderFbid,
            now = now,
        )
    }

    private suspend fun applyReadReceipts(
        threadId: String,
        receipts: ParsedReadReceipts,
        now: Long,
    ) {
        if (receipts.viewerWatermark > 0) {
            threadDao.applyViewerReceipt(threadId, receipts.viewerWatermark, now)
        }
        if (receipts.otherWatermark > 0) {
            messageDao.markSeen(threadId, receipts.otherWatermark)
        }
        // Watermarks only advance. A thread-detail response is a snapshot taken
        // when the request started, so it can arrive after a newer socket receipt.
        for (receipt in receipts.participants) {
            upsertReceiptIfNewer(threadId, receipt.participantFbid, receipt.watermarkMs)
        }
    }

    /** Records a live read receipt from one group member without a full refetch. */
    suspend fun markParticipantSeen(
        threadId: String,
        participantFbid: Long,
        watermarkMs: Long,
    ) {
        if (threadId.isBlank() || watermarkMs <= 0) return
        db.withTransaction {
            // Receipts can arrive before a new conversation is stored or after its removal.
            if (threadDao.thread(threadId) == null) return@withTransaction
            upsertReceiptIfNewer(threadId, participantFbid, watermarkMs)
            // A receipt without a participant FBID still proves the message was read.
            markMessagesSeen(threadId, watermarkMs)
        }
    }

    private suspend fun upsertReceiptIfNewer(
        threadId: String,
        participantFbid: Long,
        watermarkMs: Long,
    ) {
        if (participantFbid <= 0 || watermarkMs <= 0) return
        val existing = readReceiptDao.receipt(threadId, participantFbid)
        if (existing == null || existing.watermarkMs < watermarkMs) {
            readReceiptDao.upsert(ReadReceiptEntity(threadId, participantFbid, watermarkMs))
        }
    }
}

internal inline fun <T, R> chunkedQuery(
    items: List<T>,
    chunkSize: Int = SQLITE_BIND_CHUNK,
    query: (List<T>) -> List<R>,
): List<R> {
    if (items.isEmpty()) return emptyList()
    if (items.size <= chunkSize) return query(items)
    val result = ArrayList<R>(items.size)
    var start = 0
    while (start < items.size) {
        val end = minOf(start + chunkSize, items.size)
        result += query(items.subList(start, end))
        start = end
    }
    return result
}

internal inline fun <T> chunkedForEach(
    items: List<T>,
    chunkSize: Int = SQLITE_BIND_CHUNK,
    action: (List<T>) -> Unit,
) {
    if (items.isEmpty()) return
    if (items.size <= chunkSize) {
        action(items)
        return
    }
    var start = 0
    while (start < items.size) {
        val end = minOf(start + chunkSize, items.size)
        action(items.subList(start, end))
        start = end
    }
}

internal data class ParsedReadReceipt(
    val participantFbid: Long,
    val watermarkMs: Long,
    val fromViewer: Boolean = false,
)

internal data class ParsedReadReceipts(
    val viewerWatermark: Long = 0L,
    val otherWatermark: Long = 0L,
    /** Every receipt with a participant FBID, so groups can show who read what. */
    val participants: List<ParsedReadReceipt> = emptyList(),
)

private data class ParsedMailboxPayload(
    val threads: List<ParsedThreadFields>,
    val participants: List<ParticipantEntity>,
    val viewerFbid: Long?,
    val viewerIgId: String?,
    val viewerMeta: List<AppMetaEntity>,
)

private data class ParsedThreadPayload(
    val threadId: String,
    val thread: ParsedThreadFields?,
    val participants: List<ParticipantEntity>,
    val messages: List<ParsedServerMessage>,
    val pinnedMessages: List<PinnedMessageEntity>,
    val oldestCursor: String,
    val hasMoreOlder: Boolean,
    val readReceipts: ParsedReadReceipts,
    val hasAdminInfo: Boolean = false,
    val adminUserIds: List<String> = emptyList(),
    val hasViewerIsAdmin: Boolean = false,
    val viewerIsAdmin: Boolean = false,
)

private data class ParsedOlderPagePayload(
    val threadId: String,
    val messages: List<ParsedServerMessage>,
    val oldestCursor: String,
    val hasMoreOlder: Boolean,
)

private data class ParsedThreadFields(
    val id: String,
    val longThreadId: String,
    val threadFbid: String,
    val threadKey: Long,
    val hasIsGroup: Boolean,
    val isGroup: Boolean,
    val subtype: String,
    val title: String,
    val avatarUrl: String,
    val folder: String,
    val systemFolder: String,
    val mailboxActivityMs: Long,
    val hasIsMuted: Boolean,
    val isMuted: Boolean,
    val hasIsPinned: Boolean,
    val isPinned: Boolean,
    val hasMarkedUnread: Boolean,
    val markedUnread: Boolean,
    val hasPreview: Boolean,
    val previewId: String,
    val previewTs: Long,
    val previewText: String,
    val previewKind: String,
    val previewFromViewer: Boolean,
    val previewSenderFbid: Long,
) {
    fun toEntity(previous: ThreadEntity?, now: Long): ThreadEntity {
        val lastActivity = when {
            mailboxActivityMs > 0 -> mailboxActivityMs
            previewTs > 0 -> previewTs
            else -> previous?.lastActivityMs ?: 0L
        }
        // Only adopt the inbox stub when it is at least as new as the stored
        // preview; a loaded page can be ahead of the mailbox snapshot.
        val adoptPreview = hasPreview &&
            (previous == null || previewTs >= previous.lastMessageTs)
        // A newer inbox stub means the cached page no longer ends at the newest
        // message, so the thread is refetched when it is opened.
        val previewAdvanced = adoptPreview && (
            previous == null ||
                previewTs > previous.lastMessageTs ||
                (previewId.isNotBlank() && previewId != previous.lastMessageId)
            )

        return ThreadEntity(
            id = id,
            longThreadId = longThreadId.ifBlank { previous?.longThreadId.orEmpty() },
            threadFbid = threadFbid.ifBlank { previous?.threadFbid.orEmpty() },
            threadKey = threadKey.takeIf { it != 0L } ?: previous?.threadKey ?: 0L,
            isGroup = if (hasIsGroup) isGroup else previous?.isGroup ?: false,
            subtype = subtype.ifBlank { previous?.subtype.orEmpty() },
            title = title.ifBlank { previous?.title.orEmpty() },
            avatarUrl = avatarUrl.ifBlank { previous?.avatarUrl.orEmpty() },
            folder = folder.ifBlank { previous?.folder.orEmpty() },
            systemFolder = systemFolder.ifBlank { previous?.systemFolder.orEmpty() },
            lastActivityMs = lastActivity,
            isMuted = if (hasIsMuted) isMuted else previous?.isMuted ?: false,
            isPinned = if (hasIsPinned) isPinned else previous?.isPinned ?: false,
            markedUnread = if (hasMarkedUnread) markedUnread else previous?.markedUnread ?: false,
            readWatermarkMs = previous?.readWatermarkMs ?: 0,
            oldestCursor = previous?.oldestCursor.orEmpty(),
            hasMoreOlder = previous?.hasMoreOlder ?: false,
            messagesSyncedAt = if (previewAdvanced) 0 else previous?.messagesSyncedAt ?: 0,
            lastMessageId = if (adoptPreview) previewId else previous?.lastMessageId.orEmpty(),
            lastMessageTs = if (adoptPreview) previewTs else previous?.lastMessageTs ?: 0,
            lastMessageText = if (adoptPreview) previewText else previous?.lastMessageText.orEmpty(),
            lastMessageKind = if (adoptPreview) previewKind else previous?.lastMessageKind.orEmpty(),
            lastMessageFromViewer = if (adoptPreview) {
                previewFromViewer
            } else {
                previous?.lastMessageFromViewer ?: false
            },
            lastMessageSenderFbid = if (adoptPreview) {
                previewSenderFbid
            } else {
                previous?.lastMessageSenderFbid ?: 0
            },
            adminUserIds = previous?.adminUserIds.orEmpty(),
            viewerIsAdmin = previous?.viewerIsAdmin ?: false,
            chatThemeId = previous?.chatThemeId.orEmpty(),
            chatThemeJson = previous?.chatThemeJson.orEmpty(),
            updatedAt = now,
        )
    }
}

internal data class ParsedServerMessage(
    val id: String,
    val otid: String,
    val senderFbid: Long,
    val senderName: String,
    val timestampMs: Long,
    val kind: String,
    val text: String,
    val mentionsJson: String = "",
    val replyToId: String,
    val hasQuoted: Boolean,
    val quotedText: String,
    val quotedSender: String,
    val quotedFromViewer: Boolean,
    val quotedKind: String,
    val quotedMediaCount: Int,
    val isFromViewer: Boolean,
    val seen: Boolean,
    val mediaCount: Int,
    val editedAt: Long = 0,
    val editHistoryJson: String = "",
    val isForwarded: Boolean = false,
    val attachments: List<AttachmentEntity>,
    val reactions: List<ReactionEntity>,
) {
    fun toEntity(threadId: String, previous: MessageEntity?): MessageEntity {
        val status = previous?.status?.takeIf { it == MessageStatus.DELETED } ?: MessageStatus.SENT
        val resolvedReplyToId = replyToId.ifBlank { previous?.replyToId.orEmpty() }
        // A page refresh may omit the nested snapshot; keep the one already stored
        // as long as it still describes the same quoted message.
        val storedReply = previous?.takeIf { it.replyToId == resolvedReplyToId }
        return MessageEntity(
            id = id,
            localId = previous?.localId,
            threadId = threadId,
            senderFbid = senderFbid,
            senderName = senderName,
            timestampMs = sentTimestamp(previous, isFromViewer, timestampMs),
            kind = kind,
            text = text,
            mentionsJson = mentionsJson.ifBlank { previous?.mentionsJson.orEmpty() },
            replyToId = resolvedReplyToId,
            replyToText = if (hasQuoted) quotedText else storedReply?.replyToText.orEmpty(),
            replyToSender = if (hasQuoted) quotedSender else storedReply?.replyToSender.orEmpty(),
            replyToIsFromViewer = if (hasQuoted) {
                quotedFromViewer
            } else {
                storedReply?.replyToIsFromViewer ?: false
            },
            replyToKind = if (hasQuoted) quotedKind else storedReply?.replyToKind.orEmpty(),
            replyToMediaCount = if (hasQuoted) {
                quotedMediaCount
            } else {
                storedReply?.replyToMediaCount ?: 0
            },
            otid = otid,
            isFromViewer = isFromViewer,
            status = status,
            seen = seen,
            mediaCount = mediaCount,
            editedAt = editedAt.takeIf { it > 0 } ?: previous?.editedAt ?: 0,
            editHistoryJson = editHistoryJson.ifBlank { previous?.editHistoryJson.orEmpty() },
            deletedAt = previous?.deletedAt ?: 0,
            isForwarded = isForwarded || (previous?.isForwarded == true),
        )
    }
}

internal data class ServerMessageUpsertPlan(
    val messages: List<MessageEntity>,
    val duplicateIdsToDelete: List<String>,
    val attachmentIdsToDelete: List<String>,
    val attachments: List<AttachmentEntity>,
    val reactionIdsToDelete: List<String>,
    val reactions: List<ReactionEntity>,
)

internal fun planServerMessageUpsert(
    threadId: String,
    parsed: List<ParsedServerMessage>,
    existingById: Map<String, MessageEntity>,
    existingByOtid: Map<String, List<MessageEntity>>,
    duplicateAttachmentsByMsgId: Map<String, List<AttachmentEntity>>,
    existingAttachmentsByMsgId: Map<String, List<AttachmentEntity>>,
    existingReactionMsgIds: Set<String>,
): ServerMessageUpsertPlan {
    val messages = ArrayList<MessageEntity>(parsed.size)
    val duplicateIdsToDelete = ArrayList<String>()
    val seenDuplicateIds = HashSet<String>()
    val attachmentIdsToDelete = ArrayList<String>()
    val attachments = ArrayList<AttachmentEntity>()
    val reactionIdsToDelete = ArrayList<String>()
    val reactions = ArrayList<ReactionEntity>()

    for (msg in parsed) {
        val existing = existingById[msg.id]
        if (existing?.status == MessageStatus.DELETED) continue

        val duplicate = msg.otid.takeIf { it.isNotEmpty() }
            ?.let { otid -> existingByOtid[otid]?.firstOrNull { it.id != msg.id } }
        val previous = existing?.withReplySnapshotFrom(duplicate) ?: duplicate
        messages += msg.toEntity(threadId, previous)

        val duplicateMedia = if (duplicate != null) {
            if (seenDuplicateIds.add(duplicate.id)) {
                duplicateIdsToDelete += duplicate.id
            }
            duplicateAttachmentsByMsgId[duplicate.id]
                ?.associateBy { it.partIndex }
                .orEmpty()
        } else {
            emptyMap()
        }

        val existingMediaList = existingAttachmentsByMsgId[msg.id]
        if (!existingMediaList.isNullOrEmpty()) {
            attachmentIdsToDelete += msg.id
        }
        val existingMedia = existingMediaList?.associateBy { it.partIndex }.orEmpty()
        attachments += reconcileAttachmentPolicies(msg.attachments, existingMedia, duplicateMedia)

        if (msg.id in existingReactionMsgIds) {
            reactionIdsToDelete += msg.id
        }
        if (msg.reactions.isNotEmpty()) {
            reactions += msg.reactions
        }
    }

    return ServerMessageUpsertPlan(
        messages = messages,
        duplicateIdsToDelete = duplicateIdsToDelete,
        attachmentIdsToDelete = attachmentIdsToDelete,
        attachments = attachments,
        reactionIdsToDelete = reactionIdsToDelete,
        reactions = reactions,
    )
}

private fun parseMailboxPayload(json: JSONObject): ParsedMailboxPayload? {
    val threadsArray = json.optJSONArray("threads") ?: return null
    val threadsById = LinkedHashMap<String, ParsedThreadFields>(threadsArray.length())
    val participantsByThread = LinkedHashMap<String, List<ParticipantEntity>>(threadsArray.length())
    for (index in 0 until threadsArray.length()) {
        val threadJson = threadsArray.optJSONObject(index) ?: continue
        val parsed = parseThreadFields(threadJson) ?: continue
        threadsById[parsed.id] = parsed
        participantsByThread[parsed.id] = participants(threadJson, parsed.id)
    }

    val allParticipants = ArrayList<ParticipantEntity>()
    for (list in participantsByThread.values) {
        allParticipants += list
    }

    val viewerJson = json.optJSONObject("viewer")
    val viewerFbid = viewerJson?.optLong("fbid")
    val viewerIgId = viewerJson?.optString("ig_id")
    val viewerMeta = if (viewerJson != null) {
        listOf(
            AppMetaEntity(META_VIEWER_ID, viewerIgId.orEmpty()),
            AppMetaEntity(META_VIEWER_USERNAME, viewerJson.optString("username")),
            AppMetaEntity(META_VIEWER_NAME, viewerJson.optString("name")),
            AppMetaEntity(META_VIEWER_AVATAR, viewerJson.optString("avatar_url")),
            AppMetaEntity(META_VIEWER_FBID, (viewerFbid ?: 0L).toString()),
        ).filter { it.value.isNotBlank() && it.value != "0" }
    } else {
        emptyList()
    }

    return ParsedMailboxPayload(
        threads = threadsById.values.toList(),
        participants = allParticipants,
        viewerFbid = viewerFbid,
        viewerIgId = viewerIgId,
        viewerMeta = viewerMeta,
    )
}

private fun parseThreadPayload(json: JSONObject): ParsedThreadPayload? {
    val threadJson = json.optJSONObject("thread")
    val threadId = threadJson?.optString("id")?.trim().orEmpty()
        .ifBlank { json.optString("thread_id").trim() }
    if (threadId.isEmpty()) return null

    val parsedThread = threadJson?.let(::parseThreadFields)
    val parsedParticipants = if (parsedThread != null) {
        participants(threadJson, threadId)
    } else {
        emptyList()
    }
    val hasAdminArray = json.has("admin_user_ids")
    val hasViewerIsAdmin = json.has("viewer_is_admin")
    val adminIds = parseJsonStringList(json.optJSONArray("admin_user_ids"))
    val hasAdminInfo = hasAdminArray || hasViewerIsAdmin ||
        (parsedThread?.hasIsGroup == true && parsedThread.isGroup)
    return ParsedThreadPayload(
        threadId = threadId,
        thread = parsedThread,
        participants = parsedParticipants,
        messages = parseThreadMessages(json.optJSONArray("messages")),
        pinnedMessages = parsePinnedMessages(json.optJSONArray("pinned_messages"), threadId),
        oldestCursor = json.optString("oldest_cursor"),
        hasMoreOlder = json.optBoolean("has_more_older"),
        readReceipts = parseReadReceipts(json.optJSONArray("read_receipts")),
        hasAdminInfo = hasAdminInfo,
        adminUserIds = adminIds,
        hasViewerIsAdmin = hasViewerIsAdmin,
        viewerIsAdmin = json.optBoolean("viewer_is_admin"),
    )
}

internal fun encodeAdminUserIds(ids: List<String>): String {
    val cleaned = normalizeAdminUserIds(ids)
    if (cleaned.isEmpty()) return ""
    return JSONArray().apply { cleaned.forEach(::put) }.toString()
}

internal fun parseAdminUserIds(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return parseJsonStringList(array)
}

private fun parseJsonStringList(array: JSONArray?): List<String> {
    if (array == null || array.length() == 0) return emptyList()
    val values = ArrayList<String>(array.length())
    for (index in 0 until array.length()) {
        val value = array.optString(index).trim()
        if (value.isNotEmpty()) values += value
    }
    return normalizeAdminUserIds(values)
}

private fun normalizeAdminUserIds(ids: List<String>): List<String> {
    if (ids.isEmpty()) return emptyList()
    val seen = LinkedHashSet<String>(ids.size)
    for (raw in ids) {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) seen.add(trimmed)
    }
    return seen.toList()
}

internal fun parsePinnedMessages(pins: JSONArray?, threadId: String): List<PinnedMessageEntity> {
    if (pins == null || pins.length() == 0) return emptyList()
    val result = ArrayList<PinnedMessageEntity>(pins.length())
    var order = 0
    for (index in 0 until pins.length()) {
        val item = pins.optJSONObject(index) ?: continue
        val messageId = item.optString("id").trim()
        if (messageId.isEmpty()) continue
        result += PinnedMessageEntity(
            threadId = threadId,
            messageId = messageId,
            senderFbid = item.optLong("sender_fbid"),
            senderName = item.optString("sender_name"),
            isFromViewer = item.optBoolean("is_from_viewer"),
            timestampMs = item.optLong("timestamp_ms"),
            kind = item.optString("kind"),
            text = item.optString("text"),
            mediaCount = item.optInt("media_count"),
            pinnedOrder = order++,
        )
    }
    return result
}

private fun parseOlderPagePayload(json: JSONObject): ParsedOlderPagePayload? {
    val threadId = json.optString("thread_id").trim()
    if (threadId.isEmpty()) return null
    return ParsedOlderPagePayload(
        threadId = threadId,
        messages = parseThreadMessages(json.optJSONArray("messages")),
        oldestCursor = json.optString("oldest_cursor").trim(),
        hasMoreOlder = json.optBoolean("has_more_older"),
    )
}

private fun parseThreadFields(json: JSONObject): ParsedThreadFields? {
    val id = json.optString("id").trim()
    if (id.isEmpty()) return null
    val preview = json.optJSONObject("last_message")
    return ParsedThreadFields(
        id = id,
        longThreadId = json.optString("thread_id"),
        threadFbid = json.optString("thread_fbid"),
        threadKey = json.optLong("thread_key"),
        hasIsGroup = json.has("is_group"),
        isGroup = json.optBoolean("is_group"),
        subtype = json.optString("subtype"),
        title = json.optString("title"),
        avatarUrl = json.optString("avatar_url"),
        folder = json.optString("folder"),
        systemFolder = json.optString("system_folder"),
        mailboxActivityMs = json.optLong("last_activity_ms"),
        hasIsMuted = json.has("is_muted"),
        isMuted = json.optBoolean("is_muted"),
        hasIsPinned = json.has("is_pinned"),
        isPinned = json.optBoolean("is_pinned"),
        hasMarkedUnread = json.has("marked_as_unread"),
        markedUnread = json.optBoolean("marked_as_unread"),
        hasPreview = preview != null,
        previewId = preview?.optString("id").orEmpty(),
        previewTs = preview?.optLong("timestamp_ms") ?: 0L,
        previewText = preview?.optString("text").orEmpty(),
        previewKind = preview?.optString("kind").orEmpty(),
        previewFromViewer = preview?.optBoolean("is_from_viewer") ?: false,
        previewSenderFbid = preview?.optLong("sender_fbid") ?: 0L,
    )
}

internal fun parseReadReceipts(receipts: JSONArray?): ParsedReadReceipts {
    if (receipts == null) return ParsedReadReceipts()
    var viewerWatermark = 0L
    var otherWatermark = 0L
    val participants = ArrayList<ParsedReadReceipt>(receipts.length())
    for (index in 0 until receipts.length()) {
        val receipt = receipts.optJSONObject(index) ?: continue
        val watermark = receipt.optLong("watermark_ms")
        if (watermark <= 0) continue
        val fromViewer = receipt.optBoolean("from_viewer")
        if (fromViewer) {
            viewerWatermark = maxOf(viewerWatermark, watermark)
        } else {
            otherWatermark = maxOf(otherWatermark, watermark)
        }
        val participantFbid = receipt.optLong("participant_fbid")
        if (participantFbid > 0) {
            participants += ParsedReadReceipt(participantFbid, watermark, fromViewer)
        }
    }
    return ParsedReadReceipts(
        viewerWatermark = viewerWatermark,
        otherWatermark = otherWatermark,
        participants = participants,
    )
}

internal fun parseThreadMessages(messages: JSONArray?): List<ParsedServerMessage> {
    if (messages == null || messages.length() == 0) return emptyList()
    val byId = LinkedHashMap<String, ParsedServerMessage>(messages.length())
    for (index in 0 until messages.length()) {
        val message = messages.optJSONObject(index) ?: continue
        val id = message.optString("id").trim()
        if (id.isEmpty()) continue
        val quoted = message.optJSONObject("replied_to_message")
        val editHistory = parseEditHistory(message.optJSONArray("edit_history"))
        val editedAt = message.optLong("edited_at_ms").takeIf { it > 0 }
            ?: editHistory.maxOfOrNull { it.timestampMs }?.takeIf { it > 0 }
            ?: 0L
        byId[id] = ParsedServerMessage(
            id = id,
            otid = message.optString("offline_threading_id").trim(),
            senderFbid = message.optLong("sender_fbid"),
            senderName = message.optString("sender_name"),
            timestampMs = message.optLong("timestamp_ms"),
            kind = message.optString("kind").ifBlank { "unknown" },
            text = message.optString("text"),
            mentionsJson = mentionsToJson(parseMentions(message.optJSONArray("mentions"))),
            replyToId = message.optString("replied_to_message_id")
                .ifBlank { quoted?.optString("id").orEmpty() },
            hasQuoted = quoted != null,
            quotedText = quoted?.optString("text").orEmpty(),
            quotedSender = quoted?.optString("sender_name").orEmpty(),
            quotedFromViewer = quoted?.optBoolean("is_from_viewer") ?: false,
            quotedKind = quoted?.optString("kind").orEmpty(),
            quotedMediaCount = quoted?.optInt("media_count") ?: 0,
            isFromViewer = message.optBoolean("is_from_viewer"),
            seen = message.optBoolean("seen"),
            mediaCount = message.optInt("media_count"),
            editedAt = editedAt,
            editHistoryJson = editHistoryToJson(editHistory),
            isForwarded = message.optBoolean("is_forwarded"),
            attachments = attachments(message, id),
            reactions = reactions(message, id),
        )
    }
    return byId.values.toList()
}

internal fun participants(json: JSONObject, threadId: String): List<ParticipantEntity> {
    val array = json.optJSONArray("participants") ?: return emptyList()
    val result = ArrayList<ParticipantEntity>(array.length())
    for (index in 0 until array.length()) {
        val participant = array.optJSONObject(index) ?: continue
        val igId = participant.optString("ig_id").trim()
        if (igId.isEmpty()) continue
        result += ParticipantEntity(
            threadId = threadId,
            igUserId = igId,
            fbid = participant.optLong("fbid"),
            username = participant.optString("username"),
            name = participant.optString("name"),
            nickname = participant.optString("nickname"),
            avatarUrl = participant.optString("avatar_url"),
            isViewer = participant.optBoolean("is_viewer"),
        )
    }
    return result
}

internal fun completedMediaMessage(
    messageId: String,
    threadId: String,
    timestampMs: Long,
    kind: String,
    otid: String,
    previous: MessageEntity?,
): MessageEntity = MessageEntity(
    id = messageId,
    threadId = threadId,
    timestampMs = timestampMs,
    kind = kind,
    replyToId = previous?.replyToId.orEmpty(),
    replyToText = previous?.replyToText.orEmpty(),
    replyToSender = previous?.replyToSender.orEmpty(),
    replyToIsFromViewer = previous?.replyToIsFromViewer ?: false,
    replyToKind = previous?.replyToKind.orEmpty(),
    replyToMediaCount = previous?.replyToMediaCount ?: 0,
    otid = otid,
    isFromViewer = true,
    status = MessageStatus.SENT,
    mediaCount = 1,
    isForwarded = previous?.isForwarded == true,
)

/**
 * Fills a missing reply snapshot from a superseded row, so a page or echo that
 * omits the nested quote cannot blank a reply that is already queued locally.
 */
private fun MessageEntity.withReplySnapshotFrom(fallback: MessageEntity?): MessageEntity {
    if (fallback == null || replyToId.isNotBlank() || fallback.replyToId.isBlank()) return this
    return copy(
        replyToId = fallback.replyToId,
        replyToText = fallback.replyToText,
        replyToSender = fallback.replyToSender,
        replyToIsFromViewer = fallback.replyToIsFromViewer,
        replyToKind = fallback.replyToKind,
        replyToMediaCount = fallback.replyToMediaCount,
    )
}

/**
 * Keeps the viewer's local send time only while pending sibling uploads are
 * still waiting behind it (so an earlier attachment in a batch does not jump
 * below them on ack). Once no pending siblings remain, or if the local clock is
 * ahead of Instagram's server clock, the server timestamp wins so fast replies
 * (such as Meta AI's `user_ts + 1 ms`) stay in server order.
 */
internal fun sentTimestamp(
    previous: MessageEntity?,
    fromViewer: Boolean,
    serverMs: Long,
    hasPendingSiblings: Boolean = false,
): Long {
    if (!fromViewer || !hasPendingSiblings) return serverMs
    val localMs = previous?.timestampMs ?: 0L
    return if (localMs in 1 until serverMs) localMs else serverMs
}

internal fun attachments(json: JSONObject, messageId: String): List<AttachmentEntity> {
    val array = json.optJSONArray("media") ?: return emptyList()
    val result = ArrayList<AttachmentEntity>(array.length())
    for (index in 0 until array.length()) {
        val media = array.optJSONObject(index) ?: continue
        val policy = limitedMediaPolicy(media.opt("view_once"), media.opt("view_mode"))
        result += AttachmentEntity(
            messageId = messageId,
            partIndex = index,
            kind = media.optString("type").ifBlank { "media" },
            remoteFbid = media.optString("attachment_fbid"),
            url = media.optString("url").ifBlank { media.optString("fallback_url") },
            previewUrl = media.optString("preview_url").ifBlank {
                media.optString("preview_fallback_url")
            },
            width = media.optInt("width"),
            height = media.optInt("height"),
            durationMs = media.optLong("duration_ms"),
            waveform = media.optJSONArray("waveform")
                ?.let { waveformJson(parseWaveform(it)) }
                ?.takeIf { it.isNotBlank() },
            viewOnce = policy.restricted,
            viewMode = policy.wireMode,
            targetId = media.optString("target_id"),
            shortcode = media.optString("shortcode"),
            title = media.optString("title"),
            subtitle = media.optString("subtitle"),
            targetUrl = media.optString("target_url"),
        ).restrictedNotice()
    }
    return result
}

internal fun reactions(json: JSONObject, messageId: String): List<ReactionEntity> {
    val array = json.optJSONArray("reactions") ?: return emptyList()
    val result = ArrayList<ReactionEntity>(array.length())
    var viewerIndex = -1
    for (index in 0 until array.length()) {
        val reaction = array.optJSONObject(index) ?: continue
        val emoji = reaction.optString("emoji")
        val sender = reaction.optLong("sender_fbid")
        if (emoji.isEmpty() || sender == 0L) continue
        val entity = ReactionEntity(
            messageId = messageId,
            senderFbid = sender,
            emoji = emoji,
            isFromViewer = reaction.optBoolean("is_from_viewer"),
            timestampMs = reaction.optLong("timestamp_ms"),
        )
        if (entity.isFromViewer) {
            if (viewerIndex >= 0) {
                if (entity.timestampMs >= result[viewerIndex].timestampMs) {
                    result[viewerIndex] = entity
                }
            } else {
                viewerIndex = result.size
                result += entity
            }
        } else {
            result += entity
        }
    }
    return result
}

/** Maps a normalized media item into its cache row. */
internal fun MessageMedia.toAttachmentEntity(messageId: String, partIndex: Int): AttachmentEntity =
    AttachmentEntity(
        messageId = messageId,
        partIndex = partIndex,
        kind = type.ifBlank { "media" },
        url = url.ifBlank { fallbackUrl },
        previewUrl = previewUrl.ifBlank { previewFallbackUrl },
        width = width,
        height = height,
        durationMs = durationMs.toLong(),
        waveform = waveformJson(waveform).takeIf { it.isNotBlank() },
        transcript = transcript.takeIf { it.isNotBlank() },
        remoteFbid = attachmentFbid,
        viewOnce = isRestricted,
        viewMode = limitedPolicy.wireMode,
        targetId = targetId,
        shortcode = shortcode,
        title = title,
        subtitle = subtitle,
        targetUrl = targetUrl,
    ).restrictedNotice()
