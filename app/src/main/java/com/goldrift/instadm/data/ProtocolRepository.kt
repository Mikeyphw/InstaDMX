package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.media.DownloadMediaCache
import io.github.mikeyphw.instadmx.media.mediaCacheKey
import io.github.mikeyphw.instadmx.media.mediaDownloadExtension
import io.github.mikeyphw.instadmx.media.newMediaStagingFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.Closeable
import java.io.File

/** Messages per thread page, for both the newest page and older pages. */
private const val THREAD_PAGE_SIZE = 30

/** Conversations fetched for the first inbox render and for each older page. */
internal const val INBOX_PAGE_SIZE = 20

/** Downloaded attachments are pruned LRU so the cache stays bounded. */
internal const val MEDIA_CACHE_MAX_BYTES = 250L * 1024 * 1024

internal interface SessionBacking {
    val mediaCacheDir: File
    val cookieLocation: String
    fun readCookies(): String?
    fun saveCookies(cookiesJson: String)
    fun clearCookies()
    fun clearSyncState() {}
}

internal interface ProtocolBackend : Closeable {
    fun exportCookiesJson(): String
    fun mailbox(limit: Int): JSONObject
    fun mailboxPage(cursor: String, limit: Int): JSONObject
    fun folderPage(folder: String, cursor: String, limit: Int): JSONObject
    fun thread(threadId: String, limit: Int, afterCursor: String = ""): JSONObject
    fun searchUsers(query: String): JSONObject
    fun profile(igid: String): JSONObject
    fun blockUser(igId: String, blocked: Boolean): JSONObject
    fun notesTray(): JSONObject
    fun createNote(text: String): JSONObject
    fun deleteNote(trayItemId: String): JSONObject
    fun replyNote(trayItemId: String, otherUserIGID: String, text: String): JSONObject
    fun transcribeAudio(attachmentFbid: String): JSONObject
    fun sendNewDM(recipientFbid: String, text: String, otid: String): JSONObject
    fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): JSONObject
    fun sendMedia(
        threadId: String,
        filePath: String,
        filename: String,
        mimeType: String,
        replyTo: String = "",
        otid: String = "",
        voice: Boolean = false,
        waveformJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): JSONObject
    fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject
    fun react(threadId: String, messageId: String, emoji: String, remove: Boolean): JSONObject
    fun edit(threadId: String, messageId: String, text: String): JSONObject
    fun unsend(threadId: String, messageId: String): JSONObject
    fun pinMessage(threadId: String, messageId: String, replaceOldest: Boolean): JSONObject
    fun unpinMessage(threadId: String, messageId: String): JSONObject
    fun addMembers(threadId: String, userIgIds: List<String>): JSONObject
    fun removeMember(threadId: String, userIgId: String): JSONObject
    fun leaveGroup(threadId: String): JSONObject
    fun createGroup(recipientFbids: List<String>, title: String, otid: String): JSONObject
    fun editGroupTitle(threadId: String, title: String): JSONObject
    fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject
    fun removeGroupAvatar(threadId: String): JSONObject
    fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject
    fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject
    fun mute(threadId: String, muteSeconds: Int): JSONObject
    fun pin(threadId: String, pinned: Boolean): JSONObject
    fun chatThemes(threadFbid: String): JSONObject = JSONObject()
    fun setChatTheme(threadIgid: String, themeId: String): JSONObject = JSONObject()
    fun clearChatTheme(threadIgid: String): JSONObject = JSONObject()
    fun deleteThread(threadId: String, markAsSpam: Boolean): JSONObject
    fun acceptMessageRequest(threadId: String): JSONObject
    fun downloadMedia(
        threadId: String,
        messageId: String,
        part: Int,
        destPath: String,
    ): JSONObject
    fun downloadSharedMedia(
        mediaId: String,
        shortcode: String,
        targetUrl: String,
        destPath: String,
    ): JSONObject
}

