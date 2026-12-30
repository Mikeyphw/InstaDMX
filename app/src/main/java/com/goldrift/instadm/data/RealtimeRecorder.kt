package com.goldrift.instadm.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/** Avoid a mailbox refresh per message for a thread outside the first page. */
private const val UNKNOWN_THREAD_REFRESH_MS = 60_000L

/** Coalesce a theme delta and its paired admin notice into one GraphQL fetch. */
private const val THEME_SYNC_COALESCE_MS = 1_500L

/**
 * Applies DGW events to Room. It is process-scoped (not tied to the UI), so a
 * message that arrives while the foreground service is running is stored even
 * if the activity was never opened.
 */
class RealtimeRecorder(
    private val chatStore: ChatStore,
    private val scope: CoroutineScope,
    private val onIncomingMessage: (RealtimeEvent) -> Unit = {},
    private val syncThread: suspend (String) -> Unit = {},
    private val syncThreadTheme: suspend (String) -> Unit = {},
    private val refreshMailbox: suspend () -> Unit,
) {
    private val unknownThreadRefreshAt = mutableMapOf<String, Long>()
    private val themeSyncAt = mutableMapOf<String, Long>()
    private val reactionSyncLocks = mutableMapOf<String, Mutex>()
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            RealtimeBus.events.collect { event -> apply(event) }
        }
    }

    suspend fun apply(event: RealtimeEvent) {
        when (event.type) {
            "message.new", "message.admin" -> newMessage(event)
            "message.edit" -> editMessage(event)
            "message.delete" -> deleteMessage(event)
            "message.pin" -> pinMessage(event)
            "reaction.add", "reaction.remove" -> reaction(event)
            "read.receipt" -> readReceipt(event)
            "mark.read" -> markRead(event)
            "member.join" -> memberJoin(event)
            "member.leave" -> memberLeave(event)
            "admin.change" -> adminChange(event)
            "thread.name" -> threadName(event)
            "thread.image" -> threadImage(event)
            "thread.mute" -> threadMute(event)
            "thread.pin" -> threadPin(event)
            "thread.delete" -> threadDelete(event)
            "thread.folder" -> threadFolder(event)
            "resnapshot" -> scope.launch { runCatching { refreshMailbox() } }
        }
        if (event.mayChangeChatTheme) {
            scheduleThemeSync(event.threadId)
        }
    }

    private fun scheduleThemeSync(threadId: String) {
        if (threadId.isBlank()) return
        scope.launch {
            reactionLock(threadId).withLock {
                val now = System.currentTimeMillis()
                val last = themeSyncAt[threadId] ?: 0L
                if (now - last < THEME_SYNC_COALESCE_MS) return@withLock
                themeSyncAt[threadId] = now
                runCatching { syncThreadTheme(threadId) }
            }
        }
    }

    private suspend fun threadName(event: RealtimeEvent) {
        if (event.threadId.isBlank() || event.threadTitle.isBlank()) return
        chatStore.updateTitle(event.threadId, event.threadTitle)
    }

    private suspend fun threadImage(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        chatStore.updateAvatar(event.threadId, event.threadImageUrl)
    }

    private suspend fun threadMute(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        chatStore.updateMuted(event.threadId, event.isMuted)
    }

    private suspend fun threadPin(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        chatStore.updatePinned(event.threadId, event.isPinned)
    }

    private suspend fun threadDelete(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        chatStore.deleteThread(event.threadId)
    }

    private suspend fun threadFolder(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        val targetFolder = event.folder.trim().uppercase()
        if (targetFolder.isBlank()) return
        chatStore.updateFolder(event.threadId, targetFolder, event.igInboxFolder.trim())
    }

    private suspend fun memberJoin(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        if (event.participants.isNotEmpty() || event.threadTitle.isNotBlank()) {
            chatStore.addParticipants(
                threadId = event.threadId,
                participants = event.participants.map { participant ->
                    com.goldrift.instadm.data.db.ParticipantEntity(
                        threadId = event.threadId,
                        igUserId = participant.igId,
                        fbid = participant.fbid,
                        username = participant.username,
                        name = participant.name,
                        avatarUrl = participant.avatarUrl,
                        isViewer = participant.isViewer,
                    )
                },
                title = event.threadTitle,
            )
        }
        if (event.message != null) {
            newMessage(event)
        }
    }

    private suspend fun memberLeave(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        if (event.fromViewer) {
            chatStore.deleteThread(event.threadId)
            return
        }
        if (event.participantFbid != 0L) {
            chatStore.removeParticipant(threadId = event.threadId, userFbid = event.participantFbid)
        }
        if (event.message != null) {
            newMessage(event)
        }
    }

    private suspend fun adminChange(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        chatStore.updateAdminUserIds(event.threadId, event.adminUserIds)
    }

    private suspend fun newMessage(event: RealtimeEvent) {
        val message = event.message ?: return
        if (event.threadId.isBlank() || message.id.isBlank()) return

        val known = chatStore.threadExists(event.threadId)
        chatStore.ingestRealtimeMessage(event.threadId, message)
        if (!known) refreshUnknownThread(event.threadId)
        if (message.needsSync) {
            syncDegradedMessage(event, message)
        } else {
            onIncomingMessage(event)
        }
    }

    /**
     * DGW degrades some messages (such as Meta AI's GEN_AI_RICH_RESPONSE_XMA)
     * to a placeholder stub with only a short snippet, while IGDThreadDetailQuery
     * returns the full response. Fetch the thread so Room and notifications get
     * the complete body immediately.
     */
    private fun syncDegradedMessage(event: RealtimeEvent, message: RealtimeMessage) {
        scope.launch {
            reactionLock(event.threadId).withLock {
                runCatching { syncThread(event.threadId) }
                val updated = chatStore.message(message.id)
                val resolved = if (updated != null && updated.text.isNotBlank()) {
                    event.copy(
                        message = message.copy(
                            text = updated.text,
                            kind = updated.kind,
                            needsSync = false,
                        ),
                    )
                } else {
                    event
                }
                onIncomingMessage(resolved)
            }
        }
    }

    private suspend fun editMessage(event: RealtimeEvent) {
        val message = event.message ?: return
        if (event.threadId.isBlank() || message.id.isBlank() || message.text.isBlank()) return
        chatStore.editMessageText(message.id, message.text, event.timestampMs)
    }

    private suspend fun deleteMessage(event: RealtimeEvent) {
        val message = event.message ?: return
        if (event.threadId.isBlank() || message.id.isBlank()) return
        chatStore.tombstoneMessage(message.id)
    }

    private suspend fun pinMessage(event: RealtimeEvent) {
        if (event.threadId.isBlank()) return
        val missingMetadata = chatStore.applyPinEvent(
            threadId = event.threadId,
            pinnedIds = event.pinnedMessageIds,
            unpinnedIds = event.unpinnedMessageIds,
        )
        if (missingMetadata) {
            scope.launch {
                reactionLock(event.threadId).withLock {
                    runCatching { syncThread(event.threadId) }
                }
            }
        }
    }

    private suspend fun reaction(event: RealtimeEvent) {
        val messageID = event.message?.id.orEmpty()
        if (event.threadId.isBlank() || messageID.isBlank() || event.reaction.isBlank()) return

        if (event.type == "reaction.remove") {
            if (event.fromViewer) {
                chatStore.removeViewerReaction(messageID)
            }
            if (event.participantFbid != 0L) {
                chatStore.removeReaction(messageID, event.participantFbid)
            }
            return
        }

        chatStore.setReaction(
            messageId = messageID,
            senderFbid = if (event.fromViewer) chatStore.viewerFbid() else event.participantFbid,
            emoji = event.reaction,
            isFromViewer = event.fromViewer,
        )
        syncReactionLog(event)
    }

    /**
     * Instagram pushes a like or reaction as a reaction delta only; the matching
     * "Liked a message" / "Reacted … to your message" entry is written
     * server-side and never arrives over DGW. Fetching the newest page is what
     * puts that entry in Room, so the inbox preview and the notification can use
     * its real text and timestamp instead of waiting for an unrelated refresh.
     */
    private fun syncReactionLog(event: RealtimeEvent) {
        if (event.fromViewer || event.timestampMs <= 0 || event.threadId.isBlank()) return
        scope.launch {
            reactionLock(event.threadId).withLock { publishReactionLog(event) }
        }
    }

    private suspend fun publishReactionLog(event: RealtimeEvent) {
        val log = chatStore.reactionLog(event.threadId, event.timestampMs)
            ?: run {
                runCatching { syncThread(event.threadId) }
                chatStore.reactionLog(event.threadId, event.timestampMs)
            }
            ?: return
        if (log.isFromViewer) return

        onIncomingMessage(
            RealtimeEvent(
                type = "message.admin",
                threadId = event.threadId,
                message = RealtimeMessage(
                    id = log.id,
                    text = log.text,
                    senderName = log.senderName,
                    senderFbid = log.senderFbid,
                    isFromViewer = false,
                    timestampMs = log.timestampMs,
                    kind = log.kind,
                ),
            ),
        )
    }

    // Reactions land one delta per emoji, so a burst of them must not start a
    // page fetch each; the second fetch also sees the first one's entry.
    private fun reactionLock(threadId: String): Mutex =
        synchronized(reactionSyncLocks) {
            reactionSyncLocks.getOrPut(threadId) { Mutex() }
        }

    private suspend fun readReceipt(event: RealtimeEvent) {
        if (event.threadId.isBlank() || event.timestampMs <= 0) return
        if (event.fromViewer) {
            chatStore.markThreadRead(event.threadId, event.timestampMs)
        } else {
            chatStore.markParticipantSeen(
                threadId = event.threadId,
                participantFbid = event.participantFbid,
                watermarkMs = event.timestampMs,
            )
        }
    }

    private suspend fun markRead(event: RealtimeEvent) {
        if (event.threadId.isBlank() || event.timestampMs <= 0) return
        // A read made on another client arrives as mark.read. It carries the
        // read watermark Instagram itself recorded, so it clears the badge and
        // the notification exactly like reading the chat here.
        chatStore.markThreadRead(event.threadId, event.timestampMs)
    }

    /**
     * A message for a thread outside the loaded inbox page has no title or
     * participants yet. Fetch the mailbox once per thread per minute so the row
     * becomes tappable instead of staying a header-less stub.
     */
    private suspend fun refreshUnknownThread(threadId: String) {
        val now = System.currentTimeMillis()
        val last = unknownThreadRefreshAt[threadId] ?: 0L
        if (now - last < UNKNOWN_THREAD_REFRESH_MS) return
        unknownThreadRefreshAt[threadId] = now
        runCatching { refreshMailbox() }
    }
}
