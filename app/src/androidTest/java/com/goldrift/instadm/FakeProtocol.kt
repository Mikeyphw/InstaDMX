package com.goldrift.instadm

import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.OutboxSender
import com.goldrift.instadm.data.ProtocolApi
import org.json.JSONObject
import java.io.File

/**
 * A [ProtocolApi] with no network. [cookies] is what [hasCookies] reports, and
 * [mailboxError] is thrown by the mailbox call so a test can drive the inbox
 * with a specific failure.
 */
internal class FakeProtocol(
    @Volatile var cookies: Boolean = false,
    @Volatile var mailboxError: Throwable? = null,
) : ProtocolApi {
    data class React(
        val threadId: String,
        val messageId: String,
        val emoji: String,
        val remove: Boolean,
    )

    data class Read(
        val threadId: String,
        val messageId: String,
        val longThreadId: String,
        val timestampMs: Long,
    )

    val reacts = mutableListOf<React>()
    val reads = mutableListOf<Read>()

    /** Thread detail returned by [loadThread], keyed by thread ID. */
    val threads = mutableMapOf<String, JSONObject>()
    val loadedThreads = mutableListOf<String>()
    val failingThreads = mutableSetOf<String>()

    override suspend fun hasCookies(): Boolean = cookies

    override suspend fun signOut() {
        cookies = false
    }

    override suspend fun signIn(cookiesJson: String): JSONObject = unsupported()

    override suspend fun loadMailbox(): JSONObject = mailboxError?.let { throw it } ?: unsupported()

    override suspend fun loadOlderConversations(cursor: String): JSONObject = unsupported()

    override suspend fun loadFolder(folder: String, cursor: String): JSONObject =
        JSONObject()
            .put("folder", folder)
            .put("threads", org.json.JSONArray())
            .put("has_next_page", false)
            .put("end_cursor", "")

    override suspend fun loadThread(threadId: String): JSONObject {
        loadedThreads += threadId
        if (threadId in failingThreads) error("thread fetch failed")
        return threads[threadId] ?: unsupported()
    }

    override suspend fun searchUsers(query: String): JSONObject = unsupported()

    override suspend fun profile(igid: String): JSONObject = unsupported()

    override suspend fun setUserBlocked(igId: String, blocked: Boolean): JSONObject = unsupported()

    override suspend fun loadNotesTray(): JSONObject =
        JSONObject()
            .put("protocol_version", "1")
            .put("items", org.json.JSONArray())

    override suspend fun createNote(text: String): JSONObject = unsupported()

    override suspend fun deleteNote(trayItemId: String): JSONObject = unsupported()

    override suspend fun replyNote(
        trayItemId: String,
        otherUserIGID: String,
        text: String,
    ): JSONObject = unsupported()

    override suspend fun transcribeAudio(attachmentFbid: String): String =
        "fake transcript"

    override suspend fun sendNewDm(
        recipientFbid: String,
        text: String,
        otid: String,
    ): JSONObject = unsupported()

    override suspend fun loadOlder(threadId: String, cursor: String): JSONObject = unsupported()

    override suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = unsupported()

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
    ): JSONObject = unsupported()

    override suspend fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject {
        reads += Read(threadId, messageId, longThreadId, timestampMs)
        return JSONObject()
    }

    override suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject {
        reacts += React(threadId, messageId, emoji, remove)
        return JSONObject()
    }

    override suspend fun edit(threadId: String, messageId: String, text: String): JSONObject =
        unsupported()

    override suspend fun unsend(threadId: String, messageId: String): JSONObject = unsupported()

    override suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean,
    ): JSONObject = JSONObject()

    override suspend fun unpinMessage(threadId: String, messageId: String): JSONObject = JSONObject()

    override suspend fun addMembers(threadId: String, userIgIds: List<String>): JSONObject =
        JSONObject().put("thread_id", threadId)

    override suspend fun removeMember(threadId: String, userIgId: String): JSONObject =
        JSONObject().put("thread_id", threadId).put("removed_user_ig_id", userIgId)

    override suspend fun leaveGroup(threadId: String): JSONObject =
        JSONObject().put("thread_id", threadId)

    override suspend fun createGroup(
        recipientFbids: List<String>,
        title: String,
        otid: String,
    ): JSONObject = unsupported()

    override suspend fun editGroupTitle(threadId: String, title: String): JSONObject =
        JSONObject().put("thread_id", threadId).put("title", title)

    override suspend fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject =
        JSONObject().put("thread_id", threadId)

    override suspend fun removeGroupAvatar(threadId: String): JSONObject =
        JSONObject().put("thread_id", threadId)

    override suspend fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject =
        JSONObject().put("thread_id", threadId)

    override suspend fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject =
        JSONObject().put("thread_id", threadId)

    override suspend fun setMuted(threadId: String, muteSeconds: Int): JSONObject =
        JSONObject().put("thread_id", threadId).put("is_muted", muteSeconds != 0)

    override suspend fun setPinned(threadId: String, pinned: Boolean): JSONObject =
        JSONObject().put("thread_id", threadId).put("pinned", pinned)

    override suspend fun loadChatThemes(threadFbid: String): JSONObject =
        JSONObject().put("thread_fbid", threadFbid).put("themes", org.json.JSONArray())

    override suspend fun setChatTheme(threadIgid: String, themeId: String): JSONObject =
        JSONObject().put("thread_fbid", threadIgid).put("theme_data", JSONObject.NULL)

    override suspend fun clearChatTheme(threadIgid: String): JSONObject =
        JSONObject().put("thread_fbid", threadIgid).put("theme_data", JSONObject.NULL)

    override suspend fun deleteThread(threadId: String, markAsSpam: Boolean): JSONObject =
        JSONObject().put("thread_id", threadId).put("mark_as_spam", markAsSpam)

    override suspend fun acceptMessageRequest(threadId: String): JSONObject =
        JSONObject()
            .put("thread_id", threadId)
            .put("folder", "PRIMARY")
            .put("system_folder", "INBOX")

    override suspend fun downloadMedia(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ): File = unsupported()

    override suspend fun clearMediaCache() = Unit

    private fun unsupported(): Nothing = error("FakeProtocol has no session")
}

/** Leaves queued sends untouched, so a test can assert the outbox survives. */
internal object NeverSends : OutboxSender {
    override suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String,
        otid: String,
        mentionsJson: String,
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject = error("no network in this test")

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
    ): JSONObject = error("no network in this test")

    override suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject = error("no network in this test")

    override suspend fun edit(
        threadId: String,
        messageId: String,
        text: String,
    ): JSONObject = error("no network in this test")

    override suspend fun unsend(
        threadId: String,
        messageId: String,
    ): JSONObject = error("no network in this test")

    override suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean,
    ): JSONObject = error("no network in this test")

    override suspend fun unpinMessage(
        threadId: String,
        messageId: String,
    ): JSONObject = error("no network in this test")

    override suspend fun markRead(
        threadId: String,
        messageId: String,
        longThreadId: String,
        timestampMs: Long,
    ): JSONObject = error("no network in this test")
}
