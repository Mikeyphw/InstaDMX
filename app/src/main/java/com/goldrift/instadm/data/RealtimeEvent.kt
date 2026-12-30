package com.goldrift.instadm.data

import org.json.JSONObject

/** Normalized realtime event delivered by the Go watch loop. */
data class RealtimeEvent(
    val type: String,
    val threadId: String = "",
    val message: RealtimeMessage? = null,
    val reaction: String = "",
    val timestampMs: Long = 0,
    val error: String = "",
    val seqId: Long = 0,
    val rawType: String = "",
    val participantFbid: Long = 0,
    /** IG user ID of the sender, which typing events use instead of an FBID. */
    val participantIgId: Long = 0,
    val fromViewer: Boolean = false,
    /** Non-zero while the sender is typing; 0 means they stopped. */
    val activityStatus: Int = 0,
    /** Presence status for `presence` events; 2 means active now. */
    val presenceStatus: Int = 0,
    /** Unix seconds of the participant's last activity for `presence` events. */
    val lastActiveSeconds: Long = 0,
    /** Typing events address the thread by its long ID instead of [threadId]. */
    val longThreadId: String = "",
    val pinnedMessageIds: List<String> = emptyList(),
    val unpinnedMessageIds: List<String> = emptyList(),
    val participants: List<RealtimeParticipant> = emptyList(),
    val adminUserIds: List<String> = emptyList(),
    val threadTitle: String = "",
    /** Group photo URL from `thread.image`; empty means the photo was removed. */
    val threadImageUrl: String = "",
    /** New mute state from `thread.mute`. */
    val isMuted: Boolean = false,
    /** New pin state from `thread.pin`. */
    val isPinned: Boolean = false,
    /** Target system folder from `thread.folder` (e.g. `INBOX`, `PENDING`, `SPAM`). */
    val folder: String = "",
    /** Secondary inbox folder from `thread.folder` (e.g. `PRIMARY`, `GENERAL`). */
    val igInboxFolder: String = "",
) {
    /**
     * True when a realtime delta may have changed the thread's chat theme,
     * either via a theme delta (`thread.theme` or an unrecognized `*Theme*`
     * delta) or a general `admin` notice (localized theme-change banners).
     */
    val mayChangeChatTheme: Boolean
        get() = threadId.isNotBlank() && when {
            type == "thread.theme" -> true
            type == "unknown" && rawType.contains("theme", ignoreCase = true) -> true
            type == "message.admin" && message?.kind == "admin" -> true
            else -> false
        }

    /** True when the watch bridge should forward this event onto [RealtimeBus]. */
    val shouldPublishToBus: Boolean
        get() = type in PUBLISHED_EVENT_TYPES || mayChangeChatTheme

    companion object {
        private val PUBLISHED_EVENT_TYPES = setOf(
            "message.new",
            "message.admin",
            "message.edit",
            "message.delete",
            "message.pin",
            "read.receipt",
            "mark.read",
            "reaction.add",
            "reaction.remove",
            "typing",
            "presence",
            "member.join",
            "member.leave",
            "admin.change",
            "thread.name",
            "thread.image",
        )

        fun fromJson(raw: String): RealtimeEvent? = runCatching {
            val json = JSONObject(raw)
            val type = json.optString("type")
            if (type.isBlank()) return@runCatching null

            val message = json.optJSONObject("message")?.let { payload ->
                RealtimeMessage(
                    id = payload.optString("id"),
                    offlineThreadingId = payload.optString("offline_threading_id"),
                    text = payload.optString("text"),
                    mentions = parseMentions(payload.optJSONArray("mentions")),
                    senderName = payload.optString("sender_name"),
                    senderFbid = payload.optLong("sender_fbid"),
                    isFromViewer = payload.optBoolean("is_from_viewer"),
                    timestampMs = payload.optLong("timestamp_ms"),
                    kind = payload.optString("kind"),
                    media = parseMedia(payload.optJSONArray("media")),
                    replyToId = payload.optString("replied_to_message_id"),
                    reply = payload.optJSONObject("replied_to_message")?.let { quoted ->
                        RealtimeReply(
                            id = quoted.optString("id"),
                            text = quoted.optString("text"),
                            senderName = quoted.optString("sender_name"),
                            isFromViewer = quoted.optBoolean("is_from_viewer"),
                            kind = quoted.optString("kind"),
                            mediaCount = quoted.optInt("media_count"),
                        )
                    },
                    editHistory = parseEditHistory(payload.optJSONArray("edit_history")),
                    editedAtMs = payload.optLong("edited_at_ms"),
                    isForwarded = payload.optBoolean("is_forwarded"),
                    needsSync = payload.optBoolean("needs_sync"),
                )
            }

            RealtimeEvent(
                type = type,
                threadId = json.optString("thread_id"),
                message = message,
                reaction = json.optString("reaction"),
                timestampMs = json.optLong("timestamp_ms"),
                error = json.optString("error"),
                seqId = json.optLong("seq_id"),
                rawType = json.optString("raw_type"),
                participantFbid = json.optLong("participant_fbid"),
                participantIgId = json.optLong("participant_ig_id"),
                fromViewer = json.optBoolean("from_viewer"),
                activityStatus = json.optInt("activity_status"),
                presenceStatus = json.optInt("presence_status"),
                lastActiveSeconds = json.optLong("last_active_seconds"),
                longThreadId = json.optString("long_thread_id"),
                pinnedMessageIds = stringList(json.optJSONArray("pinned_message_ids")),
                unpinnedMessageIds = stringList(json.optJSONArray("unpinned_message_ids")),
                participants = parseParticipants(json.optJSONArray("participants")),
                adminUserIds = stringList(json.optJSONArray("admin_user_ids")),
                threadTitle = json.optString("thread_title"),
                threadImageUrl = json.optString("thread_image_url"),
                isMuted = json.optBoolean("is_muted"),
                isPinned = json.optBoolean("is_pinned"),
                folder = json.optString("folder"),
                igInboxFolder = json.optString("ig_inbox_folder"),
            )
        }.getOrNull()

        private fun stringList(array: org.json.JSONArray?): List<String> {
            if (array == null || array.length() == 0) return emptyList()
            return buildList(array.length()) {
                for (index in 0 until array.length()) {
                    val value = array.optString(index).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }

        private fun parseParticipants(array: org.json.JSONArray?): List<RealtimeParticipant> {
            if (array == null || array.length() == 0) return emptyList()
            return buildList(array.length()) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val igId = item.optString("ig_id").trim()
                    if (igId.isEmpty()) continue
                    add(
                        RealtimeParticipant(
                            igId = igId,
                            fbid = item.optLong("fbid"),
                            username = item.optString("username"),
                            name = item.optString("name"),
                            avatarUrl = item.optString("avatar_url"),
                            isViewer = item.optBoolean("is_viewer"),
                        ),
                    )
                }
            }
        }
    }
}

data class RealtimeParticipant(
    val igId: String,
    val fbid: Long = 0,
    val username: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val isViewer: Boolean = false,
)

data class RealtimeMessage(
    val id: String,
    val offlineThreadingId: String = "",
    val text: String,
    val mentions: List<MessageMention> = emptyList(),
    val senderName: String,
    val senderFbid: Long = 0,
    val isFromViewer: Boolean,
    val timestampMs: Long,
    val kind: String,
    val media: List<MessageMedia> = emptyList(),
    val replyToId: String = "",
    val reply: RealtimeReply? = null,
    val editHistory: List<MessageEditEntry> = emptyList(),
    val editedAtMs: Long = 0,
    val isForwarded: Boolean = false,
    /** True when DGW delivered a degraded stub (e.g. Meta AI placeholder) needing a thread fetch. */
    val needsSync: Boolean = false,
)

/** The quoted snapshot Instagram embeds in a reply event. */
data class RealtimeReply(
    val id: String,
    val text: String = "",
    val senderName: String = "",
    val isFromViewer: Boolean = false,
    val kind: String = "",
    val mediaCount: Int = 0,
)

enum class RealtimeStatus { Stopped, Connecting, Connected, Reconnecting, NoSession, Error }
