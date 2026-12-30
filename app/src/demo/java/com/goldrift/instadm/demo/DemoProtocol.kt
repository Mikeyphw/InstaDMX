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
private const val OWN_DEMO_NOTE_ID = "demo-own-note"

private data class DemoChatThemeVariant(
    val appColorMode: String,
    val gradientColors: List<String>,
    val threadBackground: String,
    val incomingBubble: String,
    val incomingText: String,
    val outgoingText: String,
    val secondaryText: String,
    val navBar: String,
    val navBarTitle: String,
    val navBarSubtitle: String,
    val navBarIcon: String,
    val composerBackground: String,
    val composerInput: String,
    val composerPlaceholder: String,
    val composerSecondaryButton: String,
    val sendButtonColors: List<String>,
    val accent: String,
    val reactionPill: String,
    val quotedIncoming: String,
    val separator: String,
)

private data class DemoChatTheme(
    val id: String,
    val name: String,
    val subtitle: String,
    val light: DemoChatThemeVariant,
    val dark: DemoChatThemeVariant,
)

private val demoChatThemes = listOf(
    DemoChatTheme(
        id = "demo_sunset",
        name = "Sunset",
        subtitle = "Warm terracotta and plum",
        light = DemoChatThemeVariant(
            appColorMode = "NORMAL",
            gradientColors = listOf("FFD94E5C", "FF9B325E"),
            threadBackground = "FFFFF5F0",
            incomingBubble = "FFFFE7DC",
            incomingText = "FF3A1A22",
            outgoingText = "FFFFFFFF",
            secondaryText = "FF7C4D58",
            navBar = "FFFFECE3",
            navBarTitle = "FF3A1A22",
            navBarSubtitle = "FF7C4D58",
            navBarIcon = "FF9B325E",
            composerBackground = "FFFFF0E8",
            composerInput = "FFFFE0D2",
            composerPlaceholder = "FF8C5663",
            composerSecondaryButton = "FF9B325E",
            sendButtonColors = listOf("FFD94E5C", "FF9B325E"),
            accent = "FFB9385A",
            reactionPill = "FFFFE7DC",
            quotedIncoming = "FFFFF0E8",
            separator = "296D2E46",
        ),
        dark = DemoChatThemeVariant(
            appColorMode = "DARK",
            gradientColors = listOf("FFFF7B6B", "FFC9406E"),
            threadBackground = "FF1E1017",
            incomingBubble = "FF331D28",
            incomingText = "FFFFF1EC",
            outgoingText = "FFFFFFFF",
            secondaryText = "FFD0A8B4",
            navBar = "FF170B11",
            navBarTitle = "FFFFF1EC",
            navBarSubtitle = "FFC79BA8",
            navBarIcon = "FFFF9482",
            composerBackground = "FF190C13",
            composerInput = "FF311B26",
            composerPlaceholder = "FFC89CA9",
            composerSecondaryButton = "FFFF9482",
            sendButtonColors = listOf("FFFF7B6B", "FFC9406E"),
            accent = "FFFF8A7A",
            reactionPill = "FF331D28",
            quotedIncoming = "FF27141E",
            separator = "33FFB4A2",
        ),
    ),
    DemoChatTheme(
        id = "demo_forest",
        name = "Forest",
        subtitle = "Deep pine and sage",
        light = DemoChatThemeVariant(
            appColorMode = "NORMAL",
            gradientColors = listOf("FF2D6A4F", "FF1B4332"),
            threadBackground = "FFF2F8F4",
            incomingBubble = "FFDFEFE4",
            incomingText = "FF132D22",
            outgoingText = "FFFFFFFF",
            secondaryText = "FF476959",
            navBar = "FFE7F3EB",
            navBarTitle = "FF132D22",
            navBarSubtitle = "FF476959",
            navBarIcon = "FF1B4332",
            composerBackground = "FFECF6EF",
            composerInput = "FFD9EBDF",
            composerPlaceholder = "FF466B5A",
            composerSecondaryButton = "FF1B4332",
            sendButtonColors = listOf("FF2D6A4F", "FF1B4332"),
            accent = "FF2D6A4F",
            reactionPill = "FFDFEFE4",
            quotedIncoming = "FFEBF5EE",
            separator = "291B4332",
        ),
        dark = DemoChatThemeVariant(
            appColorMode = "DARK",
            gradientColors = listOf("FF52B788", "FF2D6A4F"),
            threadBackground = "FF0E1B15",
            incomingBubble = "FF1B3026",
            incomingText = "FFEAF5EE",
            outgoingText = "FFFFFFFF",
            secondaryText = "FFA3C4B3",
            navBar = "FF0A1410",
            navBarTitle = "FFEAF5EE",
            navBarSubtitle = "FF9BBCA9",
            navBarIcon = "FF74C69D",
            composerBackground = "FF0B1611",
            composerInput = "FF192D23",
            composerPlaceholder = "FF97B9A7",
            composerSecondaryButton = "FF74C69D",
            sendButtonColors = listOf("FF52B788", "FF2D6A4F"),
            accent = "FF74C69D",
            reactionPill = "FF1B3026",
            quotedIncoming = "FF14251D",
            separator = "3374C69D",
        ),
    ),
    DemoChatTheme(
        id = "demo_midnight",
        name = "Midnight",
        subtitle = "Indigo night sky",
        light = DemoChatThemeVariant(
            appColorMode = "NORMAL",
            gradientColors = listOf("FF4E54C8", "FF343A7A"),
            threadBackground = "FFF3F4FC",
            incomingBubble = "FFE3E5F7",
            incomingText = "FF1A1E40",
            outgoingText = "FFFFFFFF",
            secondaryText = "FF545982",
            navBar = "FFE9EBF9",
            navBarTitle = "FF1A1E40",
            navBarSubtitle = "FF545982",
            navBarIcon = "FF343A7A",
            composerBackground = "FFECEEFA",
            composerInput = "FFDCE0F5",
            composerPlaceholder = "FF555A85",
            composerSecondaryButton = "FF343A7A",
            sendButtonColors = listOf("FF4E54C8", "FF343A7A"),
            accent = "FF4E54C8",
            reactionPill = "FFE3E5F7",
            quotedIncoming = "FFEDF0FB",
            separator = "29343A7A",
        ),
        dark = DemoChatThemeVariant(
            appColorMode = "DARK",
            gradientColors = listOf("FF8E94FF", "FF5B61D6"),
            threadBackground = "FF0F1226",
            incomingBubble = "FF1E2344",
            incomingText = "FFEEF0FF",
            outgoingText = "FFFFFFFF",
            secondaryText = "FFA6ACDA",
            navBar = "FF0A0D1C",
            navBarTitle = "FFEEF0FF",
            navBarSubtitle = "FF9BA2D4",
            navBarIcon = "FFA5AAFF",
            composerBackground = "FF0C0F20",
            composerInput = "FF1D2242",
            composerPlaceholder = "FF9EA5D6",
            composerSecondaryButton = "FFA5AAFF",
            sendButtonColors = listOf("FF8E94FF", "FF5B61D6"),
            accent = "FFA5AAFF",
            reactionPill = "FF1E2344",
            quotedIncoming = "FF161A35",
            separator = "33A5AAFF",
        ),
    ),
)

