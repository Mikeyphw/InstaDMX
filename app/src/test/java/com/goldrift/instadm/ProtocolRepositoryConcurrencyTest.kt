package com.goldrift.instadm

import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.ProtocolBackend
import com.goldrift.instadm.data.ProtocolRepository
import com.goldrift.instadm.data.SessionBacking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProtocolRepositoryConcurrencyTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun setUserBlockedDelegatesToProtocolBackend() = runBlocking {
        val repo = ProtocolRepository(
            FakeSessionBacking(tempFolder.newFolder("blocked-media"), cookies = """{"sessionid":"s"}"""),
        ) {
            FakeProtocolBackend(
                onBlockUser = { igId, blocked ->
                    JSONObject().put("ig_id", igId).put("blocked", blocked)
                },
            )
        }

        val result = repo.setUserBlocked("17841400000000001", true)

        assertEquals("17841400000000001", result.getString("ig_id"))
        assertTrue(result.getBoolean("blocked"))
    }

    @Test
    fun cachedMediaReturnsWithoutCreatingClientOrBlockingOnRpc() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val cached = File(cacheDir, "media_80ba238595e98ee24e5888e0e8d066916b3e8abbbadcfa3f534d2fba6899d4cb.jpg").apply { writeText("cached-image") }
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"s"}""")
        val created = AtomicInteger(0)
        val repo = ProtocolRepository(session) {
            created.incrementAndGet()
            FakeProtocolBackend()
        }

        val result = repo.downloadMedia(
            threadId = "t1",
            messageId = "m1",
            media = MessageMedia(partIndex = 0, type = "image", url = ""),
        )

        assertEquals(cached.absolutePath, result.absolutePath)
        assertEquals(0, created.get())
    }

    @Test
    fun interactiveRpcDoesNotBlockBehindInFlightMediaUpload() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"s"}""")
        val uploadEntered = CountDownLatch(1)
        val releaseUpload = CountDownLatch(1)
        val repo = ProtocolRepository(session) {
            FakeProtocolBackend(
                onSendMedia = {
                    uploadEntered.countDown()
                    assertTrue("upload timed out", releaseUpload.await(5, TimeUnit.SECONDS))
                    JSONObject("""{"message_id":"mid.media"}""")
                },
                onSendText = {
                    JSONObject("""{"message_id":"mid.text"}""")
                },
            )
        }

        val upload = async {
            repo.sendMedia("t1", "/tmp/video.mp4", "video.mp4", "video/mp4", otid = "1")
        }
        assertTrue("upload did not start", uploadEntered.await(5, TimeUnit.SECONDS))

        val textResult = repo.sendText("t1", "hello", replyTo = "", otid = "2")
        assertEquals("mid.text", textResult.getString("message_id"))

        releaseUpload.countDown()
        assertEquals("mid.media", upload.await().getString("message_id"))
    }

    @Test
    fun interactiveRpcAndParallelDownloadsRunConcurrently() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"s"}""")
        val twoDownloadsRunning = CountDownLatch(2)
        val releaseDownloads = CountDownLatch(1)
        val repo = ProtocolRepository(session) {
            FakeProtocolBackend(
                onDownloadMedia = { destPath ->
                    twoDownloadsRunning.countDown()
                    assertTrue(
                        "downloads did not overlap",
                        twoDownloadsRunning.await(5, TimeUnit.SECONDS),
                    )
                    assertTrue("downloads timed out", releaseDownloads.await(5, TimeUnit.SECONDS))
                    File(destPath).writeText("payload")
                    JSONObject("""{"mime_type":"audio/mp4","size_bytes":7}""")
                },
                onSendText = {
                    JSONObject("""{"message_id":"mid.fast"}""")
                },
            )
        }

        val dl1 = async {
            repo.downloadMedia("t1", "m1", MessageMedia(partIndex = 0, type = "audio", url = ""))
        }
        val dl2 = async {
            repo.downloadMedia("t1", "m2", MessageMedia(partIndex = 0, type = "audio", url = ""))
        }
        assertTrue(
            "two downloads were serialized",
            twoDownloadsRunning.await(5, TimeUnit.SECONDS),
        )

        val textResult = repo.sendText("t1", "unblocked", replyTo = "", otid = "3")
        assertEquals("mid.fast", textResult.getString("message_id"))

        releaseDownloads.countDown()
        assertEquals("media_80ba238595e98ee24e5888e0e8d066916b3e8abbbadcfa3f534d2fba6899d4cb.m4a", dl1.await().name)
        assertEquals("media_47407ad2b81f4fab27797c59272512a656c52cc86b525f01069d06054920a4cd.m4a", dl2.await().name)
    }

    @Test
    fun concurrentDownloadsForSameMediaDeduplicateToOneTransfer() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"s"}""")
        val downloadCalls = AtomicInteger(0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = ProtocolRepository(session) {
            FakeProtocolBackend(
                onDownloadMedia = { destPath ->
                    downloadCalls.incrementAndGet()
                    started.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                    File(destPath).writeText("same-voice")
                    JSONObject("""{"mime_type":"audio/mp4","size_bytes":10}""")
                },
            )
        }

        val first = async {
            repo.downloadMedia("t1", "m1", MessageMedia(partIndex = 0, type = "audio", url = ""))
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val second = async {
            repo.downloadMedia("t1", "m1", MessageMedia(partIndex = 0, type = "audio", url = ""))
        }
        release.countDown()

        val f1 = first.await()
        val f2 = second.await()
        assertEquals(f1.absolutePath, f2.absolutePath)
        assertEquals(1, downloadCalls.get())
    }

    @Test
    fun signOutPreventsInFlightRpcFromPersistingRotatedCookies() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"old"}""")
        val rpcEntered = CountDownLatch(1)
        val releaseRpc = CountDownLatch(1)
        val repo = ProtocolRepository(session) {
            FakeProtocolBackend(
                exportedCookies = """{"sessionid":"rotated"}""",
                onSendText = {
                    rpcEntered.countDown()
                    assertTrue(releaseRpc.await(5, TimeUnit.SECONDS))
                    JSONObject("""{"message_id":"mid.1"}""")
                },
            )
        }

        val inFlight = async { repo.sendText("t1", "hi", replyTo = "", otid = "1") }
        assertTrue(rpcEntered.await(5, TimeUnit.SECONDS))

        repo.signOut()
        releaseRpc.countDown()
        inFlight.await()

        assertEquals(null, session.readCookies())
    }

    @Test
    fun sendMediaForwardsReplyToToBackend() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"s"}""")
        var receivedReplyTo: String? = null
        val repo = ProtocolRepository(session) {
            FakeProtocolBackend(
                onSendMedia = { replyTo ->
                    receivedReplyTo = replyTo
                    JSONObject("""{"message_id":"mid.media"}""")
                },
            )
        }

        val result = repo.sendMedia(
            threadId = "t1",
            filePath = "/tmp/photo.jpg",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            replyTo = "mid.orig",
            otid = "1",
        )

        assertEquals("mid.media", result.getString("message_id"))
        assertEquals("mid.orig", receivedReplyTo)
    }

    @Test
    fun groupManagementCallsForwardTheirArgumentsToTheBackend() = runBlocking(Dispatchers.Default) {
        val cacheDir = tempFolder.newFolder("media")
        val session = FakeSessionBacking(cacheDir, cookies = """{"sessionid":"s"}""")
        val calls = mutableListOf<String>()
        val repo = ProtocolRepository(session) {
            FakeProtocolBackend(
                onCreateGroup = { recipientFbids, title, otid ->
                    calls += "create|${recipientFbids.joinToString(",")}|$title|$otid"
                    JSONObject("""{"thread_id":"g1"}""")
                },
                onEditGroupTitle = { threadId, title ->
                    calls += "title|$threadId|$title"
                    JSONObject()
                },
                onEditGroupAvatar = { threadId, avatar ->
                    calls += "avatar|$threadId|${avatar.size}"
                    JSONObject()
                },
                onRemoveGroupAvatar = { threadId ->
                    calls += "avatar-remove|$threadId"
                    JSONObject()
                },
                onAddAdmins = { threadId, igIds ->
                    calls += "admins-add|$threadId|${igIds.joinToString(",")}"
                    JSONObject()
                },
                onRemoveAdmins = { threadId, igIds ->
                    calls += "admins-remove|$threadId|${igIds.joinToString(",")}"
                    JSONObject()
                },
            )
        }

        val created = repo.createGroup(
            recipientFbids = listOf("111", "222"),
            title = "Design crew",
            otid = "otel-1",
        )
        assertEquals("g1", created.getString("thread_id"))
        repo.editGroupTitle("g1", "Design guild")
        repo.editGroupAvatar("g1", byteArrayOf(7, 8, 9))
        repo.removeGroupAvatar("g1")
        repo.addAdmins("g1", listOf("ig-maya"))
        repo.removeAdmins("g1", listOf("ig-dev"))

        assertEquals(
            listOf(
                "create|111,222|Design crew|otel-1",
                "title|g1|Design guild",
                "avatar|g1|3",
                "avatar-remove|g1",
                "admins-add|g1|ig-maya",
                "admins-remove|g1|ig-dev",
            ),
            calls,
        )
    }

    @Test
    fun downloadSharedMediaForwardsTargetUrlAndSeparatesCarouselSlides() = runBlocking {
        val cacheDir = tempFolder.newFolder("shared-cache")
        val seenUrls = mutableListOf<String>()
        val backend = FakeProtocolBackend(
            onDownloadSharedMedia = { _, _, targetUrl, destPath ->
                seenUrls += targetUrl
                val bytes = targetUrl.toByteArray()
                File(destPath).writeBytes(bytes)
                JSONObject().put("mime_type", "image/jpeg").put("size_bytes", bytes.size)
            },
        )
        val repo = ProtocolRepository(
            sessionStore = FakeSessionBacking(cacheDir, """{"sessionid":"ok"}"""),
            clientFactory = { backend },
        )

        val slide1 = MessageMedia(
            type = "post",
            url = "",
            targetId = "987654321",
            shortcode = "POST123",
            targetUrl = "https://www.instagram.com/p/POST123/?carousel_share_child_media_id=111",
        )
        val slide2 = MessageMedia(
            type = "post",
            url = "",
            targetId = "987654321",
            shortcode = "POST123",
            targetUrl = "https://www.instagram.com/p/POST123/?carousel_share_child_media_id=222",
        )

        val file1 = repo.downloadMedia("t1", "m1", slide1)
        val file2 = repo.downloadMedia("t1", "m1", slide2)

        assertTrue(file1 != file2)
        assertEquals(file1, repo.downloadMedia("t1", "m1", slide1))
        assertEquals(file2, repo.downloadMedia("t1", "m1", slide2))
        assertEquals(listOf(slide1.targetUrl, slide2.targetUrl), seenUrls)
        assertEquals(slide1.targetUrl, file1.readText())
        assertEquals(slide2.targetUrl, file2.readText())
        assertEquals("jpg", file1.extension)
        assertEquals("jpg", file2.extension)
    }

    private class FakeSessionBacking(
        override val mediaCacheDir: File,
        private var cookies: String? = null,
    ) : SessionBacking {
        override val cookieLocation: String = "/fake/cookies.json"

        @Synchronized
        override fun readCookies(): String? = cookies

        @Synchronized
        override fun saveCookies(cookiesJson: String) {
            cookies = cookiesJson
        }

        @Synchronized
        override fun clearCookies() {
            cookies = null
        }
    }

    private class FakeProtocolBackend(
        private val exportedCookies: String = "",
        private val onSendText: () -> JSONObject = { JSONObject() },
        private val onSendMedia: (replyTo: String) -> JSONObject = { JSONObject() },
        private val onDownloadMedia: (destPath: String) -> JSONObject = { JSONObject() },
        private val onDownloadSharedMedia: (
            mediaId: String,
            shortcode: String,
            targetUrl: String,
            destPath: String,
        ) -> JSONObject = { _, _, _, destPath -> onDownloadMedia(destPath) },
        private val onCreateGroup: (List<String>, String, String) -> JSONObject =
            { _, _, _ -> JSONObject() },
        private val onEditGroupTitle: (String, String) -> JSONObject = { _, _ -> JSONObject() },
        private val onEditGroupAvatar: (String, ByteArray) -> JSONObject = { _, _ -> JSONObject() },
        private val onRemoveGroupAvatar: (String) -> JSONObject = { JSONObject() },
        private val onAddAdmins: (String, List<String>) -> JSONObject = { _, _ -> JSONObject() },
        private val onRemoveAdmins: (String, List<String>) -> JSONObject = { _, _ -> JSONObject() },
        private val onBlockUser: (String, Boolean) -> JSONObject =
            { igId, blocked -> JSONObject().put("ig_id", igId).put("blocked", blocked) },
    ) : ProtocolBackend {
        override fun exportCookiesJson(): String = exportedCookies
        override fun mailbox(limit: Int): JSONObject = JSONObject()
        override fun mailboxPage(cursor: String, limit: Int): JSONObject = JSONObject()
        override fun folderPage(folder: String, cursor: String, limit: Int): JSONObject = JSONObject()
        override fun thread(threadId: String, limit: Int, afterCursor: String): JSONObject = JSONObject()
        override fun searchUsers(query: String): JSONObject = JSONObject()
        override fun profile(igid: String): JSONObject = JSONObject()
        override fun notesTray(): JSONObject = JSONObject()
        override fun createNote(text: String): JSONObject = JSONObject()
        override fun deleteNote(trayItemId: String): JSONObject = JSONObject()
        override fun replyNote(trayItemId: String, otherUserIGID: String, text: String): JSONObject =
            JSONObject()
        override fun transcribeAudio(attachmentFbid: String): JSONObject = JSONObject()
        override fun sendNewDM(recipientFbid: String, text: String, otid: String): JSONObject = JSONObject()
        override fun sendText(
            threadId: String,
            text: String,
            replyTo: String,
            otid: String,
            mentionsJson: String,
            forwardedFromThreadId: String,
            forwardedFromOwn: Boolean,
        ): JSONObject = onSendText()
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
        ): JSONObject = onSendMedia(replyTo)
        override fun markRead(
            threadId: String,
            messageId: String,
            longThreadId: String,
            timestampMs: Long,
        ): JSONObject = JSONObject()
        override fun react(threadId: String, messageId: String, emoji: String, remove: Boolean): JSONObject =
            JSONObject()
        override fun edit(threadId: String, messageId: String, text: String): JSONObject = JSONObject()
        override fun unsend(threadId: String, messageId: String): JSONObject = JSONObject()
        override fun pinMessage(threadId: String, messageId: String, replaceOldest: Boolean): JSONObject = JSONObject()
        override fun unpinMessage(threadId: String, messageId: String): JSONObject = JSONObject()
        override fun addMembers(threadId: String, userIgIds: List<String>): JSONObject = JSONObject()
        override fun removeMember(threadId: String, userIgId: String): JSONObject = JSONObject()
        override fun leaveGroup(threadId: String): JSONObject = JSONObject()
        override fun createGroup(recipientFbids: List<String>, title: String, otid: String): JSONObject =
            onCreateGroup(recipientFbids, title, otid)
        override fun editGroupTitle(threadId: String, title: String): JSONObject =
            onEditGroupTitle(threadId, title)
        override fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject =
            onEditGroupAvatar(threadId, avatar)
        override fun removeGroupAvatar(threadId: String): JSONObject = onRemoveGroupAvatar(threadId)
        override fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject =
            onAddAdmins(threadId, userIgIds)
        override fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject =
            onRemoveAdmins(threadId, userIgIds)
        override fun mute(threadId: String, muteSeconds: Int): JSONObject =
            JSONObject().put("thread_id", threadId).put("is_muted", muteSeconds != 0)
        override fun pin(threadId: String, pinned: Boolean): JSONObject =
            JSONObject().put("thread_id", threadId).put("pinned", pinned)
        override fun blockUser(igId: String, blocked: Boolean): JSONObject = onBlockUser(igId, blocked)
        override fun deleteThread(threadId: String, markAsSpam: Boolean): JSONObject =
            JSONObject().put("thread_id", threadId).put("mark_as_spam", markAsSpam)
        override fun acceptMessageRequest(threadId: String): JSONObject =
            JSONObject().put("thread_id", threadId).put("system_folder", "INBOX")
        override fun downloadMedia(
            threadId: String,
            messageId: String,
            part: Int,
            destPath: String,
        ): JSONObject = onDownloadMedia(destPath)
        override fun downloadSharedMedia(
            mediaId: String,
            shortcode: String,
            targetUrl: String,
            destPath: String,
        ): JSONObject = onDownloadSharedMedia(mediaId, shortcode, targetUrl, destPath)
        override fun close() = Unit
    }
}
