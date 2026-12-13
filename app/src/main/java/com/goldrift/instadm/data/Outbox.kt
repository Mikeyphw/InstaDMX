package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.media.copyMediaFingerprint
import io.github.mikeyphw.instadmx.media.newMediaStagingFile
import io.github.mikeyphw.instadmx.media.publishMediaCacheFile
import io.github.mikeyphw.instadmx.media.usableCacheFile
import androidx.room.withTransaction
import com.goldrift.instadm.data.db.AttachmentEntity
import com.goldrift.instadm.data.db.InstaDmDatabase
import com.goldrift.instadm.data.db.MessageEntity
import com.goldrift.instadm.data.db.MessageStatus
import com.goldrift.instadm.data.db.OutboxEntity
import com.goldrift.instadm.data.db.OutboxKind
import com.goldrift.instadm.data.db.OutboxState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private const val MAX_ATTEMPTS = 3
private const val RETRY_BACKOFF_MS = 2_000L

data class ShareEnqueueResult(
    val queuedThreadIds: List<String>,
    val failedMediaCount: Int = 0,
    val lastMediaError: String? = null,
)

/** One local media file ready to be forwarded across target conversations. */
data class ForwardMediaItem(
    val sourceFile: File,
    val kind: String,
    val fileName: String,
    val mimeType: String,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Int = 0,
    val voice: Boolean = false,
    val waveform: List<Float> = emptyList(),
)

/**
 * Stages one independent file per OTID in [outboxDir] while invoking [writePrimary]
 * once. Independent files ensure completing one thread's upload never moves or deletes
 * the copy still queued for another thread.
 */
internal suspend fun stageMediaCopies(
    outboxDir: File,
    otids: List<String>,
    extension: String,
    writePrimary: suspend (File) -> Unit,
): List<File> = withContext(Dispatchers.IO) {
    if (otids.isEmpty()) return@withContext emptyList()
    outboxDir.mkdirs()
    val primary = File(outboxDir, "${otids.first()}.$extension")
    val created = mutableListOf(primary)
    try {
        writePrimary(primary)
        for (otid in otids.drop(1)) {
            val copy = File(outboxDir, "$otid.$extension")
            created += copy
            primary.copyTo(copy, overwrite = true)
        }
        created.toList()
    } catch (error: Throwable) {
        created.forEach { runCatching { it.delete() } }
        throw error
    }
}

/** Sends an outbox row through the Go core. Kept behind an interface for tests. */
interface OutboxSender {
    suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): JSONObject

    suspend fun sendMedia(
        threadId: String,
        filePath: String,
        fileName: String,
        mimeType: String,
        replyTo: String = "",
        otid: String,
        voice: Boolean = false,
        waveformJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): JSONObject

    suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject

    suspend fun edit(
        threadId: String,
        messageId: String,
        text: String,
    ): JSONObject

    suspend fun unsend(
        threadId: String,
        messageId: String,
    ): JSONObject

    suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean = true,
    ): JSONObject

    suspend fun unpinMessage(
        threadId: String,
        messageId: String,
    ): JSONObject

    suspend fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject
}

class ProtocolOutboxSender(private val repository: ProtocolApi) : OutboxSender {
    override suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = repository.sendText(
        threadId = threadId,
        text = text,
        replyTo = replyTo,
        otid = otid,
        mentionsJson = mentionsJson,
        forwardedFromThreadId = forwardedFromThreadId,
        forwardedFromOwn = forwardedFromOwn,
    )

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
    ): JSONObject = repository.sendMedia(
        threadId = threadId,
        filePath = filePath,
        fileName = fileName,
        mimeType = mimeType,
        replyTo = replyTo,
        otid = otid,
        voice = voice,
        waveformJson = waveformJson,
        forwardedFromThreadId = forwardedFromThreadId,
        forwardedFromOwn = forwardedFromOwn,
    )

    override suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject = repository.react(threadId, messageId, emoji, remove)

    override suspend fun edit(
        threadId: String,
        messageId: String,
        text: String,
    ): JSONObject = repository.edit(threadId, messageId, text)

    override suspend fun unsend(
        threadId: String,
        messageId: String,
    ): JSONObject = repository.unsend(threadId, messageId)

    override suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean,
    ): JSONObject = repository.pinMessage(threadId, messageId, replaceOldest)

    override suspend fun unpinMessage(
        threadId: String,
        messageId: String,
    ): JSONObject = repository.unpinMessage(threadId, messageId)

    override suspend fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject = repository.markRead(threadId, messageId, longThreadId, timestampMs)
}

/**
 * Durable queue for outgoing sends and message/thread actions. Rows survive
 * process death; sends reuse the same OTID so Instagram can deduplicate them,
 * and non-send actions coalesce per target and retry on reconnect.
 */
