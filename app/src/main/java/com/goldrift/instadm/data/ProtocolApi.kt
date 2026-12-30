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

    /** Fetches a page from [folder] (`INBOX`, `PENDING`, or `SPAM`); empty [cursor] loads the first page. */
    suspend fun loadFolder(folder: String, cursor: String = ""): JSONObject

    suspend fun loadThread(threadId: String): JSONObject

    /** Finds Instagram accounts by username or name. */
    suspend fun searchUsers(query: String): JSONObject

    /** Fetches an account profile by its Instagram profile ID. */
    suspend fun profile(igid: String): JSONObject

    /** Blocks or unblocks an account by its Instagram profile ID. */
    suspend fun setUserBlocked(igId: String, blocked: Boolean): JSONObject

    /** Fetches the Instagram Notes tray for the signed-in account. */
    suspend fun loadNotesTray(): JSONObject

    /** Posts a note; posting again replaces the viewer's active note. */
    suspend fun createNote(text: String): JSONObject

    /** Deletes the viewer's own tray item by its tray ID. */
    suspend fun deleteNote(trayItemId: String): JSONObject

    /** Replies to another account's note by tray ID and author IG ID. */
    suspend fun replyNote(trayItemId: String, otherUserIGID: String, text: String): JSONObject

    /** Transcribes one voice-note attachment by its attachment FBID. */
    suspend fun transcribeAudio(attachmentFbid: String): String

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

    /** Mutes a thread for [muteSeconds] seconds (-1 = forever, 0 = unmute). */
    suspend fun setMuted(threadId: String, muteSeconds: Int): JSONObject

    /** Pins or unpins a thread in the inbox. */
    suspend fun setPinned(threadId: String, pinned: Boolean): JSONObject

    /** Fetches the selectable chat themes and this conversation's active theme. */
    suspend fun loadChatThemes(threadFbid: String): JSONObject

    /** Applies a chat theme to a conversation by its numeric thread IGID. */
    suspend fun setChatTheme(threadIgid: String, themeId: String): JSONObject

    /** Restores a conversation's default chat appearance. */
    suspend fun clearChatTheme(threadIgid: String): JSONObject

    /** Deletes a thread from the viewer's inbox. */
    suspend fun deleteThread(threadId: String, markAsSpam: Boolean = false): JSONObject

    /** Moves a pending or spam message request into the main inbox. */
    suspend fun acceptMessageRequest(threadId: String): JSONObject

    suspend fun downloadMedia(
        threadId: String,
        messageId: String,
        media: MessageMedia,
    ): File

    suspend fun clearMediaCache()
}