internal class DemoProtocol(
    private val context: Context,
    private val chatStore: ChatStore,
    private val seeder: DemoSeeder,
    private val scope: CoroutineScope,
) : ProtocolApi {
    private val demoNotes = mutableListOf<JSONObject>()
    private var demoNotesSeeded = false
    private val olderPagesServed = mutableSetOf<String>()
    private val olderInboxServed = mutableSetOf<String>()
    private val activeThemesByLongId = mutableMapOf<String, String>()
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
            val activeNowFbids = listOf("demo_maya", "demo_dev").mapNotNull { threadId ->
                seeder.otherPeople(threadId).firstOrNull()?.fbid
            }
            val recentMinutesFbid = seeder.otherPeople("demo_sofia").firstOrNull()?.fbid
            val recentHoursFbid = seeder.otherPeople("demo_noah").firstOrNull()?.fbid
            while (true) {
                val nowSeconds = System.currentTimeMillis() / 1_000
                activeNowFbids.forEach { fbid ->
                    RealtimeBus.publish(
                        RealtimeEvent(
                            type = "presence",
                            participantFbid = fbid,
                            presenceStatus = 2,
                            lastActiveSeconds = nowSeconds,
                        ),
                    )
                }
                recentMinutesFbid?.let { fbid ->
                    RealtimeBus.publish(
                        RealtimeEvent(
                            type = "presence",
                            participantFbid = fbid,
                            presenceStatus = 0,
                            lastActiveSeconds = nowSeconds - 12 * 60,
                        ),
                    )
                }
                recentHoursFbid?.let { fbid ->
                    RealtimeBus.publish(
                        RealtimeEvent(
                            type = "presence",
                            participantFbid = fbid,
                            presenceStatus = 0,
                            lastActiveSeconds = nowSeconds - 3 * 3_600,
                        ),
                    )
                }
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

    override suspend fun loadFolder(folder: String, cursor: String): JSONObject {
        if (cursor.isNotBlank()) {
            return JSONObject()
                .put("folder", folder.trim().uppercase())
                .put("threads", JSONArray())
                .put("has_next_page", false)
                .put("end_cursor", "")
        }
        return seeder.folderPage(folder)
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
            .put("blocking", seeder.isBlocked(person.fbid))
            .put("is_restricted", person.restricted)
    }

    override suspend fun setUserBlocked(igId: String, blocked: Boolean): JSONObject {
        val person = seeder.personForIgId(igId)
            ?: throw IllegalArgumentException("unknown demo account $igId")
        seeder.setBlocked(person.fbid, blocked)
        if (blocked) {
            seeder.threadForPerson(person.fbid)?.let { seeder.deleteThread(it) }
        }
        return JSONObject()
            .put("protocol_version", "1")
            .put("ig_id", person.fbid.toString())
            .put("blocked", blocked)
    }

    override suspend fun loadNotesTray(): JSONObject {
        seededDemoNotes()
        return JSONObject()
            .put("protocol_version", "1")
            .put("items", JSONArray(demoNotes))
    }

    override suspend fun transcribeAudio(attachmentFbid: String): String {
        delay(600)
        return "Hi! I just got your voice message. Let's catch up tonight."
    }

    override suspend fun createNote(text: String): JSONObject {
        val viewer = seeder.personForFbid(DemoData.viewerFbid)
        val author = viewer?.let(::demoAuthorJson) ?: JSONObject()
            .put("ig_id", DemoData.viewerFbid.toString())
            .put("fbid", DemoData.viewerFbid)
            .put("username", "alex.rivera")
            .put("name", "Alex Rivera")
            .put("is_viewer", true)
        val note = JSONObject()
            .put("tray_item_id", OWN_DEMO_NOTE_ID)
            .put("type", "note")
            .put("text", text.trim())
            .put("audience", 0)
            .put("note_style", 0)
            .put("is_emoji_only", false)
            .put("created_at_ms", System.currentTimeMillis())
            .put("author", author)
        seededDemoNotes()
        demoNotes.removeAll { it.optBoolean("is_own_demo_note") }
        note.put("is_own_demo_note", true)
        demoNotes += note
        return note
    }

    override suspend fun deleteNote(trayItemId: String): JSONObject {
        seededDemoNotes()
        demoNotes.removeAll { it.optString("tray_item_id") == trayItemId }
        return JSONObject().put("tray_item_id", trayItemId).put("deleted", true)
    }

    override suspend fun replyNote(
        trayItemId: String,
        otherUserIGID: String,
        text: String,
    ): JSONObject = JSONObject()
        .put("tray_item_id", trayItemId)
        .put("other_user_igid", otherUserIGID)
        .put("sent", true)

    private fun demoAuthorJson(person: DemoPerson): JSONObject = JSONObject()
        .put("ig_id", person.fbid.toString())
        .put("fbid", person.fbid)
        .put("username", person.username)
        .put("name", person.name)
        .put("avatar_url", profilePhotoUrl(person))
        .put("is_viewer", person.isViewer)

    private suspend fun seededDemoNotes() {
        if (demoNotesSeeded) return
        demoNotesSeeded = true
        seeder.ensureSeeded()
        seeder.personForFbid(200_000_000_000_001L)?.let { maya ->
            demoNotes += JSONObject()
                .put("tray_item_id", "demo-maya-note")
                .put("type", "note")
                .put("text", "Maya demo note")
                .put("audience", 0)
                .put("note_style", 0)
                .put("created_at_ms", System.currentTimeMillis() - 60_000)
                .put("author", demoAuthorJson(maya))
        }
        seeder.personForFbid(200_000_000_000_002L)?.let { dev ->
            demoNotes += JSONObject()
                .put("tray_item_id", "demo-dev-note")
                .put("type", "note")
                .put("text", "")
                .put("audience", 0)
                .put("note_style", 1)
                .put("created_at_ms", System.currentTimeMillis() - 30_000)
                .put("author", demoAuthorJson(dev))
                .put(
                    "music",
                    JSONObject()
                        .put("title", "Demo Song")
                        .put("artist", "Demo Artist")
                        .put("audio_cluster_id", "demo-cluster")
                        .put("start_time_ms", 0),
                )
        }
        // No seeded own note: the tray's first cell stays in the "Add yours" state.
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
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject {
        scheduleReply(threadId)
        return sentMessage(threadId, text, otid)
            .put("is_forwarded", forwardedFromThreadId.isNotBlank())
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
        forwardedFromThreadId: String,
        forwardedFromOwn: Boolean,
    ): JSONObject {
        scheduleReply(threadId)
        return JSONObject()
            .put("message_id", "demo_sent_${otid.ifBlank { echoCounter.incrementAndGet().toString() }}")
            .put("timestamp_ms", System.currentTimeMillis())
            .put("offline_threading_id", otid)
            .put("is_forwarded", forwardedFromThreadId.isNotBlank())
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

    override suspend fun setMuted(threadId: String, muteSeconds: Int): JSONObject {
        val muted = muteSeconds != 0
        seeder.setMuted(threadId, muted)
        val muteUntilMs = when {
            muteSeconds == 0 -> 0L
            muteSeconds < 0 -> -1L
            else -> System.currentTimeMillis() + muteSeconds * 1_000L
        }
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("mute_seconds", muteSeconds)
            .put("is_muted", muted)
            .put("mute_until_ms", muteUntilMs)
    }

    override suspend fun setPinned(threadId: String, pinned: Boolean): JSONObject {
        seeder.setPinned(threadId, pinned)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("pinned", pinned)
    }

    override suspend fun loadChatThemes(threadFbid: String): JSONObject {
        val longId = runCatching {
            seeder.thread(threadFbid).optJSONObject("thread")?.optString("thread_id")
        }.getOrNull().orEmpty()
        val activeTheme = activeThemesByLongId[longId]?.let { id ->
            demoChatThemes.firstOrNull { it.id == id }
        }
        return JSONObject()
            .put("thread_fbid", threadFbid)
            .put(
                "themes",
                JSONArray().apply {
                    demoChatThemes.forEach { theme ->
                        put(
                            JSONObject()
                                .put("id", theme.id)
                                .put("name", theme.name)
                                .put("subtitle", theme.subtitle)
                                .put("gradient_colors", JSONArray(theme.light.gradientColors))
                                .put(
                                    "alternative_themes",
                                    JSONArray().put(
                                        JSONObject().put(
                                            "gradient_colors",
                                            JSONArray(theme.dark.gradientColors),
                                        ),
                                    ),
                                ),
                        )
                    }
                },
            )
            .put("theme_data", activeTheme?.let(::demoThemeData) ?: JSONObject.NULL)
    }

    override suspend fun setChatTheme(threadIgid: String, themeId: String): JSONObject {
        val theme = demoChatThemes.firstOrNull { it.id == themeId }
        if (theme != null) {
            activeThemesByLongId[threadIgid] = theme.id
        } else {
            activeThemesByLongId.remove(threadIgid)
        }
        return JSONObject()
            .put("thread_fbid", threadIgid)
            .put("theme_data", theme?.let(::demoThemeData) ?: JSONObject.NULL)
    }

    override suspend fun clearChatTheme(threadIgid: String): JSONObject {
        activeThemesByLongId.remove(threadIgid)
        return JSONObject().put("thread_fbid", threadIgid).put("theme_data", JSONObject.NULL)
    }

    private fun demoThemeData(theme: DemoChatTheme): JSONObject =
        demoThemeVariantJson(theme.id, theme.light).put(
            "alternative_themes",
            JSONArray().put(demoThemeVariantJson(theme.id, theme.dark)),
        )

    private fun demoThemeVariantJson(themeId: String, variant: DemoChatThemeVariant): JSONObject =
        JSONObject()
            .put("theme_id", themeId)
            .put("app_color_mode", variant.appColorMode)
            .put("fallback_color", variant.accent)
            .put("gradient_colors", JSONArray(variant.gradientColors))
            .put("bottom_gradient_color", variant.gradientColors.last())
            .put("thread_background_color", variant.threadBackground)
            .put("incoming_message_bubble_color", variant.incomingBubble)
            .put("inbound_message_text_color", variant.incomingText)
            .put("outbound_message_text_color", variant.outgoingText)
            .put("secondary_text_color", variant.secondaryText)
            .put("navigation_bar_color", variant.navBar)
            .put("navigation_bar_title_color", variant.navBarTitle)
            .put("navigation_bar_subtitle_color", variant.navBarSubtitle)
            .put("navigation_bar_icon_color", variant.navBarIcon)
            .put("solid_composer_background_color", variant.composerBackground)
            .put("composer_input_background_color", variant.composerInput)
            .put("composer_placeholder_text_color", variant.composerPlaceholder)
            .put("composer_secondary_button_color", variant.composerSecondaryButton)
            .put("composer_send_button_colors", JSONArray(variant.sendButtonColors))
            .put("emphasized_action_color", variant.accent)
            .put("emphasis_colors", JSONArray(listOf(variant.accent)))
            .put("reaction_pill_color", variant.reactionPill)
            .put("quoted_incoming_message_bubble_color", variant.quotedIncoming)
            .put("solid_separator_color", variant.separator)

    override suspend fun deleteThread(threadId: String, markAsSpam: Boolean): JSONObject {
        seeder.deleteThread(threadId)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("mark_as_spam", markAsSpam)
    }

    override suspend fun acceptMessageRequest(threadId: String): JSONObject {
        seeder.acceptMessageRequest(threadId)
        return JSONObject()
            .put("protocol_version", "1")
            .put("thread_id", threadId)
            .put("folder", "PRIMARY")
            .put("system_folder", "INBOX")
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

    /** Updates a demo thread's mute state through the same path a `thread.mute` delta uses. */
    suspend fun simulateThreadMute(threadId: String, isMuted: Boolean) {
        seeder.setMuted(threadId, isMuted)
        chatStore.updateMuted(threadId, isMuted)
        RealtimeBus.publish(
            RealtimeEvent(type = "thread.mute", threadId = threadId, isMuted = isMuted),
        )
    }

    /** Updates a demo thread's pin state through the same path a `thread.pin` delta uses. */
    suspend fun simulateThreadPin(threadId: String, isPinned: Boolean) {
        seeder.setPinned(threadId, isPinned)
        chatStore.updatePinned(threadId, isPinned)
        RealtimeBus.publish(
            RealtimeEvent(type = "thread.pin", threadId = threadId, isPinned = isPinned),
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
        if (media.isReel || media.isStory) return "clip.mp4"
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
