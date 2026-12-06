package com.goldrift.instadm.demo

import android.content.Context
import com.goldrift.instadm.data.ChatStore
import io.github.mikeyphw.instadmx.media.DownloadMediaCache
import com.goldrift.instadm.data.MEDIA_CACHE_MAX_BYTES
import io.github.mikeyphw.instadmx.media.mediaCacheKey
import io.github.mikeyphw.instadmx.media.newMediaStagingFile
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.ProtocolApi
import com.goldrift.instadm.data.RealtimeBus
import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.RealtimeMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline stand-in for the Go protocol. Reads come from [DemoSeeder]; writes
 * are accepted and applied by the Room/outbox code paths exactly like a real
 * response would be.
 */
internal class DemoProtocol(
    private val context: Context,
    private val chatStore: ChatStore,
    private val seeder: DemoSeeder,
    private val scope: CoroutineScope,
) : ProtocolApi {
    private val olderPagesServed = mutableSetOf<String>()
    private val olderInboxServed = mutableSetOf<String>()
    private val echoCounter = AtomicInteger()
    private val mediaCache by lazy { DownloadMediaCache(File(context.cacheDir, "demo-media")) { MEDIA_CACHE_MAX_BYTES } }

    init {
        // There is no socket in the demo, so keep the other side typing in the
        // chats the screenshots show. A group signal carries its sender so the
        // bubble gets pictures, and two of them exercise the stacked case. The
        // state expires after a few seconds, hence the refresh.
        scope.launch {
            val senders = listOf("demo_maya", "demo_design").associateWith { threadId ->
                seeder.otherPeople(threadId).map { it.fbid }.take(2)
            }
            while (true) {
                senders.forEach { (threadId, igIds) ->
                    igIds.forEach { igId ->
                        RealtimeBus.publish(
                            RealtimeEvent(
                                type = "typing",
                                threadId = threadId,
                                participantIgId = igId,
                                activityStatus = 1,
                            ),
                        )
                    }
                }
                delay(1_000)
            }
        }
    }

    override suspend fun hasCookies(): Boolean {
        seeder.ensureSeeded()
        return true
    }

    override suspend fun signIn(cookiesJson: String): JSONObject = seeder.mailbox()

    override suspend fun signOut() = Unit

    override suspend fun loadMailbox(): JSONObject = seeder.mailbox()

    override suspend fun loadOlderConversations(cursor: String): JSONObject {
        if (olderInboxServed.add(cursor)) return seeder.olderConversations()
        return JSONObject()
            .put("threads", JSONArray())
            .put("has_next_page", false)
            .put("end_cursor", "")
    }

    override suspend fun loadThread(threadId: String): JSONObject = seeder.thread(threadId)

    override suspend fun searchUsers(query: String): JSONObject = JSONObject()
        .put("query", query)
        .put(
            "users",
            JSONArray().apply {
                seeder.searchUsers(query).forEach { person ->
                    put(
                        JSONObject()
                            .put("ig_id", person.fbid.toString())
                            .put("fbid", person.fbid)
                            .put("username", person.username)
                            .put("name", person.name)
                            .put("avatar_url", profilePhotoUrl(person))
                            .put("is_verified", person.verified),
                    )
                }
            },
        )

    override suspend fun profile(igid: String): JSONObject {
        val id = igid.trim()
        val person = seeder.personForIgId(id)
            ?: throw IllegalArgumentException("unknown demo account $id")
        return JSONObject()
            .put("protocol_version", "1")
            .put("ig_id", id)
            .put("fbid", person.fbid)
            .put("username", person.username)
            .put("name", person.name)
            .put("avatar_url", profilePhotoUrl(person))
            .put("is_verified", person.verified)
            .put("following", person.following)
            .put("blocking", person.blocking)
            .put("is_restricted", person.restricted)
    }

    override suspend fun sendNewDm(recipientFbid: String, text: String, otid: String): JSONObject {
        val fbid = recipientFbid.toLongOrNull() ?: 0
        val person = seeder.personForFbid(fbid)
            ?: throw IllegalArgumentException("unknown demo account $recipientFbid")
        val threadId = seeder.threadForPerson(fbid) ?: seeder.createThread(person)
        scheduleReply(threadId)
        return sentMessage(threadId, text, otid).put("thread_id", threadId)
    }

    override suspend fun loadOlder(threadId: String, cursor: String): JSONObject {
        val page = seeder.olderPage(threadId)
        if (page != null && olderPagesServed.add(threadId)) return page
        return JSONObject()
            .put("thread_id", threadId)
            .put("messages", JSONArray())
            .put("has_more_older", false)
            .put("oldest_cursor", "")
    }

    override suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String,
    ): JSONObject {
        scheduleReply(threadId)
        return sentMessage(threadId, text, otid)
    }

    override suspend fun sendMedia(
        threadId: String,
        filePath: String,
        fileName: String,
        mimeType: String,
        replyTo: String,
        otid: String,
        voice: Boolean,
        waveformJson: String,
    ): JSONObject {
        scheduleReply(threadId)
        return JSONObject()
            .put("message_id", "demo_sent_${otid.ifBlank { echoCounter.incrementAndGet().toString() }}")
            .put("timestamp_ms", System.currentTimeMillis())
            .put("offline_threading_id", otid)
    }

    override suspend fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject = ok()

    override suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject = ok()

    override suspend fun edit(threadId: String, messageId: String, text: String): JSONObject =
        JSONObject()
            .put("ok", true)
            .put("text", text)
            .put("timestamp_ms", System.currentTimeMillis())

    override suspend fun unsend(threadId: String, messageId: String): JSONObject = ok()

    override suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean,
    ): JSONObject = JSONObject()
        .put("thread_id", threadId)
        .put("message_id", messageId)
        .put("pinned", true)

    override suspend fun unpinMessage(threadId: String, messageId: String): JSONObject = JSONObject()
        .put("thread_id", threadId)
        .put("message_id", messageId)
        .put("pinned", false)

    override suspend fun addMembers(threadId: String, userIgIds: List<String>): JSONObject {
        val added = userIgIds.mapNotNull { seeder.personForIgId(it) }
        seeder.addMembers(threadId, added)
        val participants = JSONArray().apply {
            added.forEach { person ->
                put(
                    JSONObject()
                        .put("ig_id", person.fbid.toString())
                        .put("fbid", person.fbid)
                        .put("username", person.username)
                        .put("name", person.name)
                        .put("avatar_url", "")
                        .put("is_viewer", false),
                )
            }
        }
        return JSONObject()
            .put("thread_id", threadId)
            .put("added_user_ig_ids", JSONArray().apply { userIgIds.forEach(::put) })
            .put("participants", participants)
    }

    override suspend fun removeMember(threadId: String, userIgId: String): JSONObject {
        seeder.removeMember(threadId, userIgId)
        return JSONObject()
            .put("thread_id", threadId)
            .put("removed_user_ig_id", userIgId)
    }

    override suspend fun leaveGroup(threadId: String): JSONObject {
        seeder.leaveGroup(threadId)
        return JSONObject()
            .put("thread_id", threadId)
    }

    override suspend fun createGroup(
        recipientFbids: List<String>,
        title: String,
        otid: String,
    ): JSONObject {
        val people = recipientFbids.mapNotNull { fbid ->
            seeder.personForFbid(fbid.trim().toLongOrNull() ?: 0L)
        }
        if (people.size != recipientFbids.size) {
            throw IllegalArgumentException("unknown demo recipients $recipientFbids")
        }
        val threadId = seeder.createGroup(title, people)
        val displayTitle = title.ifBlank { people.joinToString(", ") { it.name } }
        val participants = JSONArray().apply {
            people.forEach { person ->
                put(
                    JSONObject()
                        .put("ig_id", person.fbid.toString())
                        .put("fbid", person.fbid)
                        .put("username", person.username)
                        .put("name", person.name)
                        .put("avatar_url", "")
                        .put("is_viewer", false),
                )
            }
        }
        scheduleReply(threadId)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("thread_title", displayTitle)
            .put("recipient_fbids", JSONArray(recipientFbids))
            .put("offline_threading_id", otid)
            .put("participants", participants)
            .put("title_applied", true)
    }

    override suspend fun editGroupTitle(threadId: String, title: String): JSONObject {
        seeder.renameGroup(threadId, title)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("title", title)
    }

    override suspend fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject =
        withContext(Dispatchers.IO) {
            val file = groupAvatarFile(threadId)
            file.parentFile?.mkdirs()
            file.writeBytes(avatar)
            seeder.setGroupAvatar(threadId, file.toURI().toString())
            JSONObject()
                .put("protocol_version", "1")
                .put("thread_id", threadId)
        }

    override suspend fun removeGroupAvatar(threadId: String): JSONObject =
        withContext(Dispatchers.IO) {
            groupAvatarFile(threadId).delete()
            seeder.setGroupAvatar(threadId, "")
            JSONObject()
                .put("protocol_version", "1")
                .put("thread_id", threadId)
        }

    private fun groupAvatarFile(threadId: String): File = File(
        context.cacheDir,
        "demo-group-avatar-${threadId.replace(Regex("[^A-Za-z0-9._-]"), "_")}.jpg",
    )

    override suspend fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject {
        val admins = seeder.addAdmins(threadId, userIgIds)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("added_user_ig_ids", JSONArray().apply { userIgIds.forEach(::put) })
            .put("admin_user_ids", JSONArray().apply { admins.forEach(::put) })
    }

    override suspend fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject {
        val admins = seeder.removeAdmins(threadId, userIgIds)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("removed_user_ig_ids", JSONArray().apply { userIgIds.forEach(::put) })
            .put("admin_user_ids", JSONArray().apply { admins.forEach(::put) })
    }

    override suspend fun downloadMedia(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ): File = withContext(Dispatchers.IO) {
        require(!media.isRestricted) { "Limited media must be viewed in Instagram" }
        seeder.ensureSeeded()
        val name = mediaAsset(media)
        val key = mediaCacheKey("demo", name, 0)
        val epoch = mediaCache.snapshot()
        mediaCache.find(key, epoch)?.let { return@withContext it }
        val temp = newMediaStagingFile(File(context.cacheDir, "demo-media"))
        try {
            val size = context.assets.open("demo/$name").use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            mediaCache.publish(key, name.substringAfterLast('.'), temp, size, epoch)
        } finally {
            temp.delete()
        }
    }

    override suspend fun clearMediaCache() {
        withContext(Dispatchers.IO) { mediaCache.clear() }
    }

    private fun sentMessage(threadId: String, text: String, otid: String): JSONObject = JSONObject()
        .put("message_id", "demo_sent_${otid.ifBlank { echoCounter.incrementAndGet().toString() }}")
        .put("timestamp_ms", System.currentTimeMillis())
        .put("text", text)
        .put("offline_threading_id", otid)

    private fun scheduleReply(threadId: String) {
        scope.launch {
            delay(1_400)
            val person = seeder.replyPerson(threadId) ?: return@launch
            val text = replyFor(threadId)
            chatStore.ingestRealtimeMessage(
                threadId,
                RealtimeMessage(
                    id = "demo_echo_${echoCounter.incrementAndGet()}",
                    offlineThreadingId = "demo_echo_otid_${echoCounter.get()}",
                    text = text,
                    senderName = person.name,
                    senderFbid = person.fbid,
                    isFromViewer = false,
                    timestampMs = System.currentTimeMillis(),
                    kind = "text",
                ),
            )
        }
    }

    /**
     * Publishes a fictional incoming message the way the socket would, so the
     * banner for another chat and its open and dismiss states can be shown on
     * demand instead of waiting for a timed surprise.
     */
    suspend fun simulateIncoming(threadId: String, text: String) {
        val person = seeder.replyPerson(threadId) ?: return
        val message = RealtimeMessage(
            id = "demo_banner_${echoCounter.incrementAndGet()}",
            text = text,
            senderName = person.name,
            senderFbid = person.fbid,
            isFromViewer = false,
            timestampMs = System.currentTimeMillis(),
            kind = "text",
        )
        chatStore.ingestRealtimeMessage(threadId, message)
        RealtimeBus.publish(
            RealtimeEvent(type = "message.new", threadId = threadId, message = message),
        )
    }

    /**
     * Renames a demo group the way a `thread.name` delta from another admin
     * would, so the realtime path can be shown without a socket.
     */
    suspend fun simulateThreadName(threadId: String, title: String) {
        seeder.renameGroup(threadId, title)
        chatStore.updateTitle(threadId, title)
        RealtimeBus.publish(
            RealtimeEvent(type = "thread.name", threadId = threadId, threadTitle = title),
        )
    }

    /**
     * Changes or removes a demo group photo through the same store calls a
     * `thread.image` delta uses. A blank URL removes the photo.
     */
    suspend fun simulateThreadImage(threadId: String, imageUrl: String) {
        seeder.setGroupAvatar(threadId, imageUrl)
        chatStore.updateAvatar(threadId, imageUrl)
        RealtimeBus.publish(
            RealtimeEvent(type = "thread.image", threadId = threadId, threadImageUrl = imageUrl),
        )
    }

    private fun replyFor(threadId: String): String = when (threadId) {
        "demo_maya" -> "perfect — see you at 8!"
        "demo_design" -> "love it, let's do it"
        "demo_dev" -> "nice, send the rest when you can"
        "demo_sofia" -> "thank you! 💛"
        "demo_supper" -> "I'll add it to the list"
        else -> "got it!"
    }

    private fun mediaAsset(media: MessageMedia): String {
        if (media.isReel) return "clip.mp4"
        // The demo has one playable track, and a music item's artwork is never audio.
        if (media.isMusic) return "voice_note.m4a"
        val candidates = listOf(
            media.url,
            media.previewUrl,
            media.fallbackUrl,
            media.previewFallbackUrl,
        )
        val asset = candidates.firstNotNullOfOrNull { value ->
            value.substringAfter("android_asset/demo/", "")
                .takeIf { it.isNotBlank() && !it.contains('/') }
        }
        return asset ?: when {
            media.isAudio -> "voice_note.m4a"
            media.isVideo -> "clip.mp4"
            media.isSticker -> "sticker_heart.webp"
            else -> "terrace.jpg"
        }
    }

    private fun ok(): JSONObject = JSONObject().put("ok", true)
}
