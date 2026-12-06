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

    fun mailbox(limit: Int = 0, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.mailboxJSON(limit, timeoutSeconds))

    /** Fetches the older inbox page after [cursor] (a `end_cursor` value). */
    fun mailboxPage(cursor: String, limit: Int = 20, timeoutSeconds: Int = 90): JSONObject =
        JSONObject(client.mailboxPageJSON(cursor, limit, timeoutSeconds))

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

    fun sendText(
        threadId: String,
        text: String,
        replyTo: String = "",
        otid: String = "",
        mentionsJson: String = "",
        timeoutSeconds: Int = 90,
    ): JSONObject = JSONObject(
        if (mentionsJson.isBlank()) {
            client.sendTextJSON(threadId, text, replyTo, otid, timeoutSeconds)
        } else {
            client.sendTextWithMentionsJSON(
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
    ): JSONObject = JSONObject(
        if (voice) {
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
     * Downloads a shared reel by its Instagram media ID. This does not need
     * the source thread or message, so it also works for reels older than the
     * newest loaded thread page.
     */
    fun downloadSharedMedia(
        mediaId: String,
        shortcode: String,
        destPath: String,
        timeoutSeconds: Int = 180,
    ): JSONObject = JSONObject(
        client.downloadSharedMediaJSON(mediaId, shortcode, destPath, timeoutSeconds),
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
