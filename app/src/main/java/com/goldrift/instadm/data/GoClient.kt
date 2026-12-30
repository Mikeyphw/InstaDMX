package com.goldrift.instadm.data

import com.goldrift.instadm.core.mobile.Client
import com.goldrift.instadm.core.mobile.Mobile
import com.goldrift.instadm.core.mobile.WatchCallback
import org.json.JSONObject
import java.io.Closeable

/**
 * Thin JSON wrapper around the gomobile client. The Go side owns the session,
 * cookies, and socket; this class never logs cookie content.
 */
class GoClient(cookiesJson: String) : Closeable {
    private val client: Client = requireNotNull(Mobile.new_(cookiesJson)) {
        "Go client returned null"
    }

    fun version(): String = Mobile.version()

    /** Returns the cookie jar, including values Instagram rotated in responses. */
    fun exportCookiesJson(): String = client.exportCookiesJSON()

    /** Restores a previously exported realtime sync cursor and reconnection configs before [startWatch]. */
    fun loadSyncStateJson(stateJson: String) {
        client.loadSyncStateJSON(stateJson)
    }

    /** Returns the current realtime sync state JSON for encrypted persistence across restarts. */
    fun exportSyncStateJson(): String = client.exportSyncStateJSON()

    fun mailbox(limit: Int = 0, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.mailboxJSON(limit, timeoutSeconds))

    /** Fetches the older inbox page after [cursor] (a `end_cursor` value). */
    fun mailboxPage(cursor: String, limit: Int = 20, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.mailboxPageJSON(cursor, limit, timeoutSeconds))

    /** Fetches a page from INBOX, PENDING, or SPAM; pass an empty [cursor] for the first page. */
    fun folderPage(
        folder: String,
        cursor: String = "",
        limit: Int = 20,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.folderPageJSON(folder, cursor, limit, timeoutSeconds))

