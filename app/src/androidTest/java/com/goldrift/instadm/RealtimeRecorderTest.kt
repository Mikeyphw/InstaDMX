package com.goldrift.instadm

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.ChatStore
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeMessage
import com.goldrift.instadm.data.RealtimeRecorder
import com.goldrift.instadm.data.db.InstaDmDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RealtimeRecorderTest {
    private lateinit var db: InstaDmDatabase
    private lateinit var store: ChatStore
    private lateinit var scope: CoroutineScope
    private lateinit var recorder: RealtimeRecorder

    private val now = 1_800_000_000_000L
    private var mailboxRefreshes = 0

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, InstaDmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = ChatStore(db) { now }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        recorder = RealtimeRecorder(store, scope) { mailboxRefreshes++ }
        store.ingestMailbox(JSONObject(MAILBOX))
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    @Test
    fun newMessageIsStoredAndUpdatesThePreview() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-2", "new message", 1_700_000_005_000),
            ),
        )

        val messages = store.observeThread("thread-1").first()
        assertEquals(1, messages.size)
        assertEquals("new message", messages.single().message.text)
        val thread = db.threads().thread("thread-1")!!
        assertEquals("message-2", thread.lastMessageId)
        assertEquals("new message", thread.lastMessageText)
        assertEquals(1_700_000_005_000L, thread.lastActivityMs)
        assertEquals(0, mailboxRefreshes)
    }

    @Test
    fun resnapshotTriggersMailboxRefresh() = runBlocking {
        val refreshed = Channel<Unit>(Channel.CONFLATED)
        val resnapshotRecorder = RealtimeRecorder(store, scope) {
            mailboxRefreshes++
            refreshed.trySend(Unit)
        }

        resnapshotRecorder.apply(RealtimeEvent(type = "resnapshot"))

        withTimeout(2_000) { refreshed.receive() }
        assertEquals(1, mailboxRefreshes)
    }

    @Test
    fun threadNameAndImageDeltasUpdateTheStoredThread() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "thread.name",
                threadId = "thread-1",
                threadTitle = "Design crew",
            ),
        )
        recorder.apply(
            RealtimeEvent(
                type = "thread.image",
                threadId = "thread-1",
                threadImageUrl = "https://cdn.example.invalid/group.jpg",
            ),
        )

        val renamed = db.threads().thread("thread-1")!!
        assertEquals("Design crew", renamed.title)
        assertEquals("https://cdn.example.invalid/group.jpg", renamed.avatarUrl)

        recorder.apply(RealtimeEvent(type = "thread.image", threadId = "thread-1"))

        assertEquals("", db.threads().thread("thread-1")!!.avatarUrl)
    }

    @Test
    fun messageForAnUnknownThreadFetchesTheMailbox() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-9",
                message = incoming("message-9", "hello", 1_700_000_009_000),
            ),
        )

        assertEquals(1, mailboxRefreshes)
        assertEquals("hello", db.threads().thread("thread-9")!!.lastMessageText)
    }

    @Test
    fun editAndDeleteAreAppliedToTheStoredMessage() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-2", "original", 1_700_000_005_000),
            ),
        )
        recorder.apply(
            RealtimeEvent(
                type = "message.edit",
                threadId = "thread-1",
                timestampMs = 1_700_000_010_000,
                message = incoming("message-2", "edited", 1_700_000_005_000),
            ),
        )
        val stored = store.observeThread("thread-1").first().single().message
        assertEquals("edited", stored.text)
        assertEquals(1_700_000_010_000, stored.editedAt)
        assertEquals(
            listOf(com.goldrift.instadm.data.MessageEditEntry("original", 1_700_000_005_000)),
            com.goldrift.instadm.data.parseEditHistoryJson(stored.editHistoryJson),
        )

        recorder.apply(
            RealtimeEvent(
                type = "message.delete",
                threadId = "thread-1",
                message = incoming("message-2", "", 1_700_000_005_000),
            ),
        )

        assertTrue(store.observeThread("thread-1").first().isEmpty())
        val thread = db.threads().thread("thread-1")!!
        assertEquals("", thread.lastMessageId)
        assertEquals("", thread.lastMessageText)
    }

    @Test
    fun reactionsAreStoredAndRemoved() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-2", "react to me", 1_700_000_005_000),
            ),
        )

        recorder.apply(
            RealtimeEvent(
                type = "reaction.add",
                threadId = "thread-1",
                message = incoming("message-2", "react to me", 1_700_000_005_000),
                reaction = "🔥",
                participantFbid = 222,
            ),
        )
        var reactions = store.observeThread("thread-1").first().single().reactions
        assertEquals(1, reactions.size)
        assertEquals("🔥", reactions.single().emoji)

        recorder.apply(
            RealtimeEvent(
                type = "reaction.remove",
                threadId = "thread-1",
                message = incoming("message-2", "react to me", 1_700_000_005_000),
                reaction = "🔥",
                participantFbid = 222,
            ),
        )
        reactions = store.observeThread("thread-1").first().single().reactions
        assertTrue(reactions.isEmpty())
    }

    @Test
    fun readReceiptsUpdateTheThreadAndMessages() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-2", "mine", 1_700_000_005_000, fromViewer = true),
            ),
        )

        recorder.apply(
            RealtimeEvent(
                type = "read.receipt",
                threadId = "thread-1",
                timestampMs = 1_700_000_005_000,
                fromViewer = false,
            ),
        )
        assertTrue(store.observeThread("thread-1").first().single().message.seen)

        recorder.apply(
            RealtimeEvent(
                type = "read.receipt",
                threadId = "thread-1",
                timestampMs = 1_700_000_006_000,
                fromViewer = true,
            ),
        )
        val thread = db.threads().thread("thread-1")!!
        assertEquals(1_700_000_006_000L, thread.readWatermarkMs)
        assertFalse(thread.markedUnread)
    }

    @Test
    fun markReadFromAnotherClientClearsTheUnreadBadgeAndKeepsNewerMessagesUnread() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-2", "read elsewhere", 1_700_000_005_000),
            ),
        )
        assertEquals(1, store.unreadCount("thread-1"))

        recorder.apply(
            RealtimeEvent(
                type = "mark.read",
                threadId = "thread-1",
                timestampMs = 1_700_000_005_000,
            ),
        )

        assertEquals(0, store.unreadCount("thread-1"))
        assertEquals(1_700_000_005_000L, db.threads().thread("thread-1")!!.readWatermarkMs)

        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-3", "newer", 1_700_000_006_000),
            ),
        )
        assertEquals(1, store.unreadCount("thread-1"))

        // An older delta must not clear a message newer than its watermark.
        recorder.apply(
            RealtimeEvent(
                type = "mark.read",
                threadId = "thread-1",
                timestampMs = 1_700_000_005_000,
            ),
        )
        assertEquals(1, store.unreadCount("thread-1"))
        assertEquals(1_700_000_005_000L, db.threads().thread("thread-1")!!.readWatermarkMs)
    }

    @Test
    fun markReadFromAnotherClientClearsMarkedUnread() = runBlocking {
        val mailbox = JSONObject(MAILBOX)
        mailbox.getJSONArray("threads").getJSONObject(0).put("marked_as_unread", true)
        store.ingestMailbox(mailbox)
        assertTrue(db.threads().thread("thread-1")!!.markedUnread)

        recorder.apply(
            RealtimeEvent(
                type = "mark.read",
                threadId = "thread-1",
                timestampMs = 1_700_000_005_000,
            ),
        )

        val thread = db.threads().thread("thread-1")!!
        assertFalse(thread.markedUnread)
        assertEquals(1_700_000_005_000L, thread.readWatermarkMs)
    }

    @Test
    fun incomingReactionFetchesTheActivityLogAndNotifies() = runBlocking {
        val notified = Channel<RealtimeEvent>(Channel.UNLIMITED)
        recorder = RealtimeRecorder(
            chatStore = store,
            scope = scope,
            onIncomingMessage = { notified.trySend(it) },
            syncThread = { threadId -> store.ingestThread(JSONObject(threadWithLog(threadId))) },
        ) { mailboxRefreshes++ }
        // A reaction row references the target message, so it must exist first.
        store.ingestRealtimeMessage(
            "thread-1",
            incoming("mid.target", "like me", 1_700_000_005_000, fromViewer = true),
        )

        recorder.apply(
            RealtimeEvent(
                type = "reaction.add",
                threadId = "thread-1",
                message = incoming("mid.target", "like me", 1_700_000_005_000),
                reaction = "❤",
                participantFbid = 222,
                timestampMs = 1_700_000_020_000,
            ),
        )

        val event = withTimeout(5_000) { notified.receive() }
        assertEquals("message.admin", event.type)
        assertEquals("mid.log", event.message?.id)
        assertEquals("reaction-log", event.message?.kind)
        assertEquals("Liked a message", event.message?.text)
        assertEquals(222L, event.message?.senderFbid)

        val thread = db.threads().thread("thread-1")!!
        assertEquals("Liked a message", thread.lastMessageText)
        assertEquals("reaction-log", thread.lastMessageKind)
        assertEquals("mid.log", thread.lastMessageId)
    }

    @Test
    fun viewerReactionDoesNotFetchOrNotify() = runBlocking {
        var fetches = 0
        val notified = Channel<RealtimeEvent>(Channel.UNLIMITED)
        recorder = RealtimeRecorder(
            chatStore = store,
            scope = scope,
            onIncomingMessage = { notified.trySend(it) },
            syncThread = { fetches++ },
        ) { mailboxRefreshes++ }
        store.ingestRealtimeMessage(
            "thread-1",
            incoming("mid.target", "like me", 1_700_000_005_000, fromViewer = true),
        )

        recorder.apply(
            RealtimeEvent(
                type = "reaction.add",
                threadId = "thread-1",
                message = incoming("mid.target", "like me", 1_700_000_005_000),
                reaction = "❤",
                participantFbid = 111,
                fromViewer = true,
                timestampMs = 1_700_000_020_000,
            ),
        )

        assertEquals(0, fetches)
        assertNull(notified.tryReceive().getOrNull())
    }

    @Test
    fun degradedAIMessageFetchesFullThreadAndNotifiesWithFullText() = runBlocking {
        val notified = Channel<RealtimeEvent>(Channel.UNLIMITED)
        recorder = RealtimeRecorder(
            chatStore = store,
            scope = scope,
            onIncomingMessage = { notified.trySend(it) },
            syncThread = { threadId -> store.ingestThread(JSONObject(threadWithFullAI(threadId))) },
        ) { mailboxRefreshes++ }

        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = RealtimeMessage(
                    id = "mid.ai-1",
                    offlineThreadingId = "otid-ai-1",
                    text = "Short",
                    senderName = "Meta AI",
                    senderFbid = 222,
                    isFromViewer = false,
                    timestampMs = 1_700_000_005_001,
                    kind = "ai",
                    needsSync = true,
                ),
            ),
        )

        val event = withTimeout(5_000) { notified.receive() }
        assertEquals("mid.ai-1", event.message?.id)
        assertEquals("Full Meta AI response text.", event.message?.text)
        assertFalse(event.message!!.needsSync)
        assertEquals(
            "Full Meta AI response text.",
            store.observeThread("thread-1").first().single().message.text,
        )
    }

    @Test
    fun membershipAndAdminRealtimeEventsUpdateParticipantsAndThread() = runBlocking {
        store.ingestMailbox(JSONObject(MAILBOX))
        val recorder = RealtimeRecorder(store, scope) { mailboxRefreshes++ }

        recorder.apply(
            RealtimeEvent(
                type = "member.join",
                threadId = "thread-1",
                participants = listOf(
                    com.goldrift.instadm.data.RealtimeParticipant(
                        igId = "ig-jo",
                        fbid = 444L,
                        username = "jo",
                        name = "Jo",
                    ),
                ),
            ),
        )
        assertTrue(store.threadWithParticipants("thread-1")!!.participants.any { it.igUserId == "ig-jo" })

        recorder.apply(
            RealtimeEvent(
                type = "admin.change",
                threadId = "thread-1",
                adminUserIds = listOf("viewer-ig"),
            ),
        )
        assertTrue(store.threadWithParticipants("thread-1")!!.thread.viewerIsAdmin)

        recorder.apply(
            RealtimeEvent(
                type = "member.leave",
                threadId = "thread-1",
                participantFbid = 444L,
                fromViewer = false,
            ),
        )
        assertFalse(store.threadWithParticipants("thread-1")!!.participants.any { it.igUserId == "ig-jo" })

        recorder.apply(
            RealtimeEvent(
                type = "member.leave",
                threadId = "thread-1",
                participantFbid = 111L,
                fromViewer = true,
            ),
        )
        assertEquals(null, store.threadWithParticipants("thread-1"))
    }

    @Test
    fun threadDeleteDeltaRemovesStoredThread() = runBlocking {
        recorder.apply(
            RealtimeEvent(
                type = "message.new",
                threadId = "thread-1",
                message = incoming("message-2", "before delete", 1_700_000_005_000),
            ),
        )
        assertTrue(store.threadExists("thread-1"))

        recorder.apply(
            RealtimeEvent(
                type = "thread.delete",
                threadId = "thread-1",
                seqId = 401L,
            ),
        )

        assertFalse(store.threadExists("thread-1"))
        assertNull(db.threads().thread("thread-1"))
        assertTrue(store.observeThread("thread-1").first().isEmpty())
    }

    @Test
    fun threadFolderDeltaMovesThreadBetweenFolders() = runBlocking {
        val pendingPayload = JSONObject(
            """
            {
              "folder": "PENDING",
              "threads": [
                {
                  "id": "req-1",
                  "thread_fbid": "req-1",
                  "thread_id": "long-req-1",
                  "thread_key": 333,
                  "title": "Hana Sato",
                  "participants": [
                    { "ig_id": "ig-hana", "fbid": 333, "name": "Hana Sato" }
                  ],
                  "last_activity_ms": 1700000010000
                }
              ]
            }
            """.trimIndent(),
        )
        store.ingestFolder(pendingPayload, "PENDING")

        assertEquals(listOf("req-1"), store.observeFolder("PENDING").first().map { it.thread.id })
        assertTrue(store.observeInbox().first().none { it.thread.id == "req-1" })

        recorder.apply(
            RealtimeEvent(
                type = "thread.folder",
                threadId = "req-1",
                folder = "INBOX",
                igInboxFolder = "PRIMARY",
            ),
        )

        assertTrue(store.observeFolder("PENDING").first().isEmpty())
        assertTrue(store.observeInbox().first().any { it.thread.id == "req-1" })
        val moved = db.threads().thread("req-1")!!
        assertEquals("INBOX", moved.systemFolder)
        assertEquals("PRIMARY", moved.folder)
    }

    private fun incoming(
        id: String,
        text: String,
        timestampMs: Long,
        fromViewer: Boolean = false,
    ) = RealtimeMessage(
        id = id,
        offlineThreadingId = "otid-$id",
        text = text,
        senderName = if (fromViewer) "Me" else "Test Participant",
        senderFbid = if (fromViewer) 111 else 222,
        isFromViewer = fromViewer,
        timestampMs = timestampMs,
        kind = "text",
    )

    private companion object {
        fun threadWithFullAI(threadId: String): String = """
            {
              "thread": {
                "id": "$threadId",
                "thread_id": "long-thread-1",
                "thread_fbid": "thread-1",
                "title": "Meta AI"
              },
              "messages": [
                {
                  "id": "mid.ai-1",
                  "sender_fbid": 222,
                  "sender_name": "Meta AI",
                  "is_from_viewer": false,
                  "timestamp_ms": 1700000005001,
                  "kind": "ai",
                  "text": "Full Meta AI response text."
                }
              ],
              "oldest_cursor": "cursor-1",
              "has_more_older": false
            }
        """.trimIndent()

        /** Newest page for thread-1 whose last entry is the reaction activity log. */
        fun threadWithLog(threadId: String): String = """
            {
              "thread": {
                "id": "$threadId",
                "thread_id": "long-thread-1",
                "thread_fbid": "thread-1",
                "title": "Test Participant"
              },
              "messages": [
                {
                  "id": "mid.target",
                  "sender_fbid": 111,
                  "sender_name": "Me",
                  "is_from_viewer": true,
                  "timestamp_ms": 1700000005000,
                  "kind": "text",
                  "text": "like me"
                },
                {
                  "id": "mid.log",
                  "sender_fbid": 222,
                  "sender_name": "Test Participant",
                  "is_from_viewer": false,
                  "timestamp_ms": 1700000020000,
                  "kind": "reaction-log",
                  "text": "Liked a message"
                }
              ],
              "oldest_cursor": "cursor-1",
              "has_more_older": false
            }
        """.trimIndent()

        val MAILBOX = """
            {
              "viewer": { "ig_id": "viewer-ig", "username": "me", "name": "Me", "fbid": 111 },
              "threads": [
                {
                  "id": "thread-1",
                  "thread_fbid": "thread-1",
                  "thread_id": "long-thread-1",
                  "thread_key": 222,
                  "title": "Test Participant",
                  "participants": [
                    { "ig_id": "ig-other", "fbid": 222, "name": "Test Participant" }
                  ],
                  "last_activity_ms": 1700000000000,
                  "folder": "PRIMARY",
                  "system_folder": "INBOX"
                }
              ]
            }
        """.trimIndent()
    }
}