private class GoClientBackend(private val inner: GoClient) : ProtocolBackend {
    override fun exportCookiesJson(): String = inner.exportCookiesJson()
    override fun mailbox(limit: Int): JSONObject = inner.mailbox(limit)
    override fun mailboxPage(cursor: String, limit: Int): JSONObject = inner.mailboxPage(cursor, limit)
    override fun folderPage(folder: String, cursor: String, limit: Int): JSONObject =
        inner.folderPage(folder, cursor, limit)
    override fun thread(threadId: String, limit: Int, afterCursor: String): JSONObject =
        inner.thread(threadId, limit, afterCursor)
    override fun searchUsers(query: String): JSONObject = inner.searchUsers(query)
    override fun profile(igid: String): JSONObject = inner.profile(igid)
    override fun blockUser(igId: String, blocked: Boolean): JSONObject =
        inner.blockUser(igId, blocked)
    override fun notesTray(): JSONObject = inner.notesTray()
    override fun createNote(text: String): JSONObject = inner.createNote(text)
    override fun deleteNote(trayItemId: String): JSONObject = inner.deleteNote(trayItemId)
    override fun replyNote(trayItemId: String, otherUserIGID: String, text: String): JSONObject =
        inner.replyNote(trayItemId, otherUserIGID, text)
    override fun transcribeAudio(attachmentFbid: String): JSONObject =
        inner.transcribeAudio(attachmentFbid)
    override fun sendNewDM(recipientFbid: String, text: String, otid: String): JSONObject =
        inner.sendNewDM(recipientFbid, text, otid)
    override fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = inner.sendText(
        threadId = threadId,
        text = text,
        replyTo = replyTo,
        otid = otid,
        mentionsJson = mentionsJson,
        forwardedFromThreadId = forwardedFromThreadId,
        forwardedFromOwn = forwardedFromOwn,
    )
    override fun sendMedia(
        threadId: String,
        filePath: String,
        filename: String,
        mimeType: String,
        replyTo: String,
        otid: String,
        voice: Boolean,
        waveformJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = inner.sendMedia(
        threadId = threadId,
        filePath = filePath,
        filename = filename,
        mimeType = mimeType,
        replyTo = replyTo,
        otid = otid,
        voice = voice,
        waveformJson = waveformJson,
        forwardedFromThreadId = forwardedFromThreadId,
        forwardedFromOwn = forwardedFromOwn,
    )
    override fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject = inner.markRead(threadId, messageId, longThreadId, timestampMs)
    override fun react(threadId: String, messageId: String, emoji: String, remove: Boolean): JSONObject =
        inner.react(threadId, messageId, emoji, remove)
    override fun edit(threadId: String, messageId: String, text: String): JSONObject =
        inner.edit(threadId, messageId, text)
    override fun unsend(threadId: String, messageId: String): JSONObject =
        inner.unsend(threadId, messageId)
    override fun pinMessage(threadId: String, messageId: String, replaceOldest: Boolean): JSONObject =
        inner.pinMessage(threadId, messageId, replaceOldest)
    override fun unpinMessage(threadId: String, messageId: String): JSONObject =
        inner.unpinMessage(threadId, messageId)
    override fun addMembers(threadId: String, userIgIds: List<String>): JSONObject =
        inner.addMembers(threadId, userIgIds)
    override fun removeMember(threadId: String, userIgId: String): JSONObject =
        inner.removeMember(threadId, userIgId)
    override fun leaveGroup(threadId: String): JSONObject =
        inner.leaveGroup(threadId)
    override fun createGroup(recipientFbids: List<String>, title: String, otid: String): JSONObject =
        inner.createGroup(recipientFbids, title, otid)
    override fun editGroupTitle(threadId: String, title: String): JSONObject =
        inner.editGroupTitle(threadId, title)
    override fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject =
        inner.editGroupAvatar(threadId, avatar)
    override fun removeGroupAvatar(threadId: String): JSONObject =
        inner.removeGroupAvatar(threadId)
    override fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject =
        inner.addAdmins(threadId, userIgIds)
    override fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject =
        inner.removeAdmins(threadId, userIgIds)
    override fun mute(threadId: String, muteSeconds: Int): JSONObject =
        inner.mute(threadId, muteSeconds)
    override fun pin(threadId: String, pinned: Boolean): JSONObject =
        inner.pin(threadId, pinned)
    override fun chatThemes(threadFbid: String): JSONObject = inner.chatThemes(threadFbid)
    override fun setChatTheme(threadIgid: String, themeId: String): JSONObject =
        inner.setChatTheme(threadIgid, themeId)
    override fun clearChatTheme(threadIgid: String): JSONObject =
        inner.clearChatTheme(threadIgid)
    override fun deleteThread(threadId: String, markAsSpam: Boolean): JSONObject =
        inner.deleteThread(threadId, markAsSpam)
    override fun acceptMessageRequest(threadId: String): JSONObject =
        inner.acceptMessageRequest(threadId)
    override fun downloadMedia(
        threadId: String,
        messageId: String,
        part: Int,
        destPath: String,
    ): JSONObject = inner.downloadMedia(threadId, messageId, part, destPath)
    override fun downloadSharedMedia(
        mediaId: String,
        shortcode: String,
        targetUrl: String,
        destPath: String,
    ): JSONObject = inner.downloadSharedMedia(mediaId, shortcode, targetUrl, destPath)
    override fun close() = inner.close()
}

/**
 * Owns the Go clients and moves JSON across the boundary.
 *
 * Interactive RPCs and CDN downloads share [rpcClient] (so downloads hit the
 * warm thread cache without re-bootstrapping, while Go's internal RPC lock
 * releases before CDN streaming). Large uploads run on a separate lazy
 * [uploadClient] so a 25 MiB upload never stalls text sends, thread loads,
 * reactions, or read receipts.
 */
class ProtocolRepository internal constructor(
    private val sessionStore: SessionBacking,
    private val cacheLimitBytes: () -> Long = { MEDIA_CACHE_MAX_BYTES },
    private val clientFactory: (String) -> ProtocolBackend = { GoClientBackend(GoClient(it)) },
) : ProtocolApi {
    constructor(sessionStore: SessionStore, cacheLimit: () -> Long = { MEDIA_CACHE_MAX_BYTES }) :
        this(sessionStore as SessionBacking, cacheLimitBytes = cacheLimit)

    private val stateMutex = Mutex()
    private val uploadMutex = Mutex()
    private val downloadMutex = Mutex()
    private val inFlightDownloads = HashMap<Pair<Long, String>, CompletableDeferred<File>>()
    private val downloadCache by lazy { DownloadMediaCache(sessionStore.mediaCacheDir, cacheLimitBytes) }

    private var sessionGeneration = 0L
    private var rpcClient: ProtocolBackend? = null
    private var rpcCookies: String? = null
    private var uploadClient: ProtocolBackend? = null
    private var uploadCookies: String? = null
    private var lastPersistedCookies: String? = null

    override suspend fun hasCookies(): Boolean = withContext(Dispatchers.IO) {
        sessionStore.readCookies() != null
    }

    /**
     * Validates [cookiesJson] through the inbox bootstrap and only then persists
     * it. The returned mailbox feeds the first inbox render without another
     * fetch. A failed candidate leaves any existing session untouched.
     */
    override suspend fun signIn(cookiesJson: String): JSONObject = withContext(Dispatchers.IO) {
        val candidate = clientFactory(cookiesJson)
        try {
            val mailbox = candidate.mailbox(INBOX_PAGE_SIZE)
            val persisted = runCatching { candidate.exportCookiesJson() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: cookiesJson
            stateMutex.withLock {
                sessionStore.clearSyncState()
                sessionStore.saveCookies(persisted)
                sessionGeneration++
                rpcClient?.close()
                uploadClient?.close()
                rpcClient = candidate
                rpcCookies = persisted
                uploadClient = null
                uploadCookies = null
                lastPersistedCookies = persisted
            }
            mailbox
        } catch (error: Throwable) {
            candidate.close()
            throw error
        }
    }

    override suspend fun signOut(): Unit = withContext(Dispatchers.IO) {
        stateMutex.withLock {
            sessionGeneration++
            rpcClient?.close()
            uploadClient?.close()
            rpcClient = null
            rpcCookies = null
            uploadClient = null
            uploadCookies = null
            lastPersistedCookies = null
            sessionStore.clearCookies()
        }
    }

    /** Drops the clients even when the cookie file is unchanged. */
    suspend fun reloadSession() {
        stateMutex.withLock {
            sessionGeneration++
            rpcClient?.close()
            uploadClient?.close()
            rpcClient = null
            rpcCookies = null
            uploadClient = null
            uploadCookies = null
            lastPersistedCookies = null
        }
    }

    fun close() {
        rpcClient?.close()
        uploadClient?.close()
        rpcClient = null
        rpcCookies = null
        uploadClient = null
        uploadCookies = null
        lastPersistedCookies = null
    }

    override suspend fun loadMailbox(): JSONObject = withRpcClient { it.mailbox(INBOX_PAGE_SIZE) }

    /** Fetches the older inbox page after [cursor] (an `end_cursor` value). */
    override suspend fun loadOlderConversations(cursor: String): JSONObject = withRpcClient {
        it.mailboxPage(cursor, INBOX_PAGE_SIZE)
    }

    override suspend fun loadFolder(folder: String, cursor: String): JSONObject = withRpcClient {
        it.folderPage(folder, cursor, INBOX_PAGE_SIZE)
    }

    override suspend fun loadThread(threadId: String): JSONObject = withRpcClient {
        it.thread(threadId, THREAD_PAGE_SIZE)
    }

    override suspend fun searchUsers(query: String): JSONObject = withRpcClient {
        it.searchUsers(query)
    }

    override suspend fun profile(igid: String): JSONObject = withRpcClient {
        it.profile(igid)
    }

    override suspend fun setUserBlocked(igId: String, blocked: Boolean): JSONObject = withRpcClient {
        it.blockUser(igId, blocked)
    }

    override suspend fun loadNotesTray(): JSONObject = withRpcClient { it.notesTray() }

    override suspend fun createNote(text: String): JSONObject = withRpcClient {
        it.createNote(text)
    }

    override suspend fun deleteNote(trayItemId: String): JSONObject = withRpcClient {
        it.deleteNote(trayItemId)
    }

    override suspend fun replyNote(
        trayItemId: String,
        otherUserIGID: String,
        text: String,
    ): JSONObject = withRpcClient { it.replyNote(trayItemId, otherUserIGID, text) }

    override suspend fun transcribeAudio(attachmentFbid: String): String {
        val text = withRpcClient { it.transcribeAudio(attachmentFbid) }
            .optString("text")
            .trim()
        if (text.isEmpty()) {
            throw IllegalStateException("Instagram returned an empty transcription")
        }
        return text
    }

    override suspend fun sendNewDm(recipientFbid: String, text: String, otid: String): JSONObject =
        withRpcClient { it.sendNewDM(recipientFbid, text, otid) }

    /** Fetches the page of messages older than [cursor] (an `oldest_cursor` value). */
    override suspend fun loadOlder(threadId: String, cursor: String): JSONObject = withRpcClient {
        it.thread(threadId, THREAD_PAGE_SIZE, cursor)
    }

    override suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = withRpcClient {
        it.sendText(
            threadId = threadId,
            text = text,
            replyTo = replyTo,
            otid = otid,
            mentionsJson = mentionsJson,
            forwardedFromThreadId = forwardedFromThreadId,
            forwardedFromOwn = forwardedFromOwn,
        )
    }

    /** Uploads one attachment and sends it to an existing thread on the upload lane. */
    override suspend fun sendMedia(
        threadId: String,
        filePath: String,
        fileName: String,
        mimeType: String,
        replyTo: String,
        otid: String,
        voice: Boolean,
        waveformJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = withUploadClient {
        it.sendMedia(
            threadId = threadId,
            filePath = filePath,
            filename = fileName,
            mimeType = mimeType,
            replyTo = replyTo,
            otid = otid,
            voice = voice,
            waveformJson = waveformJson,
            forwardedFromThreadId = forwardedFromThreadId,
            forwardedFromOwn = forwardedFromOwn,
        )
    }

    /**
     * Marks the thread read up to [messageId]. The long thread ID and target
     * timestamp come from the loaded conversation, so the Go core does not have
     * to fetch the whole thread page again.
     */
    override suspend fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject = withRpcClient {
        it.markRead(threadId, messageId, longThreadId, timestampMs)
    }

    /** Adds or removes one emoji reaction on [messageId]. */
    override suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject = withRpcClient {
        it.react(threadId, messageId, emoji, remove)
    }

    /** Replaces the text of one of the viewer's own messages. */
    override suspend fun edit(threadId: String, messageId: String, text: String): JSONObject =
        withRpcClient { it.edit(threadId, messageId, text) }

    /** Removes one of the viewer's own messages for everyone. */
    override suspend fun unsend(threadId: String, messageId: String): JSONObject = withRpcClient {
        it.unsend(threadId, messageId)
    }

    override suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean,
    ): JSONObject = withRpcClient {
        it.pinMessage(threadId, messageId, replaceOldest)
    }

    override suspend fun unpinMessage(threadId: String, messageId: String): JSONObject =
        withRpcClient { it.unpinMessage(threadId, messageId) }

    override suspend fun addMembers(threadId: String, userIgIds: List<String>): JSONObject =
        withRpcClient { it.addMembers(threadId, userIgIds) }

    override suspend fun removeMember(threadId: String, userIgId: String): JSONObject =
        withRpcClient { it.removeMember(threadId, userIgId) }

    override suspend fun leaveGroup(threadId: String): JSONObject =
        withRpcClient { it.leaveGroup(threadId) }

    override suspend fun createGroup(
        recipientFbids: List<String>,
        title: String,
        otid: String,
    ): JSONObject = withRpcClient { it.createGroup(recipientFbids, title, otid) }

    override suspend fun editGroupTitle(threadId: String, title: String): JSONObject =
        withRpcClient { it.editGroupTitle(threadId, title) }

    override suspend fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject =
        withRpcClient { it.editGroupAvatar(threadId, avatar) }

    override suspend fun removeGroupAvatar(threadId: String): JSONObject =
        withRpcClient { it.removeGroupAvatar(threadId) }

    override suspend fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject =
        withRpcClient { it.addAdmins(threadId, userIgIds) }

    override suspend fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject =
        withRpcClient { it.removeAdmins(threadId, userIgIds) }

    override suspend fun setMuted(threadId: String, muteSeconds: Int): JSONObject =
        withRpcClient { it.mute(threadId, muteSeconds) }

    override suspend fun setPinned(threadId: String, pinned: Boolean): JSONObject =
        withRpcClient { it.pin(threadId, pinned) }

    override suspend fun loadChatThemes(threadFbid: String): JSONObject =
        withRpcClient { it.chatThemes(threadFbid) }

    override suspend fun setChatTheme(threadIgid: String, themeId: String): JSONObject =
        withRpcClient { it.setChatTheme(threadIgid, themeId) }

    override suspend fun clearChatTheme(threadIgid: String): JSONObject =
        withRpcClient { it.clearChatTheme(threadIgid) }

    override suspend fun deleteThread(threadId: String, markAsSpam: Boolean): JSONObject =
        withRpcClient { it.deleteThread(threadId, markAsSpam) }

    override suspend fun acceptMessageRequest(threadId: String): JSONObject =
        withRpcClient { it.acceptMessageRequest(threadId) }

    /**
     * Downloads one attachment into the app cache and returns the local file.
     * Cache hits return without touching the Go client; concurrent requests for
     * the same attachment share one transfer; distinct attachments stream in
     * parallel without stalling interactive RPCs.
     */
    override suspend fun downloadMedia(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ): File = withContext(Dispatchers.IO) {
        require(!media.isRestricted) { "Limited media must be viewed in Instagram" }
        val cacheDir = sessionStore.mediaCacheDir
        val baseName = mediaCacheKey(threadId, messageId, media.partIndex, media.targetId, media.targetUrl)
        val epoch = downloadCache.snapshot()
        val identity = epoch to baseName
        downloadCache.find(baseName, epoch)?.let { return@withContext it }

        var isOwner = false
        val deferred = downloadMutex.withLock {
            inFlightDownloads[identity] ?: CompletableDeferred<File>().also {
                inFlightDownloads[identity] = it
                isOwner = true
            }
        }
        if (!isOwner) {
            deferred.await()
            return@withContext requireNotNull(downloadCache.find(baseName, epoch)) { "Media cache file is unavailable" }
        }

        try {
            val file = downloadCache.find(baseName, epoch)
                ?: performMediaDownload(cacheDir, baseName, threadId, messageId, media, epoch)
            deferred.complete(file)
            file
        } catch (error: Throwable) {
            deferred.completeExceptionally(error)
            throw error
        } finally {
            // A cancelled owner must not leave a failed deferred registered forever.
            withContext(NonCancellable) {
                downloadMutex.withLock {
                    if (inFlightDownloads[identity] === deferred) inFlightDownloads.remove(identity)
                }
            }
        }
    }

    private suspend fun performMediaDownload(
        cacheDir: File,
        baseName: String,
        threadId: String,
        messageId: String,
        media: MessageMedia,
        epoch: Long,
    ): File {
        val (active, generation) = acquireRpcClient()
        val temp = newMediaStagingFile(cacheDir)
        try {
            val result = if (media.targetId.isNotBlank()) {
                active.downloadSharedMedia(media.targetId, media.shortcode, media.targetUrl, temp.absolutePath)
            } else {
                active.downloadMedia(threadId, messageId, media.partIndex, temp.absolutePath)
            }
            persistRotatedCookies(active, generation)
            currentCoroutineContext().ensureActive()
            val size = when (val raw = result.opt("size_bytes")) {
                is Int -> raw.toLong()
                is Long -> raw
                else -> error("Missing or invalid media download size")
            }
            val extension = mediaDownloadExtension(result.optString("mime_type"), media.type)
            return stateMutex.withLock {
                check(generation == sessionGeneration) { "Session changed during media download" }
                currentCoroutineContext().ensureActive()
                downloadCache.publish(baseName, extension, temp, size, epoch)
            }
        } finally {
            temp.delete()
        }
    }

    /** Invalidate active downloads before removing completed cache files. */
    override suspend fun clearMediaCache(): Unit = withContext(Dispatchers.IO) {
        downloadCache.clear()
    }

    private suspend fun <T> withRpcClient(block: (ProtocolBackend) -> T): T =
        withContext(Dispatchers.IO) {
            val (active, generation) = acquireRpcClient()
            val result = block(active)
            persistRotatedCookies(active, generation)
            result
        }

    private suspend fun <T> withUploadClient(block: (ProtocolBackend) -> T): T =
        withContext(Dispatchers.IO) {
            uploadMutex.withLock {
                val (active, generation) = acquireUploadClient()
                val result = block(active)
                persistRotatedCookies(active, generation)
                result
            }
        }

    private suspend fun acquireRpcClient(): Pair<ProtocolBackend, Long> = stateMutex.withLock {
        val cookies = sessionStore.readCookies()
            ?: error("cookies.json not found at ${sessionStore.cookieLocation}")
        if (lastPersistedCookies != null && cookies != lastPersistedCookies) {
            sessionGeneration++
            rpcClient?.close()
            uploadClient?.close()
            rpcClient = null
            uploadClient = null
            rpcCookies = null
            uploadCookies = null
        }
        // Reuse the bootstrapped client until the stored session changes. Each
        // new client costs a page load and mailbox query.
        val active = rpcClient ?: clientFactory(cookies).also {
            rpcClient = it
            rpcCookies = cookies
            lastPersistedCookies = cookies
        }
        active to sessionGeneration
    }

    private suspend fun acquireUploadClient(): Pair<ProtocolBackend, Long> = stateMutex.withLock {
        val cookies = sessionStore.readCookies()
            ?: error("cookies.json not found at ${sessionStore.cookieLocation}")
        if (lastPersistedCookies != null && cookies != lastPersistedCookies) {
            sessionGeneration++
            rpcClient?.close()
            uploadClient?.close()
            rpcClient = null
            uploadClient = null
            rpcCookies = null
            uploadCookies = null
        }
        val active = uploadClient ?: clientFactory(cookies).also {
            uploadClient = it
            uploadCookies = cookies
            lastPersistedCookies = cookies
        }
        active to sessionGeneration
    }

    /**
     * Instagram rotates routing cookies on responses. Persist a changed jar so
     * the next process uses the same values; an incomplete export is refused by
     * the Go side and never replaces the stored session.
     */
    private suspend fun persistRotatedCookies(active: ProtocolBackend, generation: Long) {
        val exported = runCatching { active.exportCookiesJson() }.getOrNull() ?: return
        if (exported.isBlank()) return
        stateMutex.withLock {
            if (generation != sessionGeneration || exported == lastPersistedCookies) return
            runCatching { sessionStore.saveCookies(exported) }
                .onSuccess {
                    lastPersistedCookies = exported
                    if (rpcClient === active) rpcCookies = exported
                    if (uploadClient === active) uploadCookies = exported
                }
        }
    }

}
