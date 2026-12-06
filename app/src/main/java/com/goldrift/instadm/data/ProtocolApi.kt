package com.goldrift.instadm.data

import org.json.JSONObject
import java.io.File

/**
 * The protocol calls the UI and send queue need. [ProtocolRepository] talks to
 * the Go core; the demo build swaps in a local implementation.
 */
interface ProtocolApi {
    suspend fun hasCookies(): Boolean

    suspend fun signIn(cookiesJson: String): JSONObject

    /** Forgets the session; the next [hasCookies] returns false. */
    suspend fun signOut()

    suspend fun loadMailbox(): JSONObject

    /** Fetches the older inbox page after [cursor] (an `end_cursor` value). */
    suspend fun loadOlderConversations(cursor: String): JSONObject

    suspend fun loadThread(threadId: String): JSONObject

    /** Finds Instagram accounts by username or name. */
    suspend fun searchUsers(query: String): JSONObject

    /** Fetches an account profile by its Instagram profile ID. */
    suspend fun profile(igid: String): JSONObject

    /**
     * Sends the first message of a conversation with [recipientFbid] and
     * returns the thread it landed in. Instagram creates the thread on send.
     */
    suspend fun sendNewDm(recipientFbid: String, text: String, otid: String = ""): JSONObject

    /** Fetches the page of messages older than [cursor] (an `oldest_cursor` value). */
    suspend fun loadOlder(threadId: String, cursor: String): JSONObject

    suspend fun sendText(
        threadId: String,
        text: String,
        replyTo: String = "",
        otid: String = "",
        mentionsJson: String = "",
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
    ): JSONObject

    suspend fun markRead(
        threadId: String,
        messageId: String = "",
        longThreadId: String = "",
        timestampMs: Long = 0,
    ): JSONObject

    suspend fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean,
    ): JSONObject

    suspend fun edit(threadId: String, messageId: String, text: String): JSONObject

    suspend fun unsend(threadId: String, messageId: String): JSONObject

    suspend fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean = true,
    ): JSONObject

    suspend fun unpinMessage(threadId: String, messageId: String): JSONObject

    suspend fun addMembers(threadId: String, userIgIds: List<String>): JSONObject

    suspend fun removeMember(threadId: String, userIgId: String): JSONObject

    suspend fun leaveGroup(threadId: String): JSONObject

    /** Creates a group with at least two recipients and an optional title. */
    suspend fun createGroup(
        recipientFbids: List<String>,
        title: String,
        otid: String = "",
    ): JSONObject

    suspend fun editGroupTitle(threadId: String, title: String): JSONObject

    suspend fun editGroupAvatar(threadId: String, avatar: ByteArray): JSONObject

    suspend fun removeGroupAvatar(threadId: String): JSONObject

    suspend fun addAdmins(threadId: String, userIgIds: List<String>): JSONObject

    suspend fun removeAdmins(threadId: String, userIgIds: List<String>): JSONObject

    suspend fun downloadMedia(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ): File

    suspend fun clearMediaCache()
}
