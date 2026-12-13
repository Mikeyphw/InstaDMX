package com.goldrift.instadm

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.ChatStore
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.RealtimeMessage
import com.goldrift.instadm.data.db.AttachmentEntity
import com.goldrift.instadm.data.db.InstaDmDatabase
import com.goldrift.instadm.data.db.MessageEntity
import com.goldrift.instadm.data.db.MessageStatus
import com.goldrift.instadm.data.parseWaveform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ChatStoreTest {
    private lateinit var db: InstaDmDatabase
    private lateinit var store: ChatStore

    private val now = 1_800_000_000_000L

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, InstaDmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = ChatStore(db) { now }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun mailboxStoresThreadPreviewAndParticipants() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))

        val inbox = store.observeInbox().first()
        assertEquals(1, inbox.size)
        val row = inbox.single()
        assertEquals("thread-1", row.thread.id)
        assertEquals("Test Participant", row.thread.title)
        assertEquals(1_700_000_000_000L, row.thread.lastActivityMs)
        assertEquals("message-1", row.thread.lastMessageId)
        assertEquals("see you soon", row.thread.lastMessageText)
        assertEquals("text", row.thread.lastMessageKind)
        assertTrue(!row.thread.lastMessageFromViewer)
        assertEquals(1, row.participants.size)
        assertEquals("Test Participant", row.participants.single().name)
        assertEquals(now, store.inboxSyncedAt())
        assertEquals("viewer-ig", store.viewer("viewer_ig_id"))
        val viewer = store.viewerProfile()
        assertEquals("Me", viewer.name)
        assertEquals("https://cdn.example.invalid/me.jpg", viewer.avatarUrl)
    }

    @Test
    fun mailboxStoresParticipantNicknames() = runBlocking {
        val mailbox = JSONObject(MAILBOX)
        mailbox.getJSONArray("threads")
            .getJSONObject(0)
            .getJSONArray("participants")
            .getJSONObject(0)
            .put("nickname", "Testy")

        store.ingestMailbox(mailbox)

        val participant = store.observeInbox().first().single().participants.single()
        assertEquals("Testy", participant.nickname)
        assertEquals("Test Participant", participant.name)

        store.ingestRealtimeMessage(
            threadId = "t1",
            message = RealtimeMessage(
                id = "m-rt-nick",
                senderFbid = 200L,
                senderName = "Test Participant",
                text = "ping",
                isFromViewer = false,
                timestampMs = now + 10_000L,
                kind = "text",
            ),
        )

        assertEquals("Testy", store.message("m-rt-nick")?.senderName)
    }

    @Test
    fun ingestingTheSameMailboxTwiceDoesNotDuplicate() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestMailbox(JSONObject(MAILBOX))

        val inbox = store.observeInbox().first()
        assertEquals(1, inbox.size)
        assertEquals(1, inbox.single().participants.size)
    }

    @Test
    fun threadStoresMessagesAndUpdatesPreview() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        val messages = store.observeThread("thread-1").first()
        assertEquals(2, messages.size)
        assertEquals("message-1", messages[0].message.id)
        assertEquals("hello", messages[0].message.text)
        assertEquals("message-2", messages[1].message.id)
        assertEquals(1, messages[1].attachments.size)
        assertEquals("image", messages[1].attachments.single().kind)
        assertTrue(messages[1].message.isFromViewer)

        val thread = store.observeInbox().first().single().thread
        assertEquals("message-2", thread.lastMessageId)
        assertEquals("", thread.lastMessageText)
        assertEquals("image", thread.lastMessageKind)
        assertTrue(thread.lastMessageFromViewer)
        assertTrue(thread.hasMoreOlder)
        assertEquals("older-cursor", thread.oldestCursor)
        assertEquals(now, thread.messagesSyncedAt)
    }

    @Test
    fun receiptForUnknownThreadDoesNotViolateForeignKey() = runBlocking {
        store.markParticipantSeen("unknown", 222L, 1_700_000_000_900L)
        assertTrue(store.observeReadReceipts("unknown").first().isEmpty())
    }

    @Test
    fun threadStoresEachParticipantsWatermarkForSeenAvatars() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        val receipts = store.observeReadReceipts("thread-1").first()
        assertEquals(2, receipts.size)
        assertEquals(
            1_700_000_000_000L,
            receipts.first { it.participantFbid == 111L }.watermarkMs,
        )
        assertEquals(
            1_700_000_000_600L,
            receipts.first { it.participantFbid == 222L }.watermarkMs,
        )

        store.markParticipantSeen("thread-1", 222L, 1_700_000_000_900L)
        store.markParticipantSeen("thread-1", 222L, 1_700_000_000_500L)
        assertEquals(
            1_700_000_000_900L,
            store.observeReadReceipts("thread-1").first()
                .first { it.participantFbid == 222L }.watermarkMs,
        )

        // A thread-detail snapshot captured before the socket receipt must not
        // rewind it when the fetch completes later.
        store.ingestThread(JSONObject(THREAD))
        assertEquals(
            1_700_000_000_900L,
            store.observeReadReceipts("thread-1").first()
                .first { it.participantFbid == 222L }.watermarkMs,
        )
    }

    @Test
    fun ingestingTheSameThreadDoesNotDuplicateMessages() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        store.ingestThread(JSONObject(THREAD))

        assertEquals(2, store.observeThread("thread-1").first().size)
    }

    @Test
    fun clearingDownloadedMediaResetsDeliveredAttachmentPaths() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        db.messages().setAttachmentFile(
            messageId = "message-2",
            partIndex = 0,
            path = "/tmp/cached.jpg",
            uri = "file:///tmp/cached.jpg",
        )

        val ready = store.observeThread("thread-1").first()
            .first { it.message.id == "message-2" }
        val readyAttachment = ready.attachments.single()
        assertEquals("/tmp/cached.jpg", readyAttachment.localPath)
        assertEquals("file:///tmp/cached.jpg", readyAttachment.url)
        assertEquals(AttachmentEntity.DOWNLOAD_READY, readyAttachment.downloadState)

        store.clearDownloadedMediaFiles()

        val cleared = store.observeThread("thread-1").first()
            .first { it.message.id == "message-2" }
        val clearedAttachment = cleared.attachments.single()
        assertEquals("", clearedAttachment.localPath)
        assertEquals("", clearedAttachment.url)
        assertEquals("", clearedAttachment.previewUrl)
        assertEquals(AttachmentEntity.DOWNLOAD_NONE, clearedAttachment.downloadState)
    }

    @Test
    fun mailboxRefreshKeepsLocalPagingState() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        store.ingestMailbox(JSONObject(MAILBOX))

        val thread = store.observeInbox().first().single().thread
        assertEquals("older-cursor", thread.oldestCursor)
        assertTrue(thread.hasMoreOlder)
        assertEquals(now, thread.messagesSyncedAt)
        assertEquals(2, store.observeThread("thread-1").first().size)
    }

    @Test
    fun olderPageAddsMessagesWithoutTouchingThePreview() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        store.ingestOlderPage(JSONObject(OLDER_PAGE))

        val messages = store.observeThread("thread-1").first()
        assertEquals(3, messages.size)
        assertEquals("message-0", messages.first().message.id)
        assertEquals("end-cursor", store.conversationThread("thread-1").oldestCursor)
        assertEquals("message-2", store.conversationThread("thread-1").lastMessageId)
    }

    @Test
    fun threadWithReadReceiptsMarksViewerMessagesSeen() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        val messages = store.observeThread("thread-1").first()
        assertTrue(messages[1].message.seen)
        assertEquals(1_700_000_002_000L, store.conversationThread("thread-1").readWatermarkMs)
    }

    @Test
    fun unreadCountsTrackIncomingMessagesAboveTheReadWatermark() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        // The thread's own receipt already covers the cached incoming message.
        assertTrue(store.observeUnreadCounts().first().isEmpty())

        store.ingestRealtimeMessage(
            "thread-1",
            RealtimeMessage(
                id = "message-3",
                text = "see you at seven",
                senderName = "Test Participant",
                senderFbid = 222,
                isFromViewer = false,
                timestampMs = 1_700_000_003_000,
                kind = "text",
            ),
        )

        assertEquals(1, store.observeUnreadCounts().first().single().unreadCount)
        assertEquals(1, store.unreadCount("thread-1"))

        store.ingestSentText(
            "thread-1",
            JSONObject(
                """{ "message_id": "message-4", "timestamp_ms": 1700000004000, "text": "hi" }""",
            ),
            fallbackText = "hi",
        )
        // The viewer's own reply does not belong in the badge.
        assertEquals(1, store.observeUnreadCounts().first().single().unreadCount)
        assertEquals(1, store.unreadCount("thread-1"))

        store.markThreadRead("thread-1", 1_700_000_003_000)

        assertTrue(store.observeUnreadCounts().first().isEmpty())
        assertEquals(0, store.unreadCount("thread-1"))
    }

    /**
     * Needs a device: Room and the in-memory database only run under
     * instrumentation, so this case is unrun on the JVM (AGENTS.md).
     */
    @Test
    fun statusFetchWithANonAdvancingReceiptKeepsTheMarkedUnreadFlag() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        assertEquals(1_700_000_002_000L, store.conversationThread("thread-1").readWatermarkMs)

        // The server marks the thread unread after that watermark was stored.
        store.ingestMailbox(markedUnreadMailbox())
        assertTrue(db.threads().thread("thread-1")!!.markedUnread)

        // A fetched status page repeats the same viewer receipt. That fetch is
        // not a read, so the flag the mailbox set must survive it.
        store.ingestThread(JSONObject(THREAD))

        assertTrue(db.threads().thread("thread-1")!!.markedUnread)
    }

    /**
     * Needs a device: Room and the in-memory database only run under
     * instrumentation, so this case is unrun on the JVM (AGENTS.md).
     */
    @Test
    fun markThreadReadIncludingActivityClearsUnreadReactionLogs() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-1" },
                  "messages": [
                    { "id": "mid.visible", "sender_fbid": 222, "timestamp_ms": 1800000003000, "text": "hello", "kind": "text", "is_from_viewer": false },
                    { "id": "mid.log", "sender_fbid": 222, "timestamp_ms": 1800000005000, "text": "Liked a message", "kind": "reaction-log", "is_from_viewer": false }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        // The hidden activity row counts as unread even though the transcript hides it.
        assertEquals(2, store.unreadCount("thread-1"))

        // A receipt for the visible message alone leaves the newer activity row above the watermark.
        store.markThreadRead("thread-1", 1_800_000_003_000)
        assertEquals(1, store.unreadCount("thread-1"))

        // Covering the activity row clears both.
        store.markThreadReadIncludingActivity("thread-1", 0L)
        assertEquals(0, store.unreadCount("thread-1"))

        // A row that lands after the covering snapshot stays unread until the next view.
        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-1" },
                  "messages": [
                    { "id": "mid.log.later", "sender_fbid": 222, "timestamp_ms": 1800000009000, "text": "Reacted", "kind": "reaction-log", "is_from_viewer": false }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )
        assertEquals(1, store.unreadCount("thread-1"))

        store.markThreadReadIncludingActivity("thread-1", 0L)
        assertEquals(0, store.unreadCount("thread-1"))

        // The stored watermark never moves backwards.
        val watermark = store.conversationThread("thread-1").readWatermarkMs
        store.markThreadReadIncludingActivity("thread-1", 1_800_000_001_000)
        assertEquals(watermark, store.conversationThread("thread-1").readWatermarkMs)
    }

    /**
     * Needs a device: Room and the in-memory database only run under
     * instrumentation, so this case is unrun on the JVM (AGENTS.md).
     */
    @Test
    fun markActivityReadIfSettledClearsOnlyHiddenActivity() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-A" },
                  "messages": [
                    { "id": "mid.a.log", "sender_fbid": 222, "timestamp_ms": 1800000005000, "text": "Liked a message", "kind": "reaction-log", "is_from_viewer": false }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )
        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-B" },
                  "messages": [
                    { "id": "mid.b.visible", "sender_fbid": 222, "timestamp_ms": 1800000003000, "text": "hello", "kind": "text", "is_from_viewer": false },
                    { "id": "mid.b.log", "sender_fbid": 222, "timestamp_ms": 1800000005000, "text": "Liked a message", "kind": "reaction-log", "is_from_viewer": false }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        // Activity-only thread: nothing visible is pending, so the settled sweep clears it.
        assertEquals(1, store.unreadCount("thread-A"))
        store.markActivityReadIfSettled("thread-A")
        assertEquals(0, store.unreadCount("thread-A"))

        // A pending receipt for a visible message must not be jumped by the sweep.
        assertEquals(2, store.unreadCount("thread-B"))
        store.markActivityReadIfSettled("thread-B")
        assertEquals(2, store.unreadCount("thread-B"))

        // The accepted receipt's covering write clears both rows.
        store.markThreadReadIncludingActivity("thread-B", 1_800_000_003_000)
        assertEquals(0, store.unreadCount("thread-B"))
    }

    @Test
    fun tombstonedMessagesStayGoneAfterReingest() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        db.messages().tombstone("message-2", now)

        store.ingestThread(JSONObject(THREAD))

        val messages = store.observeThread("thread-1").first()
        assertEquals(1, messages.size)
        assertEquals("message-1", messages.single().message.id)
    }

    @Test
    fun completingAMediaSendKeepsTheLocalFile() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "outbox-media-${System.nanoTime()}.jpg")
        file.writeBytes(byteArrayOf(1, 2, 3))

        val localId = "local:media"
        db.messages().upsertMessage(
            MessageEntity(
                id = localId,
                localId = localId,
                threadId = "thread-1",
                timestampMs = now,
                kind = "image",
                isFromViewer = true,
                status = MessageStatus.PENDING,
                mediaCount = 1,
            ),
        )

        store.completeOutgoingMedia(
            localMessageId = localId,
            threadId = "thread-1",
            result = JSONObject("""{ "message_id": "mid.9", "timestamp_ms": 1700000009000 }"""),
            kind = "image",
            localPath = file.absolutePath,
            width = 800,
            height = 600,
            durationMs = 0,
        )

        val row = store.observeThread("thread-1").first().single()
        assertEquals("mid.9", row.message.id)
        assertEquals(MessageStatus.SENT, row.message.status)
        assertEquals("image", row.message.kind)
        assertEquals(file.absolutePath, row.attachments.single().localPath)
        assertTrue(row.attachments.single().url.startsWith("file:"))
        assertEquals("mid.9", store.conversationThread("thread-1").lastMessageId)
        file.delete()
        Unit
    }

    @Test
    fun unknownThreadPageCreatesAStubRow() = runBlocking {
        store.ingestOlderPage(JSONObject(OLDER_PAGE))

        val thread = store.conversationThread("thread-1")
        assertEquals("thread-1", thread.id)
        assertEquals(1, store.observeThread("thread-1").first().size)
    }

    @Test
    fun clearingTheStoreRemovesEverything() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.clear()

        assertEquals(0, store.observeInbox().first().size)
        assertNull(store.inboxSyncedAt())
    }

    @Test
    fun newerMailboxStubMarksTheThreadStale() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        assertEquals(now, store.conversationThread("thread-1").messagesSyncedAt)

        store.ingestMailbox(JSONObject(MAILBOX_NEWER))

        val thread = store.conversationThread("thread-1")
        assertEquals("message-3", thread.lastMessageId)
        assertEquals(0L, thread.messagesSyncedAt)
    }

    @Test
    fun unchangedMailboxKeepsTheThreadFresh() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        store.ingestMailbox(JSONObject(MAILBOX))

        assertEquals(now, store.conversationThread("thread-1").messagesSyncedAt)
    }

    @Test
    fun realtimeMessageUpdatesThePreviewWithoutTouchingThePage() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))

        store.ingestRealtimeMessage(
            "thread-1",
            RealtimeMessage(
                id = "message-3",
                offlineThreadingId = "otid-3",
                text = "brand new",
                senderName = "Test Participant",
                senderFbid = 222,
                isFromViewer = false,
                timestampMs = 1_700_000_003_000,
                kind = "text",
            ),
        )

        val messages = store.observeThread("thread-1").first()
        assertEquals(1, messages.size)
        assertEquals("message-3", messages.single().message.id)
        assertEquals("brand new", messages.single().message.text)

        val thread = store.conversationThread("thread-1")
        assertEquals("message-3", thread.lastMessageId)
        assertEquals("brand new", thread.lastMessageText)
        assertEquals(1_700_000_003_000L, thread.lastActivityMs)
        assertEquals(0L, thread.messagesSyncedAt)
    }

    @Test
    fun olderPageDoesNotOverwriteANewerRealtimePreview() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestRealtimeMessage(
            "thread-1",
            RealtimeMessage(
                id = "message-3",
                text = "brand new",
                senderName = "Test Participant",
                senderFbid = 222,
                isFromViewer = false,
                timestampMs = 1_700_000_003_000,
                kind = "text",
            ),
        )

        store.ingestThread(JSONObject(THREAD))

        val thread = store.conversationThread("thread-1")
        assertEquals("message-3", thread.lastMessageId)
        assertEquals("brand new", thread.lastMessageText)
        assertEquals(3, store.observeThread("thread-1").first().size)
    }

    @Test
    fun pageRefreshKeepsReplySnapshotFromAPendingSend() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        val localId = "local:reply"
        db.messages().upsertMessage(
            MessageEntity(
                id = localId,
                localId = localId,
                threadId = "thread-1",
                timestampMs = 1_700_000_004_000,
                kind = "text",
                text = "reply text",
                replyToId = "message-1",
                replyToText = "hello",
                replyToSender = "Test Participant",
                replyToKind = "text",
                otid = "otid-4",
                isFromViewer = true,
                status = MessageStatus.PENDING,
            ),
        )

        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-9",
                      "sender_fbid": 111,
                      "timestamp_ms": 1700000004000,
                      "kind": "text",
                      "text": "reply text",
                      "is_from_viewer": true,
                      "offline_threading_id": "otid-4"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val message = store.observeThread("thread-1").first().single().message
        assertEquals("message-9", message.id)
        assertEquals("message-1", message.replyToId)
        assertEquals("hello", message.replyToText)
        assertEquals("Test Participant", message.replyToSender)
    }

    @Test
    fun textCompletionAfterTheEchoKeepsTheReplySnapshot() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        val localId = "local:reply"
        db.messages().upsertMessage(
            MessageEntity(
                id = localId,
                localId = localId,
                threadId = "thread-1",
                timestampMs = 1_700_000_004_000,
                kind = "text",
                text = "reply text",
                replyToId = "message-1",
                replyToText = "hello",
                replyToSender = "Test Participant",
                replyToKind = "text",
                otid = "otid-4",
                isFromViewer = true,
                status = MessageStatus.PENDING,
            ),
        )

        // The realtime echo lands before the HTTP response and omits the quote.
        store.ingestRealtimeMessage(
            "thread-1",
            RealtimeMessage(
                id = "message-9",
                offlineThreadingId = "otid-4",
                text = "reply text",
                senderName = "Me",
                senderFbid = 111,
                isFromViewer = true,
                timestampMs = 1_700_000_004_000,
                kind = "text",
            ),
        )

        store.completeOutgoingText(
            localMessageId = localId,
            threadId = "thread-1",
            result = JSONObject(
                """{ "message_id": "message-9", "offline_threading_id": "otid-4", "timestamp_ms": 1700000004000 }""",
            ),
            fallbackText = "reply text",
        )

        val message = store.observeThread("thread-1").first().single().message
        assertEquals("message-9", message.id)
        assertEquals("message-1", message.replyToId)
        assertEquals("hello", message.replyToText)
        assertEquals("Test Participant", message.replyToSender)
    }

    @Test
    fun mediaCompletionAfterTheEchoKeepsTheReplySnapshot() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "outbox-media-reply-${System.nanoTime()}.jpg")
        file.writeBytes(byteArrayOf(1, 2, 3))
        try {
            val localId = "local:media-reply"
            db.messages().upsertMessage(
                MessageEntity(
                    id = localId,
                    localId = localId,
                    threadId = "thread-1",
                    timestampMs = 1_700_000_004_000,
                    kind = "image",
                    replyToId = "message-1",
                    replyToText = "hello",
                    replyToSender = "Test Participant",
                    replyToKind = "text",
                    otid = "otid-media-4",
                    isFromViewer = true,
                    status = MessageStatus.PENDING,
                    mediaCount = 1,
                ),
            )

            // The realtime echo lands before the HTTP response and omits the quote.
            store.ingestRealtimeMessage(
                "thread-1",
                RealtimeMessage(
                    id = "message-10",
                    offlineThreadingId = "otid-media-4",
                    text = "",
                    senderName = "Me",
                    senderFbid = 111,
                    isFromViewer = true,
                    timestampMs = 1_700_000_004_000,
                    kind = "image",
                ),
            )

            store.completeOutgoingMedia(
                localMessageId = localId,
                threadId = "thread-1",
                result = JSONObject(
                    """{ "message_id": "message-10", "offline_threading_id": "otid-media-4", "timestamp_ms": 1700000004000 }""",
                ),
                kind = "image",
                localPath = file.absolutePath,
                width = 800,
                height = 600,
                durationMs = 0,
            )

            val message = store.observeThread("thread-1").first().single().message
            assertEquals("message-10", message.id)
            assertEquals("message-1", message.replyToId)
            assertEquals("hello", message.replyToText)
            assertEquals("Test Participant", message.replyToSender)
        } finally {
            file.delete()
        }
    }

    @Test
    fun sentTextIsStoredImmediately() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))

        store.ingestSentText(
            "thread-1",
            JSONObject(
                """
                {
                  "message_id": "message-9",
                  "offline_threading_id": "otid-9",
                  "timestamp_ms": 1700000009000,
                  "text": "sent from the app"
                }
                """.trimIndent(),
            ),
            fallbackText = "sent from the app",
        )

        val message = store.observeThread("thread-1").first().single().message
        assertEquals("message-9", message.id)
        assertEquals("sent from the app", message.text)
        assertTrue(message.isFromViewer)
        assertEquals("otid-9", message.otid)
        assertEquals("sent from the app", store.conversationThread("thread-1").lastMessageText)
    }

    @Test
    fun editAndTombstoneUpdateThePreview() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        store.editMessageText("message-1", "edited hello", editedAtMs = 1_700_000_050_000L)
        val edited = store.observeThread("thread-1").first()[0].message
        assertEquals("edited hello", edited.text)
        assertEquals(1_700_000_050_000L, edited.editedAt)
        assertEquals(
            listOf(com.goldrift.instadm.data.MessageEditEntry("hello", 1_700_000_000_000L)),
            com.goldrift.instadm.data.parseEditHistoryJson(edited.editHistoryJson),
        )

        // Duplicate echo with the same text does not append a duplicate history entry.
        store.editMessageText("message-1", "edited hello", editedAtMs = 1_700_000_050_000L)
        assertEquals(
            listOf(com.goldrift.instadm.data.MessageEditEntry("hello", 1_700_000_000_000L)),
            com.goldrift.instadm.data.parseEditHistoryJson(
                store.observeThread("thread-1").first()[0].message.editHistoryJson,
            ),
        )

        store.tombstoneMessage("message-2")
        val messages = store.observeThread("thread-1").first()
        assertEquals(1, messages.size)
        assertEquals("message-1", messages.single().message.id)
        val thread = store.conversationThread("thread-1")
        assertEquals("message-1", thread.lastMessageId)
        assertEquals("edited hello", thread.lastMessageText)
    }

    @Test
    fun olderPageThatDoesNotAdvanceTheCursorStopsPaging() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-1",
                      "sender_fbid": 222,
                      "timestamp_ms": 1700000000000,
                      "kind": "text",
                      "text": "hello"
                    }
                  ],
                  "has_more_older": true,
                  "oldest_cursor": "older-cursor"
                }
                """.trimIndent(),
            ),
        )

        val thread = store.conversationThread("thread-1")
        assertFalse(thread.hasMoreOlder)
        assertEquals("older-cursor", thread.oldestCursor)
    }

    @Test
    fun overlappingOlderPageThatAdvancesTheCursorKeepsPaging() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-0",
                      "sender_fbid": 222,
                      "timestamp_ms": 1699999999000,
                      "kind": "text",
                      "text": "hello there"
                    }
                  ],
                  "has_more_older": true,
                  "oldest_cursor": "page-2-cursor"
                }
                """.trimIndent(),
            ),
        )
        // The next page overlaps the cached one and adds nothing, but its new
        // cursor proves the server walked further back.
        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-0",
                      "sender_fbid": 222,
                      "timestamp_ms": 1699999999000,
                      "kind": "text",
                      "text": "hello there"
                    }
                  ],
                  "has_more_older": true,
                  "oldest_cursor": "page-3-cursor"
                }
                """.trimIndent(),
            ),
        )

        val thread = store.conversationThread("thread-1")
        assertTrue(thread.hasMoreOlder)
        assertEquals("page-3-cursor", thread.oldestCursor)
    }

    @Test
    fun olderPageThatStoresMessagesKeepsPagingWhenTheServerEndsEarly() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        // Instagram can end a page early: the page still added messages and
        // named a new cursor, so older history remains behind it.
        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-0",
                      "sender_fbid": 222,
                      "timestamp_ms": 1699999999000,
                      "kind": "text",
                      "text": "hello there"
                    }
                  ],
                  "has_more_older": false,
                  "oldest_cursor": "page-2-cursor"
                }
                """.trimIndent(),
            ),
        )

        val thread = store.conversationThread("thread-1")
        assertTrue(thread.hasMoreOlder)
        assertEquals("page-2-cursor", thread.oldestCursor)
    }

    @Test
    fun emptyOlderPageEndsPagingAndKeepsTheLastCursor() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        val thread = store.conversationThread("thread-1")
        assertFalse(thread.hasMoreOlder)
        assertEquals("older-cursor", thread.oldestCursor)
    }

    @Test
    fun threadRefreshKeepsTheDeeperOlderCursor() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))
        store.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-0",
                      "sender_fbid": 222,
                      "timestamp_ms": 1699999999000,
                      "kind": "text",
                      "text": "hello there"
                    }
                  ],
                  "has_more_older": true,
                  "oldest_cursor": "page-2-cursor"
                }
                """.trimIndent(),
            ),
        )

        store.ingestThread(JSONObject(THREAD))

        val thread = store.conversationThread("thread-1")
        assertTrue(thread.hasMoreOlder)
        assertEquals("page-2-cursor", thread.oldestCursor)
        assertEquals(now, thread.messagesSyncedAt)
        assertEquals(3, store.observeThread("thread-1").first().size)
    }

    @Test
    fun olderPageBeyondTheRetentionCapStopsPaging() = runBlocking {
        val capped = ChatStore(db, retention = 2) { now }
        capped.ingestMailbox(JSONObject(MAILBOX))
        capped.ingestThread(JSONObject(THREAD))

        capped.ingestOlderPage(
            JSONObject(
                """
                {
                  "thread_id": "thread-1",
                  "messages": [
                    {
                      "id": "message-0",
                      "sender_fbid": 222,
                      "timestamp_ms": 1699999999000,
                      "kind": "text",
                      "text": "hello there"
                    }
                  ],
                  "has_more_older": true,
                  "oldest_cursor": "page-2-cursor"
                }
                """.trimIndent(),
            ),
        )

        val thread = capped.conversationThread("thread-1")
        assertEquals(2, capped.observeThread("thread-1").first().size)
        assertFalse(thread.hasMoreOlder)
        assertEquals("page-2-cursor", thread.oldestCursor)
    }

    @Test
    fun threadStoresViewOnceAttachmentWithoutAUrl() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(
            JSONObject(
                """
                {
                  "thread": {
                    "id": "thread-1",
                    "thread_fbid": "thread-1",
                    "thread_id": "long-thread-1",
                    "title": "Test Participant"
                  },
                  "messages": [
                    {
                      "id": "message-view-once",
                      "sender_fbid": 222,
                      "timestamp_ms": 1700000000000,
                      "kind": "image",
                      "media_count": 1,
                      "is_from_viewer": false,
                      "media": [
                        { "type": "image", "view_once": true, "view_mode": "viewed" }
                      ]
                    }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        val attachment = store.observeThread("thread-1").first().single().attachments.single()
        assertEquals("image", attachment.kind)
        assertTrue(attachment.viewOnce)
        assertEquals("viewed", attachment.viewMode)
        assertEquals("", attachment.url)
    }

    @Test
    fun setAttachmentWaveformPersistsExtractedWaveformAcrossCacheClear() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-1" },
                  "messages": [
                    {
                      "id": "voice-msg-1",
                      "sender_fbid": 222,
                      "timestamp_ms": 1700000001000,
                      "kind": "audio",
                      "media_count": 1,
                      "is_from_viewer": false,
                      "media": [
                        {
                          "type": "audio",
                          "attachment_fbid": "voice-attachment-1",
                          "url": "https://cdn.example.invalid/voice.m4a",
                          "duration_ms": 2500
                        }
                      ]
                    }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )
        store.markAttachmentReady("voice-msg-1", partIndex = 0, path = "/tmp/voice.m4a")
        store.setAttachmentWaveform("voice-msg-1", partIndex = 0, waveform = listOf(0.2f, 0.9f, 0.4f))
        assertTrue(store.setAttachmentTranscript("thread-1", "voice-msg-1", partIndex = 0, attachmentFbid = "voice-attachment-1", transcript = "See you at seven"))

        val saved = store.observeThread("thread-1").first()
            .first { it.message.id == "voice-msg-1" }
            .attachments
            .single()
        assertEquals(listOf(0.2f, 0.9f, 0.4f), parseWaveform(saved.waveform))
        assertEquals("See you at seven", saved.transcript)

        store.clearDownloadedMediaFiles()

        val afterClear = store.observeThread("thread-1").first()
            .first { it.message.id == "voice-msg-1" }
            .attachments
            .single()
        assertEquals("", afterClear.localPath)
        assertEquals(listOf(0.2f, 0.9f, 0.4f), parseWaveform(afterClear.waveform))
        assertEquals("See you at seven", afterClear.transcript)
    }

    @Test
    fun otidDeduplicationPreservesLocalVoiceWaveform() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))

        val realtimePendingId = "local:voice-rt"
        val realtimeOtid = "otid-voice-rt"
        db.messages().upsertMessage(
            MessageEntity(
                id = realtimePendingId,
                localId = realtimePendingId,
                threadId = "thread-1",
                timestampMs = now,
                kind = "audio",
                otid = realtimeOtid,
                isFromViewer = true,
                status = MessageStatus.PENDING,
                mediaCount = 1,
            ),
        )
        db.messages().upsertAttachments(
            listOf(
                AttachmentEntity(
                    messageId = realtimePendingId,
                    partIndex = 0,
                    kind = "audio",
                    url = "file:///tmp/rt.m4a",
                    durationMs = 1500,
                    localPath = "/tmp/rt.m4a",
                    waveform = "[0.15,0.85,0.45]",
                    downloadState = AttachmentEntity.DOWNLOAD_READY,
                ),
            ),
        )

        store.ingestRealtimeMessage(
            "thread-1",
            RealtimeMessage(
                id = "mid.voice.rt",
                offlineThreadingId = realtimeOtid,
                text = "",
                senderFbid = 111,
                senderName = "Me",
                isFromViewer = true,
                timestampMs = now + 500,
                kind = "audio",
                media = listOf(
                    MessageMedia(
                        type = "audio",
                        url = "https://cdn.example.invalid/rt.m4a",
                        durationMs = 1500,
                        partIndex = 0,
                        waveform = emptyList(),
                    ),
                ),
            ),
        )

        val rtAttachment = store.observeThread("thread-1").first()
            .first { it.message.id == "mid.voice.rt" }
            .attachments
            .single()
        assertEquals("/tmp/rt.m4a", rtAttachment.localPath)
        assertEquals(AttachmentEntity.DOWNLOAD_READY, rtAttachment.downloadState)
        assertEquals(listOf(0.15f, 0.85f, 0.45f), parseWaveform(rtAttachment.waveform))

        val pagePendingId = "local:voice-page"
        val pageOtid = "otid-voice-page"
        db.messages().upsertMessage(
            MessageEntity(
                id = pagePendingId,
                localId = pagePendingId,
                threadId = "thread-1",
                timestampMs = now + 1000,
                kind = "audio",
                otid = pageOtid,
                isFromViewer = true,
                status = MessageStatus.PENDING,
                mediaCount = 1,
            ),
        )
        db.messages().upsertAttachments(
            listOf(
                AttachmentEntity(
                    messageId = pagePendingId,
                    partIndex = 0,
                    kind = "audio",
                    url = "file:///tmp/page.m4a",
                    durationMs = 2000,
                    localPath = "/tmp/page.m4a",
                    waveform = "[0.3,0.7]",
                    downloadState = AttachmentEntity.DOWNLOAD_READY,
                ),
            ),
        )

        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-1" },
                  "messages": [
                    {
                      "id": "mid.voice.page",
                      "offline_threading_id": "$pageOtid",
                      "sender_fbid": 111,
                      "timestamp_ms": ${now + 1500},
                      "kind": "audio",
                      "media_count": 1,
                      "is_from_viewer": true,
                      "media": [
                        {
                          "type": "audio",
                          "url": "https://cdn.example.invalid/page.m4a",
                          "duration_ms": 2000
                        }
                      ]
                    }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        val pageAttachment = store.observeThread("thread-1").first()
            .first { it.message.id == "mid.voice.page" }
            .attachments
            .single()
        assertEquals("/tmp/page.m4a", pageAttachment.localPath)
        assertEquals(AttachmentEntity.DOWNLOAD_READY, pageAttachment.downloadState)
        assertEquals(listOf(0.3f, 0.7f), parseWaveform(pageAttachment.waveform))
    }

    @Test
    fun observeThreadWindowReturnsNewestVisibleRowsAndSkipsReactionLogs() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(
            JSONObject(
                """
                {
                  "protocol_version": "test",
                  "thread": { "id": "thread-1" },
                  "messages": [
                    { "id": "mid.1", "sender_fbid": 222, "timestamp_ms": 1000, "text": "one", "kind": "text", "is_from_viewer": false },
                    { "id": "mid.2", "sender_fbid": 222, "timestamp_ms": 2000, "text": "two", "kind": "text", "is_from_viewer": false },
                    { "id": "mid.log", "sender_fbid": 222, "timestamp_ms": 2500, "text": "Reacted", "kind": "reaction-log", "is_from_viewer": false },
                    { "id": "mid.3", "sender_fbid": 222, "timestamp_ms": 3000, "text": "three", "kind": "text", "is_from_viewer": false },
                    { "id": "mid.4", "sender_fbid": 222, "timestamp_ms": 4000, "text": "four", "kind": "text", "is_from_viewer": false }
                  ],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        val window = store.observeThreadWindow("thread-1", limit = 2).first()
        assertEquals(listOf("mid.4", "mid.3"), window.map { it.message.id })

        val wider = store.observeThreadWindow("thread-1", limit = 5).first()
        assertEquals(listOf("mid.4", "mid.3", "mid.2", "mid.1"), wider.map { it.message.id })
    }

    @Test
    fun groupAdminInfoSurvivesMailboxRefreshAndMembershipMutations() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(
            JSONObject(
                """
                {
                  "thread": {
                    "id": "group-1",
                    "is_group": true,
                    "title": "Design crew",
                    "participants": [
                      { "ig_id": "viewer-ig", "fbid": 111, "username": "me", "name": "Me", "is_viewer": true },
                      { "ig_id": "ig-maya", "fbid": 222, "username": "maya", "name": "Maya" },
                      { "ig_id": "ig-dev", "fbid": 333, "username": "dev", "name": "Dev" }
                    ]
                  },
                  "admin_user_ids": ["viewer-ig", "ig-maya"],
                  "viewer_is_admin": true,
                  "messages": [],
                  "has_more_older": false
                }
                """.trimIndent(),
            ),
        )

        var row = store.threadWithParticipants("group-1")!!
        assertTrue(row.thread.viewerIsAdmin)
        assertEquals(listOf("viewer-ig", "ig-maya"), com.goldrift.instadm.data.parseAdminUserIds(row.thread.adminUserIds))

        // Mailbox refresh omits admin_user_ids; stored admin permissions must survive.
        store.ingestMailbox(
            JSONObject(
                """
                {
                  "viewer": { "ig_id": "viewer-ig", "username": "me", "name": "Me", "fbid": 111 },
                  "threads": [
                    {
                      "id": "group-1",
                      "is_group": true,
                      "title": "Design crew",
                      "participants": [
                        { "ig_id": "viewer-ig", "fbid": 111, "username": "me", "name": "Me", "is_viewer": true },
                        { "ig_id": "ig-maya", "fbid": 222, "username": "maya", "name": "Maya" },
                        { "ig_id": "ig-dev", "fbid": 333, "username": "dev", "name": "Dev" }
                      ]
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        row = store.threadWithParticipants("group-1")!!
        assertTrue(row.thread.viewerIsAdmin)

        store.addParticipants(
            threadId = "group-1",
            participants = listOf(
                com.goldrift.instadm.data.db.ParticipantEntity(
                    threadId = "group-1",
                    igUserId = "ig-jo",
                    fbid = 444L,
                    username = "jo",
                    name = "Jo",
                ),
            ),
        )
        assertTrue(store.threadWithParticipants("group-1")!!.participants.any { it.igUserId == "ig-jo" })

        store.removeParticipant("group-1", userIgId = "ig-maya")
        row = store.threadWithParticipants("group-1")!!
        assertFalse(row.participants.any { it.igUserId == "ig-maya" })
        assertEquals(listOf("viewer-ig"), com.goldrift.instadm.data.parseAdminUserIds(row.thread.adminUserIds))

        store.updateAdminUserIds("group-1", listOf("ig-dev"))
        row = store.threadWithParticipants("group-1")!!
        assertFalse(row.thread.viewerIsAdmin)

        store.deleteThread("group-1")
        assertEquals(null, store.threadWithParticipants("group-1"))
    }

    @Test
    fun setReactionReplacesPriorViewerReactionAcrossDifferentFbids() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        store.ingestThread(JSONObject(THREAD))

        store.setReaction("message-1", senderFbid = 0L, emoji = "❤️", isFromViewer = true)
        store.setReaction("message-1", senderFbid = 222L, emoji = "👍", isFromViewer = false)
        store.setReaction("message-1", senderFbid = 111L, emoji = "😂", isFromViewer = true)

        val message = store.observeThread("thread-1").first().first { it.message.id == "message-1" }
        val viewerReactions = message.reactions.filter { it.isFromViewer }
        assertEquals(1, viewerReactions.size)
        assertEquals("😂", viewerReactions.single().emoji)
        assertEquals(111L, viewerReactions.single().senderFbid)
        assertEquals(1, message.reactions.count { !it.isFromViewer && it.emoji == "👍" })
    }

    private suspend fun ChatStore.conversationThread(threadId: String) =
        db.threads().thread(threadId) ?: error("missing thread $threadId")

    private companion object {
        /** [MAILBOX] with the server's marked-unread flag set on thread-1. */
        fun markedUnreadMailbox(): JSONObject {
            val mailbox = JSONObject(MAILBOX)
            mailbox.getJSONArray("threads").getJSONObject(0).put("marked_as_unread", true)
            return mailbox
        }

        val MAILBOX = """
            {
              "viewer": { "ig_id": "viewer-ig", "username": "me", "name": "Me", "fbid": 111, "avatar_url": "https://cdn.example.invalid/me.jpg" },
              "threads": [
                {
                  "id": "thread-1",
                  "thread_fbid": "thread-1",
                  "thread_id": "long-thread-1",
                  "thread_key": 222,
                  "is_group": false,
                  "title": "Test Participant",
                  "avatar_url": "https://cdn.example.invalid/other.jpg",
                  "participants": [
                    { "ig_id": "ig-other", "fbid": 222, "username": "other", "name": "Test Participant" }
                  ],
                  "last_activity_ms": 1700000000000,
                  "folder": "PRIMARY",
                  "system_folder": "INBOX",
                  "is_muted": false,
                  "is_pinned": false,
                  "marked_as_unread": false,
                  "last_message": {
                    "id": "message-1",
                    "sender_fbid": 222,
                    "sender_name": "Test Participant",
                    "is_from_viewer": false,
                    "timestamp_ms": 1700000000000,
                    "kind": "text",
                    "text": "see you soon",
                    "snippet": "Test Participant: see you soon"
                  }
                }
              ]
            }
        """.trimIndent()

        val THREAD = """
            {
              "protocol_version": "test",
              "thread": {
                "id": "thread-1",
                "thread_fbid": "thread-1",
                "thread_id": "long-thread-1",
                "title": "Test Participant",
                "participants": [
                  { "ig_id": "ig-me", "fbid": 111, "name": "Me", "is_viewer": true },
                  { "ig_id": "ig-other", "fbid": 222, "username": "other", "name": "Test Participant" }
                ],
                "last_activity_ms": 1700000000500
              },
              "messages": [
                {
                  "id": "message-1",
                  "sender_fbid": 222,
                  "sender_name": "Test Participant",
                  "timestamp_ms": 1700000000000,
                  "kind": "text",
                  "text": "hello",
                  "is_from_viewer": false
                },
                {
                  "id": "message-2",
                  "sender_fbid": 111,
                  "sender_name": "Me",
                  "timestamp_ms": 1700000000500,
                  "kind": "image",
                  "media_count": 1,
                  "is_from_viewer": true,
                  "offline_threading_id": "otid-2",
                  "media": [
                    {
                      "type": "image",
                      "attachment_fbid": "attachment-1",
                      "url": "https://cdn.example.invalid/image.jpg",
                      "preview_url": "https://cdn.example.invalid/image-preview.jpg",
                      "width": 800,
                      "height": 600
                    }
                  ]
                }
              ],
              "read_receipts": [
                { "participant_fbid": 111, "watermark_ms": 1700000002000, "from_viewer": true },
                { "participant_fbid": 222, "watermark_ms": 1700000000600 }
              ],
              "has_more_older": true,
              "oldest_cursor": "older-cursor"
            }
        """.trimIndent()

        val MAILBOX_NEWER = """
            {
              "viewer": { "ig_id": "viewer-ig", "username": "me", "name": "Me", "fbid": 111, "avatar_url": "https://cdn.example.invalid/me.jpg" },
              "threads": [
                {
                  "id": "thread-1",
                  "thread_fbid": "thread-1",
                  "thread_id": "long-thread-1",
                  "thread_key": 222,
                  "is_group": false,
                  "title": "Test Participant",
                  "participants": [
                    { "ig_id": "ig-other", "fbid": 222, "username": "other", "name": "Test Participant" }
                  ],
                  "last_activity_ms": 1700000003000,
                  "folder": "PRIMARY",
                  "system_folder": "INBOX",
                  "last_message": {
                    "id": "message-3",
                    "sender_fbid": 222,
                    "is_from_viewer": false,
                    "timestamp_ms": 1700000003000,
                    "kind": "text",
                    "text": "brand new"
                  }
                }
              ]
            }
        """.trimIndent()

        val OLDER_PAGE = """
            {
              "protocol_version": "test",
              "thread_id": "thread-1",
              "messages": [
                {
                  "id": "message-0",
                  "sender_fbid": 222,
                  "timestamp_ms": 1699999999000,
                  "kind": "text",
                  "text": "hello there",
                  "is_from_viewer": false
                }
              ],
              "has_more_older": false,
              "oldest_cursor": "end-cursor"
            }
        """.trimIndent()
    }
}