class Outbox(
    private val db: InstaDmDatabase,
    private val chatStore: ChatStore,
    private val sender: OutboxSender,
    private val mediaReader: MediaReader,
    private val outboxDir: File,
    private val mediaCacheDir: File,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryBackoffMs: Long = RETRY_BACKOFF_MS,
    private val cacheLimitBytes: () -> Long = { MEDIA_CACHE_MAX_BYTES },
    private val activityGeneration: () -> Long = { 0L },
    private val onMessageSent: (Long, String) -> Unit = { _, _ -> },
    private val realtimeStatus: Flow<RealtimeStatus> = RealtimeBus.status,
) {
    private val threadDao = db.threads()
    private val messageDao = db.messages()
    private val outboxDao = db.outbox()

    private val started = AtomicBoolean(false)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val _mediaProcessingProgress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** Active on-device image/video compression progress keyed by local message ID (-1f = indeterminate, 0f..1f = percent). */
    val mediaProcessingProgress: StateFlow<Map<String, Float>> = _mediaProcessingProgress.asStateFlow()

    private fun updateMediaProgress(localId: String, progress: Float) {
        _mediaProcessingProgress.update { current ->
            if (current[localId] == progress) current else current + (localId to progress)
        }
    }

    private fun clearMediaProgress(localId: String) {
        _mediaProcessingProgress.update { current ->
            if (localId in current) current - localId else current
        }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            outboxDao.resetInFlight()
            drain()
            for (signal in wake) {
                drain()
            }
        }
        scope.launch {
            var wasConnected = false
            realtimeStatus.collect { status ->
                val connected = status == RealtimeStatus.Connected
                if (connected && !wasConnected) {
                    retryFailedActions()
                }
                wasConnected = connected
            }
        }
    }

    /** Queues a text message and returns the local message ID. */
    suspend fun enqueueText(
        threadId: String,
        text: String,
        reply: ReplySnapshot? = null,
        mentions: List<MessageMention> = emptyList(),
        timestampMs: Long = clock(),
    ): String {
        val otid = OfflineThreadingIds.next()
        val localId = db.withTransaction {
            insertTextRow(
                threadId = threadId,
                text = text,
                reply = reply,
                mentions = mentions,
                otid = otid,
                timestampMs = timestampMs,
                viewerFbid = chatStore.viewerFbid(),
            )
        }
        wake.trySend(Unit)
        return localId
    }

    /**
     * Inserts an optimistic pending bubble right away, stages/compresses the
     * picked bytes into app-private storage, then queues the upload. The staged
     * copy is what survives process death; the content URI may not.
     */
    suspend fun enqueueMedia(
        threadId: String,
        picked: PickedMedia,
        reply: ReplySnapshot? = null,
        timestampMs: Long = clock(),
    ): String {
        val otid = OfflineThreadingIds.next()
        val localId = "local:${UUID.randomUUID()}"
        val extension = stagedExtensionFor(picked)

        // Show the pending bubble immediately so long video transcodes never
        // make the attachment vanish from the chat.
        db.withTransaction {
            insertOptimisticMediaPreview(
                localId = localId,
                threadId = threadId,
                picked = picked,
                reply = reply,
                otid = otid,
                timestampMs = timestampMs,
                viewerFbid = chatStore.viewerFbid(),
            )
        }

        var stagedPicked = picked
        val file = try {
            stageMediaCopies(outboxDir, listOf(otid), extension) { target ->
                stagedPicked = mediaReader.copyTo(picked, target) { progress ->
                    updateMediaProgress(localId, progress)
                }
            }.single()
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                removeOptimisticMediaPreview(localId, threadId)
            }
            throw error
        } finally {
            clearMediaProgress(localId)
        }

        try {
            db.withTransaction {
                finalizeMediaOutboxRow(
                    localId = localId,
                    threadId = threadId,
                    picked = stagedPicked,
                    file = file,
                    reply = reply,
                    otid = otid,
                    timestampMs = timestampMs,
                )
            }
        } catch (error: Throwable) {
            runCatching { file.delete() }
            withContext(NonCancellable) {
                removeOptimisticMediaPreview(localId, threadId)
            }
            throw error
        }
        wake.trySend(Unit)
        return localId
    }

    /**
     * Stages shared attachments once per file and queues independent messages
     * across [threadIds] in one database transaction.
     */
    suspend fun enqueueShare(
        threadIds: List<String>,
        text: String,
        media: List<PickedMedia>,
    ): ShareEnqueueResult {
        val targets = threadIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val trimmedText = text.trim()
        if (targets.isEmpty() || (trimmedText.isEmpty() && media.isEmpty())) {
            return ShareEnqueueResult(emptyList())
        }

        data class StagedShareMedia(
            val picked: PickedMedia,
            val otids: List<String>,
            val files: List<File>,
        )

        val staged = mutableListOf<StagedShareMedia>()
        var failedMediaCount = 0
        var lastMediaError: String? = null
        try {
            for (picked in media) {
                val otids = List(targets.size) { OfflineThreadingIds.next() }
                val extension = stagedExtensionFor(picked)
                try {
                    var stagedPicked = picked
                    val files = stageMediaCopies(outboxDir, otids, extension) { target ->
                        stagedPicked = mediaReader.copyTo(picked, target)
                    }
                    staged += StagedShareMedia(picked = stagedPicked, otids = otids, files = files)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    failedMediaCount++
                    lastMediaError = error.message?.takeIf { it.isNotBlank() }
                        ?: error.javaClass.simpleName
                }
            }
        } catch (cancellation: CancellationException) {
            staged.forEach { item -> item.files.forEach { runCatching { it.delete() } } }
            throw cancellation
        }

        if (staged.isEmpty() && trimmedText.isEmpty()) {
            return ShareEnqueueResult(
                queuedThreadIds = emptyList(),
                failedMediaCount = failedMediaCount,
                lastMediaError = lastMediaError,
            )
        }

        withContext(NonCancellable) {
            try {
                db.withTransaction {
                    val viewerFbid = chatStore.viewerFbid()
                    // Keep timestamps monotonic across threads so OutboxDao.nextPending
                    // drains each thread's media and note together in order.
                    var stamp = clock()
                    targets.forEachIndexed { threadIndex, threadId ->
                        staged.forEach { item ->
                            insertMediaRow(
                                threadId = threadId,
                                picked = item.picked,
                                file = item.files[threadIndex],
                                otid = item.otids[threadIndex],
                                timestampMs = stamp++,
                                viewerFbid = viewerFbid,
                            )
                        }
                        if (trimmedText.isNotEmpty()) {
                            insertTextRow(
                                threadId = threadId,
                                text = trimmedText,
                                reply = null,
                                otid = OfflineThreadingIds.next(),
                                timestampMs = stamp++,
                                viewerFbid = viewerFbid,
                            )
                        }
                    }
                }
            } catch (error: Throwable) {
                staged.forEach { item -> item.files.forEach { runCatching { it.delete() } } }
                throw error
            }
        }
        wake.trySend(Unit)
        return ShareEnqueueResult(
            queuedThreadIds = targets,
            failedMediaCount = failedMediaCount,
            lastMediaError = lastMediaError,
        )
    }

    /**
     * Copies local forwarded attachments into the durable outbox and queues
     * forwarded text and/or media across [threadIds] in one database transaction.
     */
    suspend fun enqueueForward(
        threadIds: List<String>,
        text: String,
        media: List<ForwardMediaItem>,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): ShareEnqueueResult {
        val targets = threadIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val trimmedText = text.trim()
        val sourceLongThreadId = forwardedFromThreadId.trim()
        if (targets.isEmpty() || sourceLongThreadId.isEmpty() || (trimmedText.isEmpty() && media.isEmpty())) {
            return ShareEnqueueResult(emptyList())
        }

        data class StagedForwardMedia(
            val item: ForwardMediaItem,
            val otids: List<String>,
            val files: List<File>,
        )

        val staged = mutableListOf<StagedForwardMedia>()
        var failedMediaCount = 0
        var lastMediaError: String? = null
        try {
            for (item in media) {
                val otids = List(targets.size) { OfflineThreadingIds.next() }
                val extension = item.sourceFile.extension.ifBlank {
                    extensionFor(item.mimeType, item.kind)
                }
                try {
                    val files = stageMediaCopies(outboxDir, otids, extension) { target ->
                        if (!item.sourceFile.isFile) error("attachment file is missing")
                        item.sourceFile.copyTo(target, overwrite = true)
                    }
                    staged += StagedForwardMedia(item = item, otids = otids, files = files)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    failedMediaCount++
                    lastMediaError = error.message?.takeIf { it.isNotBlank() }
                        ?: error.javaClass.simpleName
                }
            }
        } catch (cancellation: CancellationException) {
            staged.forEach { entry -> entry.files.forEach { runCatching { it.delete() } } }
            throw cancellation
        }

        if (staged.isEmpty() && trimmedText.isEmpty()) {
            return ShareEnqueueResult(
                queuedThreadIds = emptyList(),
                failedMediaCount = failedMediaCount,
                lastMediaError = lastMediaError,
            )
        }

        withContext(NonCancellable) {
            try {
                db.withTransaction {
                    val viewerFbid = chatStore.viewerFbid()
                    var stamp = clock()
                    targets.forEachIndexed { threadIndex, threadId ->
                        staged.forEach { entry ->
                            val item = entry.item
                            val file = entry.files[threadIndex]
                            val picked = PickedMedia(
                                uri = android.net.Uri.fromFile(file),
                                fileName = item.fileName,
                                mimeType = item.mimeType,
                                sizeBytes = file.length(),
                                width = item.width,
                                height = item.height,
                                durationMs = item.durationMs,
                            )
                            insertMediaRow(
                                threadId = threadId,
                                picked = picked,
                                file = file,
                                otid = entry.otids[threadIndex],
                                timestampMs = stamp++,
                                viewerFbid = viewerFbid,
                                voice = item.voice,
                                waveformJson = waveformJson(item.waveform),
                                forwardedFromThreadId = sourceLongThreadId,
                                forwardedFromOwn = forwardedFromOwn,
                            )
                        }
                        if (trimmedText.isNotEmpty()) {
                            insertTextRow(
                                threadId = threadId,
                                text = trimmedText,
                                reply = null,
                                otid = OfflineThreadingIds.next(),
                                timestampMs = stamp++,
                                viewerFbid = viewerFbid,
                                forwardedFromThreadId = sourceLongThreadId,
                                forwardedFromOwn = forwardedFromOwn,
                            )
                        }
                    }
                }
            } catch (error: Throwable) {
                staged.forEach { entry -> entry.files.forEach { runCatching { it.delete() } } }
                throw error
            }
        }
        wake.trySend(Unit)
        return ShareEnqueueResult(
            queuedThreadIds = targets,
            failedMediaCount = failedMediaCount,
            lastMediaError = lastMediaError,
        )
    }

    private suspend fun insertTextRow(
        threadId: String,
        text: String,
        reply: ReplySnapshot?,
        mentions: List<MessageMention> = emptyList(),
        otid: String,
        timestampMs: Long,
        viewerFbid: Long,
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): String {
        val localId = "local:${UUID.randomUUID()}"
        val encodedMentions = mentionsToJson(mentions)
        val trimmedForwardSource = forwardedFromThreadId.trim()
        messageDao.upsertMessage(
            MessageEntity(
                id = localId,
                localId = localId,
                threadId = threadId,
                timestampMs = timestampMs,
                kind = "text",
                text = text,
                mentionsJson = encodedMentions,
                replyToId = reply?.id.orEmpty(),
                replyToText = reply?.text.orEmpty(),
                replyToSender = reply?.senderName.orEmpty(),
                replyToIsFromViewer = reply?.isFromViewer ?: false,
                replyToKind = reply?.kind.orEmpty(),
                replyToMediaCount = reply?.mediaCount ?: 0,
                otid = otid,
                isFromViewer = true,
                status = MessageStatus.PENDING,
                isForwarded = trimmedForwardSource.isNotEmpty(),
            ),
        )
        outboxDao.insert(
            OutboxEntity(
                threadId = threadId,
                kind = "text",
                payloadJson = JSONObject()
                    .put("text", text)
                    .put("reply_to", reply?.id.orEmpty())
                    .apply {
                        if (encodedMentions.isNotEmpty()) put("mentions", encodedMentions)
                        if (trimmedForwardSource.isNotEmpty()) {
                            put("forwarded_from_thread_id", trimmedForwardSource)
                            put("forwarded_from_own", forwardedFromOwn)
                        }
                    }
                    .toString(),
                localMessageId = localId,
                otid = otid,
                state = OutboxState.PENDING,
                createdAt = timestampMs,
                updatedAt = timestampMs,
            ),
        )
        threadDao.updateLastMessage(
            threadId = threadId,
            messageId = localId,
            timestampMs = timestampMs,
            text = text,
            kind = "text",
            fromViewer = true,
            senderFbid = viewerFbid,
            now = timestampMs,
        )
        return localId
    }

    private suspend fun insertOptimisticMediaPreview(
        localId: String,
        threadId: String,
        picked: PickedMedia,
        reply: ReplySnapshot? = null,
        otid: String,
        timestampMs: Long,
        viewerFbid: Long,
    ) {
        val previewUri = picked.uri.toString()
        messageDao.upsertMessage(
            MessageEntity(
                id = localId,
                localId = localId,
                threadId = threadId,
                timestampMs = timestampMs,
                kind = picked.kind,
                replyToId = reply?.id.orEmpty(),
                replyToText = reply?.text.orEmpty(),
                replyToSender = reply?.senderName.orEmpty(),
                replyToIsFromViewer = reply?.isFromViewer ?: false,
                replyToKind = reply?.kind.orEmpty(),
                replyToMediaCount = reply?.mediaCount ?: 0,
                otid = otid,
                isFromViewer = true,
                status = MessageStatus.PENDING,
                mediaCount = 1,
            ),
        )
        messageDao.upsertAttachments(
            listOf(
                AttachmentEntity(
                    messageId = localId,
                    partIndex = 0,
                    kind = picked.kind,
                    url = previewUri,
                    previewUrl = previewUri,
                    width = picked.width,
                    height = picked.height,
                    durationMs = picked.durationMs.toLong(),
                    mimeType = picked.mimeType,
                    localPath = "",
                    downloadState = AttachmentEntity.DOWNLOAD_READY,
                ),
            ),
        )
        threadDao.updateLastMessage(
            threadId = threadId,
            messageId = localId,
            timestampMs = timestampMs,
            text = "",
            kind = picked.kind,
            fromViewer = true,
            senderFbid = viewerFbid,
            now = timestampMs,
        )
    }

    private suspend fun finalizeMediaOutboxRow(
        localId: String,
        threadId: String,
        picked: PickedMedia,
        file: File,
        reply: ReplySnapshot? = null,
        otid: String,
        timestampMs: Long,
    ) {
        val localUri = file.toURI().toString()
        messageDao.upsertAttachments(
            listOf(
                AttachmentEntity(
                    messageId = localId,
                    partIndex = 0,
                    kind = picked.kind,
                    url = localUri,
                    previewUrl = localUri,
                    width = picked.width,
                    height = picked.height,
                    durationMs = picked.durationMs.toLong(),
                    mimeType = picked.mimeType,
                    localPath = file.absolutePath,
                    downloadState = AttachmentEntity.DOWNLOAD_READY,
                ),
            ),
        )
        outboxDao.insert(
            OutboxEntity(
                threadId = threadId,
                kind = "media",
                payloadJson = JSONObject()
                    .put("file_path", file.absolutePath)
                    .put("file_name", picked.fileName)
                    .put("mime_type", picked.mimeType)
                    .put("kind", picked.kind)
                    .put("width", picked.width)
                    .put("height", picked.height)
                    .put("duration_ms", picked.durationMs)
                    .apply { if (reply != null && reply.id.isNotBlank()) put("reply_to", reply.id) }
                    .toString(),
                localMessageId = localId,
                otid = otid,
                state = OutboxState.PENDING,
                createdAt = timestampMs,
                updatedAt = timestampMs,
            ),
        )
    }

    private suspend fun removeOptimisticMediaPreview(localId: String, threadId: String) {
        db.withTransaction {
            messageDao.deleteAttachments(localId)
            messageDao.delete(localId)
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
                    now = clock(),
                )
            }
        }
    }

    private suspend fun insertMediaRow(
        threadId: String,
        picked: PickedMedia,
        file: File,
        reply: ReplySnapshot? = null,
        otid: String,
        timestampMs: Long,
        viewerFbid: Long,
        voice: Boolean = false,
        waveformJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): String {
        val localId = "local:${UUID.randomUUID()}"
        val localUri = file.toURI().toString()
        val trimmedForwardSource = forwardedFromThreadId.trim()
        messageDao.upsertMessage(
            MessageEntity(
                id = localId,
                localId = localId,
                threadId = threadId,
                timestampMs = timestampMs,
                kind = picked.kind,
                replyToId = reply?.id.orEmpty(),
                replyToText = reply?.text.orEmpty(),
                replyToSender = reply?.senderName.orEmpty(),
                replyToIsFromViewer = reply?.isFromViewer ?: false,
                replyToKind = reply?.kind.orEmpty(),
                replyToMediaCount = reply?.mediaCount ?: 0,
                otid = otid,
                isFromViewer = true,
                status = MessageStatus.PENDING,
                mediaCount = 1,
                isForwarded = trimmedForwardSource.isNotEmpty(),
            ),
        )
        messageDao.upsertAttachments(
            listOf(
                AttachmentEntity(
                    messageId = localId,
                    partIndex = 0,
                    kind = picked.kind,
                    url = localUri,
                    previewUrl = localUri,
                    width = picked.width,
                    height = picked.height,
                    durationMs = picked.durationMs.toLong(),
                    mimeType = picked.mimeType,
                    localPath = file.absolutePath,
                    waveform = waveformJson.takeIf { it.isNotBlank() },
                    downloadState = AttachmentEntity.DOWNLOAD_READY,
                ),
            ),
        )
        outboxDao.insert(
            OutboxEntity(
                threadId = threadId,
                kind = "media",
                payloadJson = JSONObject()
                    .put("file_path", file.absolutePath)
                    .put("file_name", picked.fileName)
                    .put("mime_type", picked.mimeType)
                    .put("kind", picked.kind)
                    .put("width", picked.width)
                    .put("height", picked.height)
                    .put("duration_ms", picked.durationMs)
                    .apply {
                        if (reply != null && reply.id.isNotBlank()) put("reply_to", reply.id)
                        if (voice) put("voice", true)
                        if (waveformJson.isNotBlank()) put("waveform", waveformJson)
                        if (trimmedForwardSource.isNotEmpty()) {
                            put("forwarded_from_thread_id", trimmedForwardSource)
                            put("forwarded_from_own", forwardedFromOwn)
                        }
                    }
                    .toString(),
                localMessageId = localId,
                otid = otid,
                state = OutboxState.PENDING,
                createdAt = timestampMs,
                updatedAt = timestampMs,
            ),
        )
        threadDao.updateLastMessage(
            threadId = threadId,
            messageId = localId,
            timestampMs = timestampMs,
            text = "",
            kind = picked.kind,
            fromViewer = true,
            senderFbid = viewerFbid,
            now = timestampMs,
        )
        return localId
    }

    /**
     * Copies a finished voice recording into app-private storage and queues it
     * as a voice note. The recorder writes to the cache, which the system may
     * evict; the copy is what survives process death and retries.
     */
    suspend fun enqueueVoiceNote(
        threadId: String,
        recording: RecordedVoice,
        reply: ReplySnapshot? = null,
    ): String {
        val otid = OfflineThreadingIds.next()
        val extension = extensionFor(recording.mimeType, "audio")
        val file = withContext(Dispatchers.IO) {
            if (!recording.file.isFile) error("recording file is missing")
            if (recording.file.length() > MediaPolicy.MAX_MEDIA_BYTES) {
                error("recording is larger than the voice-note limit")
            }
            outboxDir.mkdirs()
            val target = File(outboxDir, "$otid.$extension")
            recording.file.copyTo(target, overwrite = true)
            recording.file.delete()
            target
        }
        val waveform = waveformJson(recording.waveform)

        val now = clock()
        val localId = "local:${UUID.randomUUID()}"
        val localUri = file.toURI().toString()
        db.withTransaction {
            messageDao.upsertMessage(
                pendingVoiceMessage(
                    localId = localId,
                    threadId = threadId,
                    timestampMs = now,
                    otid = otid,
                    reply = reply,
                ),
            )
            messageDao.upsertAttachments(
                listOf(
                    AttachmentEntity(
                        messageId = localId,
                        partIndex = 0,
                        kind = "audio",
                        url = localUri,
                        previewUrl = localUri,
                        durationMs = recording.durationMs.toLong(),
                        mimeType = recording.mimeType,
                        localPath = file.absolutePath,
                        waveform = waveform.takeIf { it.isNotBlank() },
                        downloadState = AttachmentEntity.DOWNLOAD_READY,
                    ),
                ),
            )
            outboxDao.insert(
                OutboxEntity(
                    threadId = threadId,
                    kind = "media",
                    payloadJson = voiceOutboxPayload(
                        filePath = file.absolutePath,
                        recording = recording,
                        waveform = waveform,
                        reply = reply,
                    ).toString(),
                    localMessageId = localId,
                    otid = otid,
                    state = OutboxState.PENDING,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            threadDao.updateLastMessage(
                threadId = threadId,
                messageId = localId,
                timestampMs = now,
                text = "",
                kind = "audio",
                fromViewer = true,
                senderFbid = chatStore.viewerFbid(),
                now = now,
            )
        }
        wake.trySend(Unit)
        return localId
    }

    /**
     * Applies the viewer's reaction to Room immediately and queues the mutation
     * so transient failures and process deaths are retried.
     */
    suspend fun enqueueReaction(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
        timestampMs: Long = clock(),
    ) {
        if (threadId.isBlank() || messageId.isBlank()) return
        if (!remove && emoji.isBlank()) return
        val queued = db.withTransaction {
            if (remove) {
                chatStore.removeViewerReaction(messageId)
            } else {
                chatStore.setReaction(messageId, chatStore.viewerFbid(), emoji, isFromViewer = true)
            }
            enqueueNonSendAction(
                threadId = threadId,
                kind = OutboxKind.REACTION,
                messageId = messageId,
                timestampMs = timestampMs,
                payload = JSONObject()
                    .put("message_id", messageId)
                    .put("emoji", emoji)
                    .put("remove", remove),
                createdAt = timestampMs,
            )
        }
        if (queued) wake.trySend(Unit)
    }

    /**
     * Applies a message edit to Room immediately and queues the edit for retry.
     */
    suspend fun enqueueEdit(
        threadId: String,
        messageId: String,
        text: String,
        editedAtMs: Long = clock(),
    ) {
        if (threadId.isBlank() || messageId.isBlank() || text.isBlank()) return
        val queued = db.withTransaction {
            chatStore.editMessageText(messageId, text, editedAtMs)
            enqueueNonSendAction(
                threadId = threadId,
                kind = OutboxKind.EDIT,
                messageId = messageId,
                timestampMs = editedAtMs,
                payload = JSONObject()
                    .put("message_id", messageId)
                    .put("text", text)
                    .put("edited_at", editedAtMs),
                createdAt = editedAtMs,
            )
        }
        if (queued) wake.trySend(Unit)
    }

    /**
     * Tombstones the message in Room immediately and queues the unsend, dropping
     * any pending edits, reactions, or pins targeting the same message.
     */
    suspend fun enqueueUnsend(
        threadId: String,
        messageId: String,
        timestampMs: Long = clock(),
    ) {
        if (threadId.isBlank() || messageId.isBlank()) return
        val queued = db.withTransaction {
            chatStore.tombstoneMessage(messageId)
            enqueueNonSendAction(
                threadId = threadId,
                kind = OutboxKind.UNSEND,
                messageId = messageId,
                timestampMs = timestampMs,
                payload = JSONObject().put("message_id", messageId),
                createdAt = timestampMs,
            )
        }
        if (queued) wake.trySend(Unit)
    }

    /**
     * Applies a message pin or unpin to Room immediately and queues the mutation;
     * the server's authoritative pinned list reconciles the order on completion.
     */
    suspend fun enqueuePin(
        threadId: String,
        messageId: String,
        pinned: Boolean,
        replaceOldest: Boolean = true,
        timestampMs: Long = clock(),
    ) {
        if (threadId.isBlank() || messageId.isBlank()) return
        val queued = db.withTransaction {
            chatStore.setPinnedMessage(threadId, messageId, pinned = pinned)
            enqueueNonSendAction(
                threadId = threadId,
                kind = OutboxKind.PIN,
                messageId = messageId,
                timestampMs = timestampMs,
                payload = JSONObject()
                    .put("message_id", messageId)
                    .put("pinned", pinned)
                    .put("replace_oldest", replaceOldest),
                createdAt = timestampMs,
            )
        }
        if (queued) wake.trySend(Unit)
    }

    /**
     * Queues a read receipt for [threadId], superseding older queued receipts for
     * the same thread without regressing a newer pending watermark.
     */
    suspend fun enqueueMarkRead(
        threadId: String,
        messageId: String,
        longThreadId: String = "",
        timestampMs: Long = 0L,
        createdAt: Long = clock(),
    ) {
        if (threadId.isBlank() || messageId.isBlank()) return
        val queued = db.withTransaction {
            enqueueNonSendAction(
                threadId = threadId,
                kind = OutboxKind.READ,
                messageId = messageId,
                timestampMs = timestampMs,
                payload = JSONObject()
                    .put("message_id", messageId)
                    .put("long_thread_id", longThreadId)
                    .put("timestamp_ms", timestampMs),
                createdAt = createdAt,
            )
        }
        if (queued) wake.trySend(Unit)
    }

    private suspend fun enqueueNonSendAction(
        threadId: String,
        kind: String,
        messageId: String,
        timestampMs: Long,
        payload: JSONObject,
        createdAt: Long,
    ): Boolean {
        val existing = outboxDao.queuedForThread(threadId)
        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = kind,
            messageId = messageId,
            timestampMs = timestampMs,
        )
        if (plan.deleteIds.isNotEmpty()) {
            outboxDao.deleteByIds(plan.deleteIds)
        }
        if (!plan.enqueueNew) return false
        outboxDao.insert(
            OutboxEntity(
                threadId = threadId,
                kind = kind,
                payloadJson = payload.toString(),
                localMessageId = null,
                otid = OfflineThreadingIds.next(),
                state = OutboxState.PENDING,
                createdAt = createdAt,
                updatedAt = createdAt,
            ),
        )
        return true
    }

    /** Re-queues failed non-send actions (reactions, edits, unsends, pins, reads). */
    suspend fun retryFailedActions() {
        if (outboxDao.requeueFailedNonSendActions(clock()) > 0) {
            wake.trySend(Unit)
        }
    }

    /** Drops queued read receipts when the user disables publishing read receipts. */
    suspend fun cancelPendingReadReceipts() {
        outboxDao.deleteQueuedByKind(OutboxKind.READ)
    }

    /** Re-queues a failed outgoing message. */
    suspend fun retry(localMessageId: String) {
        val entry = outboxDao.byLocalMessage(localMessageId) ?: return
        outboxDao.updateState(entry.id, OutboxState.PENDING, 0, "", clock())
        messageDao.setStatus(localMessageId, MessageStatus.PENDING)
        wake.trySend(Unit)
    }

    /** Processes queued rows until none are left. */
    suspend fun drain() {
        while (scope.isActive) {
            val entry = outboxDao.nextPending() ?: return
            process(entry)
        }
    }

    private suspend fun process(entry: OutboxEntity) {
        val now = clock()
        outboxDao.updateState(entry.id, OutboxState.SENDING, entry.attempts, "", now)

        val activityEpoch = runCatching(activityGeneration).getOrDefault(-1L)
        val result = runCatching { send(entry) }
        result.onSuccess { response ->
            val released = complete(entry, response)
            outboxDao.delete(entry.id)
            // Activity tracking must not affect the durable send result.
            if (entry.kind == OutboxKind.TEXT || entry.kind == OutboxKind.MEDIA) {
                runCatching { onMessageSent(activityEpoch, response.optString("message_id").ifBlank { response.optString("id") }.ifBlank { "outgoing:${entry.otid}" }) }
            }
            if (released != null) withContext(Dispatchers.IO) { File(released).delete() }
        }.onFailure { error ->
            val attempts = entry.attempts + 1
            val message = (error.message ?: error.javaClass.simpleName).take(500)
            val localId = entry.localMessageId
            if (attempts >= MAX_ATTEMPTS || error is MediaPickException) {
                AppLog.w("Outbox", "send ${entry.kind} failed permanently after $attempts attempts: ${error.javaClass.simpleName}")
                outboxDao.updateState(entry.id, OutboxState.FAILED, attempts, message, clock())
                if (localId != null) messageDao.setStatus(localId, MessageStatus.FAILED)
            } else {
                AppLog.w("Outbox", "send ${entry.kind} failed (attempt $attempts/$MAX_ATTEMPTS): ${error.javaClass.simpleName}")
                outboxDao.updateState(entry.id, OutboxState.PENDING, attempts, message, clock())
                if (localId != null) messageDao.setStatus(localId, MessageStatus.PENDING)
                delay(retryBackoffMs * attempts)
            }
        }
    }

    private suspend fun send(entry: OutboxEntity): JSONObject {
        val payload = JSONObject(entry.payloadJson)
        val forwardedFromThreadId = payload.optString("forwarded_from_thread_id")
        val forwardedFromOwn = payload.optBoolean("forwarded_from_own")
        return when (entry.kind) {
            OutboxKind.TEXT -> sender.sendText(
                threadId = entry.threadId,
                text = payload.optString("text"),
                replyTo = payload.optString("reply_to"),
                otid = entry.otid,
                mentionsJson = payload.optString("mentions"),
                forwardedFromThreadId = forwardedFromThreadId,
                forwardedFromOwn = forwardedFromOwn,
            )

            OutboxKind.MEDIA -> {
                val path = payload.optString("file_path")
                val exists = withContext(Dispatchers.IO) { File(path).isFile }
                if (!exists) error("attachment file is missing")
                sender.sendMedia(
                    threadId = entry.threadId,
                    filePath = path,
                    fileName = payload.optString("file_name"),
                    mimeType = payload.optString("mime_type"),
                    replyTo = payload.optString("reply_to"),
                    otid = entry.otid,
                    voice = payload.optBoolean("voice"),
                    waveformJson = payload.optString("waveform"),
                    forwardedFromThreadId = forwardedFromThreadId,
                    forwardedFromOwn = forwardedFromOwn,
                )
            }

            OutboxKind.REACTION -> sender.react(
                threadId = entry.threadId,
                messageId = payload.optString("message_id"),
                emoji = payload.optString("emoji"),
                remove = payload.optBoolean("remove"),
            )

            OutboxKind.EDIT -> sender.edit(
                threadId = entry.threadId,
                messageId = payload.optString("message_id"),
                text = payload.optString("text"),
            )

            OutboxKind.UNSEND -> sender.unsend(
                threadId = entry.threadId,
                messageId = payload.optString("message_id"),
            )

            OutboxKind.PIN -> {
                val messageId = payload.optString("message_id")
                if (payload.optBoolean("pinned", true)) {
                    sender.pinMessage(
                        threadId = entry.threadId,
                        messageId = messageId,
                        replaceOldest = payload.optBoolean("replace_oldest", true),
                    )
                } else {
                    sender.unpinMessage(
                        threadId = entry.threadId,
                        messageId = messageId,
                    )
                }
            }

            OutboxKind.READ -> sender.markRead(
                threadId = entry.threadId,
                messageId = payload.optString("message_id"),
                longThreadId = payload.optString("long_thread_id"),
                timestampMs = payload.optLong("timestamp_ms"),
            )

            else -> error("unsupported outbox kind ${entry.kind}")
        }
    }

    private suspend fun complete(entry: OutboxEntity, result: JSONObject): String? {
        val payload = JSONObject(entry.payloadJson)
        when (entry.kind) {
            OutboxKind.TEXT -> {
                val localId = entry.localMessageId ?: return null
                chatStore.completeOutgoingText(
                    localMessageId = localId,
                    threadId = entry.threadId,
                    result = result,
                    fallbackText = payload.optString("text"),
                )
            }

            OutboxKind.MEDIA -> {
                val localId = entry.localMessageId ?: return null
                val path = payload.optString("file_path")
                val localPath = copyToMediaCache(entry.otid, path)
                chatStore.completeOutgoingMedia(
                    localMessageId = localId,
                    threadId = entry.threadId,
                    result = result,
                    kind = payload.optString("kind"),
                    localPath = localPath,
                    width = payload.optInt("width"),
                    height = payload.optInt("height"),
                    durationMs = payload.optLong("duration_ms"),
                    waveform = payload.optString("waveform"),
                )
                return path.takeIf { localPath != path }
            }

            OutboxKind.REACTION -> {
                val messageId = payload.optString("message_id")
                if (hasNewerQueuedMutation(entry.threadId, messageId, OutboxKind.REACTION)) return null
                if (payload.optBoolean("remove")) {
                    chatStore.removeViewerReaction(messageId)
                } else {
                    chatStore.setReaction(
                        messageId = messageId,
                        senderFbid = chatStore.viewerFbid(),
                        emoji = payload.optString("emoji"),
                        isFromViewer = true,
                    )
                }
            }

            OutboxKind.EDIT -> {
                val messageId = payload.optString("message_id")
                if (hasNewerQueuedMutation(entry.threadId, messageId, OutboxKind.EDIT)) return null
                val text = payload.optString("text")
                val serverText = result.optString("text").ifBlank { text }
                val serverEditedAt = result.optLong("timestamp_ms").takeIf { it > 0 }
                    ?: payload.optLong("edited_at").takeIf { it > 0 }
                    ?: clock()
                chatStore.editMessageText(messageId, serverText, serverEditedAt)
            }

            OutboxKind.UNSEND -> {
                chatStore.tombstoneMessage(payload.optString("message_id"))
            }

            OutboxKind.PIN -> {
                val messageId = payload.optString("message_id")
                if (hasNewerQueuedMutation(entry.threadId, messageId, OutboxKind.PIN)) return null
                val pinned = payload.optBoolean("pinned", true)
                val ids = parsePinnedMessageIds(result)
                chatStore.setPinnedMessage(entry.threadId, messageId, pinned = pinned, pinnedIds = ids)
            }

            OutboxKind.READ -> {
                chatStore.markThreadReadIncludingActivity(entry.threadId, payload.optLong("timestamp_ms"))
            }
        }
        return null
    }

    private suspend fun hasNewerQueuedMutation(
        threadId: String,
        messageId: String,
        kind: String,
    ): Boolean = outboxDao.queuedForThread(threadId).any { queued ->
        if (queued.kind != kind && queued.kind != OutboxKind.UNSEND) return@any false
        payloadMessageId(queued.payloadJson) == messageId
    }

    /** Keep the durable queued file until the completed message and queue removal are recorded. */
    private suspend fun copyToMediaCache(otid: String, path: String): String =
        withContext(Dispatchers.IO) {
            val source = File(path)
            if (!usableCacheFile(source) || !otid.matches(Regex("[0-9]+")) ||
                source.absoluteFile.parentFile?.canonicalFile != outboxDir.canonicalFile) return@withContext path
            val extension = source.extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,8}")) } ?: "bin"
            val target = File(mediaCacheDir, "outbox_$otid.$extension")
            var staging: File? = null
            try {
                val temp = newMediaStagingFile(mediaCacheDir).also { staging = it }
                val size = source.length()
                val fingerprint = source.inputStream().use { input ->
                    temp.outputStream().use { output -> copyMediaFingerprint(input, output) }
                }
                check(fingerprint.bytes == size && source.length() == size) { "Queued media changed during cache copy" }
                check(temp.inputStream().use { copyMediaFingerprint(it) } == fingerprint) { "Cache copy verification failed" }
                publishMediaCacheFile(temp, target, size, cacheLimitBytes()).absolutePath
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                path
            } finally {
                staging?.delete()
            }
        }

    /** Removes queued work and its copied attachments (used on logout). */
    suspend fun clear() {
        outboxDao.clear()
        withContext(Dispatchers.IO) {
            outboxDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    private fun stagedExtensionFor(picked: PickedMedia): String {
        val imagePlan = ImageCompressionPolicy.plan(
            mimeType = picked.mimeType,
            sizeBytes = picked.sizeBytes,
            width = picked.width,
            height = picked.height,
        )
        if (imagePlan is ImageCompressionPlan.Compress) return "jpg"

        val videoPlan = VideoTranscodePolicy.plan(
            mimeType = picked.mimeType,
            sizeBytes = picked.sizeBytes,
            width = picked.width,
            height = picked.height,
            durationMs = picked.durationMs,
        )
        if (videoPlan is VideoTranscodePlan.Transcode) return "mp4"

        return extensionFor(picked.mimeType, picked.kind)
    }

    private fun extensionFor(mimeType: String, kind: String): String = when {
        mimeType == "image/jpeg" -> "jpg"
        mimeType == "image/png" -> "png"
        mimeType == "image/gif" -> "gif"
        mimeType == "image/webp" -> "webp"
        mimeType.startsWith("video/") || kind == "video" -> "mp4"
        mimeType.startsWith("audio/") || kind == "audio" -> "m4a"
        else -> "bin"
    }
}

internal fun pendingVoiceMessage(
    localId: String,
    threadId: String,
    timestampMs: Long,
    otid: String,
    reply: ReplySnapshot?,
): MessageEntity = MessageEntity(
    id = localId,
    localId = localId,
    threadId = threadId,
    timestampMs = timestampMs,
    kind = "audio",
    replyToId = reply?.id.orEmpty(),
    replyToText = reply?.text.orEmpty(),
    replyToSender = reply?.senderName.orEmpty(),
    replyToIsFromViewer = reply?.isFromViewer ?: false,
    replyToKind = reply?.kind.orEmpty(),
    replyToMediaCount = reply?.mediaCount ?: 0,
    otid = otid,
    isFromViewer = true,
    status = MessageStatus.PENDING,
    mediaCount = 1,
)

internal fun voiceOutboxPayload(
    filePath: String,
    recording: RecordedVoice,
    waveform: String,
    reply: ReplySnapshot?,
): JSONObject = JSONObject()
    .put("file_path", filePath)
    .put("file_name", recording.fileName)
    .put("mime_type", recording.mimeType)
    .put("kind", "audio")
    .put("duration_ms", recording.durationMs)
    .put("voice", true)
    .put("waveform", waveform)
    .apply { if (reply != null && reply.id.isNotBlank()) put("reply_to", reply.id) }

internal data class OutboxCoalescePlan(
    val deleteIds: List<Long>,
    val enqueueNew: Boolean,
)

/**
 * Decides which queued rows in a thread are superseded by a new non-send action.
 * In-flight (`sending`) rows are never deleted so the drain loop finishes them cleanly.
 */
internal fun planOutboxActionCoalescing(
    existing: List<OutboxEntity>,
    kind: String,
    messageId: String,
    timestampMs: Long,
): OutboxCoalescePlan {
    val queued = existing.filter {
        it.state == OutboxState.PENDING || it.state == OutboxState.FAILED
    }
    return when (kind) {
        OutboxKind.REACTION, OutboxKind.EDIT, OutboxKind.PIN -> {
            val superseded = queued
                .filter { it.kind == kind && payloadMessageId(it.payloadJson) == messageId }
                .map { it.id }
            OutboxCoalescePlan(deleteIds = superseded, enqueueNew = true)
        }

        OutboxKind.UNSEND -> {
            val superseded = queued
                .filter {
                    (it.kind == OutboxKind.REACTION ||
                        it.kind == OutboxKind.EDIT ||
                        it.kind == OutboxKind.PIN ||
                        it.kind == OutboxKind.UNSEND) &&
                        payloadMessageId(it.payloadJson) == messageId
                }
                .map { it.id }
            OutboxCoalescePlan(deleteIds = superseded, enqueueNew = true)
        }

        OutboxKind.READ -> {
            val reads = queued.filter { it.kind == OutboxKind.READ }
            val hasNewerOrEqualPending = reads.any {
                it.state == OutboxState.PENDING && payloadTimestampMs(it.payloadJson) >= timestampMs
            }
            if (hasNewerOrEqualPending) {
                return OutboxCoalescePlan(deleteIds = emptyList(), enqueueNew = false)
            }
            val hasStrictlyNewerFailed = reads.any {
                it.state == OutboxState.FAILED && payloadTimestampMs(it.payloadJson) > timestampMs
            }
            if (hasStrictlyNewerFailed) {
                return OutboxCoalescePlan(deleteIds = emptyList(), enqueueNew = false)
            }
            val superseded = reads
                .filter { payloadTimestampMs(it.payloadJson) <= timestampMs }
                .map { it.id }
            OutboxCoalescePlan(deleteIds = superseded, enqueueNew = true)
        }

        else -> OutboxCoalescePlan(deleteIds = emptyList(), enqueueNew = true)
    }
}

private fun payloadMessageId(payloadJson: String): String =
    runCatching { JSONObject(payloadJson).optString("message_id") }.getOrDefault("")

private fun payloadTimestampMs(payloadJson: String): Long =
    runCatching { JSONObject(payloadJson).optLong("timestamp_ms") }.getOrDefault(0L)

private fun parsePinnedMessageIds(json: JSONObject): List<String> {
    val array = json.optJSONArray("pinned_message_ids") ?: return emptyList()
    return buildList(array.length()) {
        for (index in 0 until array.length()) {
            val id = array.optString(index).trim()
            if (id.isNotEmpty()) add(id)
        }
    }
}
