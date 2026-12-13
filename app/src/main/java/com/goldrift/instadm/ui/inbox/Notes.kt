package com.goldrift.instadm.ui.inbox

import com.goldrift.instadm.data.ReplySnapshot
import org.json.JSONObject

/** Song attached to a music note, as normalized by the Go core. */
data class NoteMusic(
    val title: String = "",
    val artist: String = "",
    val coverArtworkUrl: String = "",
    val audioUrl: String = "",
    val audioClusterId: String = "",
    val startTimeMs: Long = 0,
    val isExplicit: Boolean = false,
)

/** One readable tray item from Instagram Notes. */
data class InboxNote(
    val trayItemId: String,
    val text: String = "",
    val audience: Int = 0,
    val noteStyle: Int = 0,
    val isEmojiOnly: Boolean = false,
    val createdAtMs: Long = 0,
    val authorIgId: String = "",
    val authorFbid: Long = 0,
    val authorUsername: String = "",
    val authorName: String = "",
    val authorAvatarUrl: String = "",
    val isViewer: Boolean = false,
    val music: NoteMusic? = null,
) {
    val authorDisplayName: String
        get() = authorName.trim().ifBlank { authorUsername.trim() }
}

/** Parses a Go TrayView payload; non-note, ID-less, and duplicate-ID items are dropped. */
fun JSONObject.toNotesTray(): List<InboxNote> {
    val items = optJSONArray("items") ?: return emptyList()
    return List(items.length()) { index ->
        items.optJSONObject(index)?.toInboxNote()
    }.filterNotNull().distinctBy { it.trayItemId }
}

/**
 * Finds the tray item a note quote refers to, matched by author side and
 * non-blank note text or sender name (the delivered XMA carries no tray ID).
 */
fun List<InboxNote>.findNoteIdForQuote(reply: ReplySnapshot): String? {
    val replyText = reply.text.trim()
    if (replyText.isNotEmpty()) {
        firstOrNull { candidate ->
            candidate.isViewer == reply.isFromViewer &&
                (candidate.text.trim() == replyText || candidate.music?.title?.trim() == replyText)
        }?.let { return it.trayItemId }
    }
    val replySender = reply.senderName.trim()
    if (replySender.isNotEmpty()) {
        firstOrNull { candidate ->
            candidate.isViewer == reply.isFromViewer &&
                candidate.authorDisplayName == replySender
        }?.let { return it.trayItemId }
    }
    return null
}

/** Parses one Go NoteView payload, or null when it carries no tray ID. */
fun JSONObject.toInboxNote(): InboxNote? {
    val trayItemId = optString("tray_item_id").trim()
    if (trayItemId.isEmpty()) return null
    val type = optString("type").trim()
    if (type.isNotEmpty() && type != "note") return null
    val author = optJSONObject("author")
    val music = optJSONObject("music")?.let { song ->
        NoteMusic(
            title = song.optString("title").trim(),
            artist = song.optString("artist").trim(),
            coverArtworkUrl = song.optString("cover_artwork_url").trim(),
            audioUrl = song.optString("audio_url").trim(),
            audioClusterId = song.optString("audio_cluster_id").trim(),
            startTimeMs = song.optLong("start_time_ms"),
            isExplicit = song.optBoolean("is_explicit"),
        )
    }
    return InboxNote(
        trayItemId = trayItemId,
        text = optString("text"),
        audience = optInt("audience"),
        noteStyle = optInt("note_style"),
        isEmojiOnly = optBoolean("is_emoji_only"),
        createdAtMs = optLong("created_at_ms"),
        authorIgId = author?.optString("ig_id").orEmpty().trim(),
        authorFbid = author?.optLong("fbid") ?: 0L,
        authorUsername = author?.optString("username").orEmpty().trim(),
        authorName = author?.optString("name").orEmpty().trim(),
        authorAvatarUrl = author?.optString("avatar_url").orEmpty().trim(),
        isViewer = author?.optBoolean("is_viewer") ?: false,
        music = music,
    )
}