    fun thread(
        threadId: String,
        limit: Int = 20,
        afterCursor: String = "",
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(
        client.threadJSON(threadId, limit, afterCursor, timeoutSeconds),
    )

    /** Finds accounts by username or name; each result carries a recipient FBID. */
    fun searchUsers(query: String, timeoutSeconds: Int = 30): JSONObject =
        JSONObject(client.searchUsersJSON(query, timeoutSeconds))

    /** Fetches an account profile by its Instagram profile ID. */
    fun profile(igid: String, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.profileJSON(igid, timeoutSeconds))

    /** Blocks or unblocks an account by its Instagram profile ID. */
    fun blockUser(igId: String, blocked: Boolean, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.blockUserJSON(igId, blocked, timeoutSeconds))

    /** Fetches the Instagram Notes tray for the signed-in account. */
    fun notesTray(timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.notesTrayJSON(timeoutSeconds))

    /** Posts a note; posting again replaces the viewer's active note. */
    fun createNote(text: String, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.createNoteJSON(text, timeoutSeconds))

    /** Deletes the viewer's own tray item by its tray ID. */
    fun deleteNote(trayItemId: String, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.deleteNoteJSON(trayItemId, timeoutSeconds))

    /** Replies to another account's note; the delivered message quotes the note. */
    fun replyNote(
        trayItemId: String,
        otherUserIgId: String,
        text: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.replyNoteJSON(trayItemId, otherUserIgId, text, timeoutSeconds))

    /** Asks Instagram to transcribe one voice-note attachment by its attachment FBID. */
    fun transcribeAudio(attachmentFbid: String, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.transcribeAudioJSON(attachmentFbid, timeoutSeconds))

    fun sendText(
        threadId: String,
        text: String,
        replyTo: String = "",
        otid: String = "",
        mentionsJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(
        when {
            forwardedFromThreadId.isNotBlank() -> client.sendTextForwardedJSON(
                threadId,
                text,
                replyTo,
                otid,
                mentionsJson,
                forwardedFromThreadId,
                forwardedFromOwn,
                timeoutSeconds,
            )
            mentionsJson.isBlank() -> client.sendTextJSON(
                threadId,
                text,
                replyTo,
                otid,
                timeoutSeconds,
            )
            else -> client.sendTextWithMentionsJSON(
                threadId,
                text,
                replyTo,
                otid,
                mentionsJson,
                timeoutSeconds,
            )
        },
    )

    fun sendMedia(
        threadId: String,
        filePath: String,
        filename: String,
        mimeType: String,
        replyTo: String = "",
        otid: String = "",
        timeoutSeconds: Int = 180,
        voice: Boolean = false,
        waveformJson: String = "",
        forwardedFromThreadId: String = "",
        forwardedFromOwn: Boolean = false,
    ): JSONObject = JSONObject(
        if (forwardedFromThreadId.isNotBlank()) {
            if (voice) {
                client.sendVoicePathForwardedJSON(
                    threadId,
                    filePath,
                    filename,
                    mimeType,
                    waveformJson,
                    replyTo,
                    otid,
                    forwardedFromThreadId,
                    forwardedFromOwn,
                    timeoutSeconds,
                )
            } else {
                client.sendMediaPathForwardedJSON(
                    threadId,
                    filePath,
                    filename,
                    mimeType,
                    replyTo,
                    otid,
                    forwardedFromThreadId,
                    forwardedFromOwn,
                    timeoutSeconds,
                )
            }
        } else if (voice) {
            client.sendVoicePathJSON(
                threadId,
                filePath,
                filename,
                mimeType,
                waveformJson,
                replyTo,
                otid,
                timeoutSeconds,
            )
        } else {
            client.sendMediaPathJSON(
                threadId,
                filePath,
                filename,
                mimeType,
                replyTo,
                otid,
                timeoutSeconds,
            )
        },
    )

    /**
     * Marks a thread read up to [messageId]. Passing the conversation's
     * [longThreadId] and the target's [timestampMs] avoids a thread re-query in
     * the Go core.
     */
    fun markRead(
        threadId: String,
        messageId: String = "",
        longThreadId: String = "",
        timestampMs: Long = 0,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(
        client.markReadJSON(threadId, messageId, longThreadId, timestampMs, timeoutSeconds),
    )

    fun react(
        threadId: String,
        messageId: String,
        emoji: String,
        remove: Boolean = false,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(
        client.reactJSON(threadId, messageId, emoji, remove, timeoutSeconds),
    )

    fun edit(
        threadId: String,
        messageId: String,
        text: String,
        otid: String = "",
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.editJSON(threadId, messageId, text, otid, timeoutSeconds))

    fun unsend(
        threadId: String,
        messageId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.unsendJSON(threadId, messageId, timeoutSeconds))

    fun mute(
        threadId: String,
        muteSeconds: Int = -1,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.muteJSON(threadId, muteSeconds, timeoutSeconds))

    fun pin(
        threadId: String,
        pin: Boolean = true,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.pinJSON(threadId, pin, timeoutSeconds))

    /** Fetches selectable chat themes plus this thread's active theme. */
    fun chatThemes(
        threadFbid: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.chatThemesJSON(threadFbid, timeoutSeconds))

    fun setChatTheme(
        threadIgid: String,
        themeId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.setChatThemeJSON(threadIgid, themeId, timeoutSeconds))

    fun clearChatTheme(
        threadIgid: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.clearChatThemeJSON(threadIgid, timeoutSeconds))

    fun pinMessage(
        threadId: String,
        messageId: String,
        replaceOldest: Boolean = true,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(
        client.pinMessageJSON(threadId, messageId, replaceOldest, timeoutSeconds),
    )

    fun unpinMessage(
        threadId: String,
        messageId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.unpinMessageJSON(threadId, messageId, timeoutSeconds))

    fun addMembers(
        threadId: String,
        userIgIds: List<String>,
        timeoutSeconds: Int = 90,
    ): JSONObject {
        val idsJson = org.json.JSONArray(userIgIds).toString()
        return JSONObject(client.addMembersJSON(threadId, idsJson, timeoutSeconds))
    }

    fun removeMember(
        threadId: String,
        userIgId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.removeMemberJSON(threadId, userIgId, timeoutSeconds))

    fun leaveGroup(
        threadId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.leaveGroupJSON(threadId, timeoutSeconds))

    fun deleteThread(
        threadId: String,
        markAsSpam: Boolean = false,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.deleteThreadJSON(threadId, markAsSpam, timeoutSeconds))

    fun acceptMessageRequest(
        threadId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.acceptMessageRequestJSON(threadId, timeoutSeconds))

    /** Creates a group with at least two recipients and an optional title. */
    fun createGroup(
        recipientFbids: List<String>,
        title: String,
        otid: String = "",
        timeoutSeconds: Int = 90,
    ): JSONObject {
        val idsJson = org.json.JSONArray(recipientFbids).toString()
        return JSONObject(client.createGroupJSON(idsJson, title, otid, timeoutSeconds))
    }

    fun editGroupTitle(
        threadId: String,
        title: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.editGroupTitleJSON(threadId, title, timeoutSeconds))

    fun editGroupAvatar(
        threadId: String,
        avatar: ByteArray,
        timeoutSeconds: Int = 120,
    ): JSONObject = JSONObject(client.editGroupAvatarJSON(threadId, avatar, timeoutSeconds))

    fun removeGroupAvatar(
        threadId: String,
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.removeGroupAvatarJSON(threadId, timeoutSeconds))

    fun addAdmins(
        threadId: String,
        userIgIds: List<String>,
        timeoutSeconds: Int = 90,
    ): JSONObject {
        val idsJson = org.json.JSONArray(userIgIds).toString()
        return JSONObject(client.addAdminsJSON(threadId, idsJson, timeoutSeconds))
    }

    fun removeAdmins(
        threadId: String,
        userIgIds: List<String>,
        timeoutSeconds: Int = 90,
    ): JSONObject {
        val idsJson = org.json.JSONArray(userIgIds).toString()
        return JSONObject(client.removeAdminsJSON(threadId, idsJson, timeoutSeconds))
    }

    /**
     * Signals typing in [threadId]. Instagram drops the state after a few
     * seconds, so callers re-send it while the viewer keeps typing. Needs a
     * running watch on this client, because the socket lives there.
     */
    fun setTyping(threadId: String, typing: Boolean, timeoutSeconds: Int = 30) {
        client.setTypingJSON(threadId, typing, timeoutSeconds)
    }

    /**
     * Registers [fbids] for presence updates on the running watch socket.
     * Updates arrive as `presence` realtime events; somebody who hid their
     * activity status simply never sends one.
     */
    fun requestPresence(fbids: Collection<Long>, timeoutSeconds: Int = 30) {
        if (fbids.isEmpty()) return
        val idsJson = org.json.JSONArray(fbids.toList()).toString()
        client.requestPresenceJSON(idsJson, timeoutSeconds)
    }

    /**
     * Reports whether this client is active and foregrounded on the presence
     * stream. Sending `false` marks the viewer idle.
     */
    fun setPresenceActive(active: Boolean, timeoutSeconds: Int = 30) {
        client.setPresenceActiveJSON(active, timeoutSeconds)
    }

    fun sendNewDM(
        recipientFbid: String,
        text: String,
        otid: String = "",
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(client.sendNewDMJSON(recipientFbid, text, otid, timeoutSeconds))

    fun downloadMedia(
        threadId: String,
        messageId: String,
        part: Int = 0,
        destPath: String,
        timeoutSeconds: Int = 180,
    ): JSONObject = JSONObject(
        client.downloadMediaJSON(threadId, messageId, part, destPath, timeoutSeconds),
    )

    /**
     * Downloads a shared reel, post, or story by its Instagram media ID and
     * share URL. This does not need the source thread or message, so it also
     * works for shares older than the newest loaded thread page.
     */
    fun downloadSharedMedia(
        mediaId: String,
        shortcode: String,
        targetUrl: String,
        destPath: String,
        timeoutSeconds: Int = 180,
    ): JSONObject = JSONObject(
        client.downloadSharedMediaJSON(mediaId, shortcode, targetUrl, destPath, timeoutSeconds),
    )

    /**
     * Starts the Go watch loop. Events arrive as JSON on a Go-owned thread, so
     * the callback must be fast and must not call back into this client.
     */
    fun startWatch(callback: WatchCallback) {
        client.startWatch(callback)
    }

    fun stopWatch() {
        client.stopWatch()
    }

    override fun close() {
        client.close()
    }

    companion object {
        fun userAgent(): String = Mobile.userAgent()
    }
}
