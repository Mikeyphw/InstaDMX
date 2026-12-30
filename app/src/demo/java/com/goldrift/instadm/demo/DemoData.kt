package com.goldrift.instadm.demo

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sin

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR
private const val ASSET = "file:///android_asset/demo/"

/** Bundled photos used as fictional profile pictures; no CDN is reached. */
private val PROFILE_PHOTOS = listOf(
    "terrace.jpg",
    "studio.jpg",
    "street.jpg",
    "post_cover.jpg",
    "reel_cover.jpg",
)

/** Offline profile photo for a fictional account, stable across reseeds. */
internal fun profilePhotoUrl(person: DemoPerson): String =
    ASSET + PROFILE_PHOTOS[Math.floorMod(person.fbid.hashCode(), PROFILE_PHOTOS.size)]

/** Cursor the demo inbox reports for its second page. */
private const val OLDER_INBOX_CURSOR = "demo-inbox-older"

/** A fictional person in the demo dataset. */
internal data class DemoPerson(
    val fbid: Long,
    val name: String,
    val username: String,
    val isViewer: Boolean = false,
    val verified: Boolean = false,
    val following: Boolean = true,
    val blocking: Boolean = false,
    val restricted: Boolean = false,
)

/** Everything the demo backend and seeder need for one process. */
internal class DemoSeed(
    val mailbox: JSONObject,
    /** Second inbox page, served once when the list scrolls past the first. */
    val olderConversations: JSONObject,
    /** Non-inbox folders (`PENDING`, `SPAM`), served by [DemoProtocol.loadFolder]. */
    val folders: Map<String, JSONObject>,
    val fullThreads: Map<String, JSONObject>,
    val metaThreads: Map<String, JSONObject>,
    val olderPages: Map<String, JSONObject>,
    val replies: Map<String, DemoPerson>,
    val others: Map<String, List<DemoPerson>>,
)

private class ThreadSpec(
    val id: String,
    val longId: String,
    val title: String,
    val isGroup: Boolean,
    val participants: List<DemoPerson>,
    /** Chat-specific display names, keyed by participant FBID. */
    val nicknames: Map<Long, String> = emptyMap(),
    val messages: List<JSONObject>,
    val viewerWatermarkMs: Long,
    val otherWatermarkMs: Long,
    /** Per-member watermarks in groups; members missing here use [otherWatermarkMs]. */
    val readBy: Map<Long, Long> = emptyMap(),
    val olderMessages: List<JSONObject> = emptyList(),
    val pinnedMessages: List<JSONObject> = emptyList(),
    val markedUnread: Boolean = false,
    val isMuted: Boolean = false,
    val isPinned: Boolean = false,
    val systemFolder: String = "INBOX",
    val adminIds: List<String> = emptyList(),
) {
    val other: DemoPerson get() = participants.first { !it.isViewer }
    val lastActivityMs: Long get() = messages.lastOrNull()?.getLong("timestamp_ms") ?: 0L
}

/** Fictional conversations and generated media, with no real account data. */
internal object DemoData {
    private const val VIEWER_FBID = 900_000_000_000_001L

    private val viewer = DemoPerson(VIEWER_FBID, "Alex Rivera", "alex.rivera", isViewer = true)

    /** The demo account whose session the UI acts as. */
    internal val viewerFbid: Long get() = VIEWER_FBID
    private val maya = DemoPerson(
        200_000_000_000_001L, "Maya Chen", "maya.chen", verified = true,
    )
    private val dev = DemoPerson(200_000_000_000_002L, "Dev Patel", "dev.patel")
    private val sofia = DemoPerson(
        200_000_000_000_003L,
        "Sofia Rossi",
        "sofia.rossi",
        following = false,
        restricted = true,
    )
    private val priya = DemoPerson(200_000_000_000_004L, "Priya Raman", "priya.raman")
    private val marcus = DemoPerson(200_000_000_000_005L, "Marcus Lee", "marcus.lee")
    private val noah = DemoPerson(
        200_000_000_000_006L, "Noah Kim", "noah.kim", following = false, blocking = true,
    )
    private val elena = DemoPerson(200_000_000_000_007L, "Elena Duarte", "elena.duarte")
    private val hana = DemoPerson(
        200_000_000_000_008L, "Hana Sato", "hana.sato", following = false,
    )
    private val omar = DemoPerson(
        200_000_000_000_009L, "Omar Haddad", "omar.haddad", following = false,
    )
    private val promoBot = DemoPerson(
        200_000_000_000_010L, "Boost Reach Studio", "boost.reach.studio", following = false,
    )
    private val blockedAccount = DemoPerson(
        200_000_000_000_011L, "Tessa Brooks", "tessa.brooks", following = false,
    )

    /** Accounts already blocked when the demo starts, shown in the account menu. */
    val initiallyBlocked = listOf(blockedAccount)

    /** Accounts the demo can find in search without having a conversation yet. */
    val searchOnly = listOf(
        blockedAccount,
        DemoPerson(200_000_000_000_101L, "Jo Whitfield", "jo.whitfield"),
        DemoPerson(200_000_000_000_102L, "Nadia Cruz", "nadia.cruz"),
    )

    /** A thread with no messages, created when the demo messages a new account. */
    fun newThread(threadId: String, person: DemoPerson): JSONObject = JSONObject()
        .put(
            "thread",
            meta(
                ThreadSpec(
                    id = threadId,
                    longId = "17${person.fbid}",
                    title = person.name,
                    isGroup = false,
                    participants = listOf(viewer, person),
                    messages = emptyList(),
                    viewerWatermarkMs = 0,
                    otherWatermarkMs = 0,
                ),
            ),
        )
        .put("messages", JSONArray())
        .put("has_more_older", false)
        .put("oldest_cursor", "")

    /** A group created from the demo picker, with the viewer as its only admin. */
    fun newGroup(
        threadId: String,
        title: String,
        people: List<DemoPerson>,
    ): JSONObject {
        val members = people.filterNot { it.isViewer }
        val spec = ThreadSpec(
            id = threadId,
            longId = "17${threadId.hashCode().toLong().let { if (it < 0) -it else it }}",
            title = title.ifBlank { members.joinToString(", ") { it.name } },
            isGroup = true,
            participants = listOf(viewer) + members,
            messages = emptyList(),
            viewerWatermarkMs = 0,
            otherWatermarkMs = 0,
            adminIds = listOf(viewer.fbid.toString()),
        )
        return JSONObject()
            .put("thread", meta(spec))
            .put("messages", JSONArray())
            .put("has_more_older", false)
            .put("oldest_cursor", "")
            .applyAdminInfo(spec)
    }

    fun build(now: Long): DemoSeed {
        val specs = listOf(
            mayaThread(now),
            designThread(now),
            devThread(now),
            sofiaThread(now),
            supperThread(now),
            noahThread(now),
        )
        // Only reachable through the older inbox page, so the demo exercises
        // the scroll-to-load path.
        val paged = elenaThread(now)
        val pendingSpecs = listOf(hanaRequestThread(now), omarRequestThread(now))
        val spamSpecs = listOf(spamPromoThread(now))
        val allSeededSpecs = specs + pendingSpecs + spamSpecs

        val mailbox = JSONObject()
            .put("viewer", viewerJson())
            .put(
                "threads",
                array(specs.map { spec ->
                    meta(spec).put("last_message", lastMessage(spec.messages.last()))
                }),
            )
            .put("has_next_page", true)
            .put("end_cursor", OLDER_INBOX_CURSOR)

        val folders = mapOf(
            "PENDING" to JSONObject()
                .put("folder", "PENDING")
                .put(
                    "threads",
                    array(pendingSpecs.map { spec ->
                        meta(spec).put("last_message", lastMessage(spec.messages.last()))
                    }),
                )
                .put("has_next_page", false)
                .put("end_cursor", ""),
            "SPAM" to JSONObject()
                .put("folder", "SPAM")
                .put(
                    "threads",
                    array(spamSpecs.map { spec ->
                        meta(spec).put("last_message", lastMessage(spec.messages.last()))
                    }),
                )
                .put("has_next_page", false)
                .put("end_cursor", ""),
        )

        val olderConversations = JSONObject()
            .put(
                "threads",
                array(
                    listOf(
                        meta(paged).put("last_message", lastMessage(paged.messages.last())),
                    ),
                ),
            )
            .put("has_next_page", false)
            .put("end_cursor", "")

        val full = allSeededSpecs.associate { spec ->
            spec.id to JSONObject()
                .put("thread", meta(spec))
                .put("messages", array(spec.messages))
                .put("pinned_messages", array(spec.pinnedMessages))
                .put("read_receipts", receipts(spec))
                .put("has_more_older", spec.olderMessages.isNotEmpty())
                .put("oldest_cursor", olderCursor(spec))
                .applyAdminInfo(spec)
        }
        val metaOnly = allSeededSpecs.associate { spec ->
            spec.id to JSONObject()
                .put("thread", meta(spec))
                .put("messages", JSONArray())
                .put("pinned_messages", array(spec.pinnedMessages))
                .put("has_more_older", spec.olderMessages.isNotEmpty())
                .put("oldest_cursor", olderCursor(spec))
                .applyAdminInfo(spec)
        } + mapOf(
            // The paged-out thread is not in Room yet, so its detail carries
            // the messages that would otherwise come from the seed.
            paged.id to JSONObject()
                .put("thread", meta(paged))
                .put("messages", array(paged.messages))
                .put("read_receipts", receipts(paged))
                .put("has_more_older", false)
                .put("oldest_cursor", ""),
        )
        val older = allSeededSpecs
            .filter { it.olderMessages.isNotEmpty() }
            .associate { spec ->
                spec.id to JSONObject()
                    .put("thread_id", spec.id)
                    .put("messages", array(spec.olderMessages))
                    .put("has_more_older", false)
                    .put("oldest_cursor", "")
            }
        val replies = allSeededSpecs.associate { it.id to it.other } + (paged.id to paged.other)
        val others = allSeededSpecs.associate { it.id to it.participants.filterNot { person -> person.isViewer } } +
            (paged.id to paged.participants.filterNot { person -> person.isViewer })
        return DemoSeed(mailbox, olderConversations, folders, full, metaOnly, older, replies, others)
    }

    private fun hanaRequestThread(now: Long): ThreadSpec {
        val m1 = message(
            "demo_req_hana_1",
            hana,
            now - 35 * MINUTE,
            "Hi! Loved your terrace photo from last week. Do you sell prints?",
        )
        return ThreadSpec(
            id = "demo_req_hana",
            longId = "17000000000000008",
            title = hana.name,
            isGroup = false,
            participants = listOf(viewer, hana),
            messages = listOf(m1),
            viewerWatermarkMs = 0L,
            otherWatermarkMs = now - 35 * MINUTE,
            systemFolder = "PENDING",
        )
    }

    private fun omarRequestThread(now: Long): ThreadSpec {
        val m1 = message(
            "demo_req_omar_1",
            omar,
            now - 4 * HOUR,
            "Hey Alex, Maya passed along your handle. Any studio slots open next week?",
        )
        return ThreadSpec(
            id = "demo_req_omar",
            longId = "17000000000000009",
            title = omar.name,
            isGroup = false,
            participants = listOf(viewer, omar),
            messages = listOf(m1),
            viewerWatermarkMs = 0L,
            otherWatermarkMs = now - 4 * HOUR,
            systemFolder = "PENDING",
        )
    }

    private fun spamPromoThread(now: Long): ThreadSpec {
        val m1 = message(
            "demo_spam_promo_1",
            promoBot,
            now - 2 * DAY,
            "CONGRATS! Reply YES to grow your account by 10x followers overnight.",
        )
        return ThreadSpec(
            id = "demo_spam_promo",
            longId = "17000000000000010",
            title = promoBot.name,
            isGroup = false,
            participants = listOf(viewer, promoBot),
            messages = listOf(m1),
            viewerWatermarkMs = 0L,
            otherWatermarkMs = now - 2 * DAY,
            systemFolder = "SPAM",
        )
    }

    private fun mayaThread(now: Long): ThreadSpec {
        val yesterday = message(
            "demo_maya_1",
            maya,
            now - 27 * HOUR,
            "last night was so fun",
        )
        val again = message(
            "demo_maya_2",
            viewer,
            now - 26 * HOUR,
            "we should do it again soon",
        )
        val tonight = message(
            "demo_maya_3",
            maya,
            now - 95 * MINUTE,
            "hey! are we still on for tonight?",
        )
        val found = message(
            "demo_maya_4",
            viewer,
            now - 90 * MINUTE,
            "absolutely. I found that little place on 5th",
            reply = quote(tonight),
            editedAtMs = now - 88 * MINUTE,
            editHistory = listOf(
                editEntry("absolutely. I found a spot on 4th", now - 90 * MINUTE),
                editEntry("absolutely. I found that spot on 5th", now - 89 * MINUTE),
            ),
        )
        val lights = message(
            "demo_maya_5",
            maya,
            now - 88 * MINUTE,
            "the one with the string lights?",
            reactions = listOf(reaction("😂", viewer, now - 87 * MINUTE)),
        )
        val perfect = message(
            "demo_maya_6",
            viewer,
            now - 85 * MINUTE,
            "that's the one ✨",
            reactions = listOf(reaction("❤️", maya, now - 84 * MINUTE)),
        )
        val terrace = message(
            "demo_maya_7",
            maya,
            now - 80 * MINUTE,
            kind = "image",
            media = listOf(image("terrace.jpg", 1200, 1500)),
            reply = quote(perfect),
        )
        val eight = message(
            "demo_maya_8",
            maya,
            now - 45 * MINUTE,
            "8pm?",
            reply = quote(perfect),
        )
        val pinned = message(
            "demo_maya_admin_1",
            maya,
            now - 40 * MINUTE,
            "Maya pinned a message.",
            kind = "admin",
        )
        val mayaNote = message(
            "demo_maya_note_1",
            maya,
            now - 42 * MINUTE,
            "Maya demo note",
            kind = "note",
        )
        val noteReply = message(
            "demo_maya_12",
            viewer,
            now - 38 * MINUTE,
            "obsessed with this note",
            reply = quote(mayaNote),
        )
        val voice = message(
            "demo_maya_9",
            maya,
            now - 35 * MINUTE,
            kind = "audio",
            media = listOf(audio("voice_note.m4a", 4_200, waveform(34))),
            reply = quote(perfect),
        )
        val voiceAgain = message(
            "demo_maya_11",
            maya,
            now - 34 * MINUTE,
            kind = "audio",
            media = listOf(audio("voice_note.m4a", 5_600, waveform(40))),
            reply = quote(perfect),
        )
        val fire = message(
            "demo_maya_10",
            maya,
            now - 30 * MINUTE,
            "🔥🔥🔥",
            reply = quote(perfect),
        )
        val older = listOf(
            message("demo_maya_old_1", maya, now - 50 * HOUR, "still thinking about that place"),
            message("demo_maya_old_2", viewer, now - 49 * HOUR, "same. next week?"),
        )
        return ThreadSpec(
            id = "demo_maya",
            longId = "17800000000000001",
            title = "Maya Chen",
            isGroup = false,
            isPinned = true,
            participants = listOf(viewer, maya),
            messages = listOf(
                yesterday, again, tonight, found, lights, perfect, terrace, eight, pinned,
                noteReply, voice, voiceAgain, fire,
            ),
            viewerWatermarkMs = now - 50 * MINUTE,
            otherWatermarkMs = now,
            olderMessages = older,
            pinnedMessages = listOf(found, older.first()),
        )
    }

    private fun designThread(now: Long): ThreadSpec {
        val deck = message(
            "demo_design_1",
            dev,
            now - 4 * HOUR,
            "@everyone did you get a chance to look at the deck?",
            mentions = listOf(
                mention(offset = 0, length = 9, type = "everyone", fbid = "demo_design".hashCode().toLong()),
            ),
        )
        val skim = message(
            "demo_design_2",
            viewer,
            now - 210 * MINUTE,
            "@dev.patel skimming it now — the intro slide is great",
            mentions = listOf(
                mention(offset = 0, length = 10, type = "person", fbid = dev.fbid),
            ),
        )
        val heart = message(
            "demo_design_3",
            sofia,
            now - 3 * HOUR,
            kind = "sticker",
            media = listOf(sticker("sticker_heart.webp", "heart sticker")),
            reply = quote(deck),
        )
        val palette = message(
            "demo_design_4",
            maya,
            now - 150 * MINUTE,
            "the new palette is 🔥",
            reactions = listOf(
                reaction("👍", dev, now - 149 * MINUTE),
                reaction("😮", sofia, now - 148 * MINUTE),
                reaction("❤️", viewer, now - 147 * MINUTE),
            ),
            isForwarded = true,
        )
        val confetti = message(
            "demo_design_5",
            dev,
            now - 2 * HOUR,
            kind = "gif",
            media = listOf(gif("confetti.mp4", "post_cover.jpg", 480, 480)),
        )
        val added = message(
            "demo_design_admin_1",
            maya,
            now - 145 * MINUTE,
            "Maya added Sofia to the group.",
            kind = "admin",
        )
        val call = message(
            "demo_design_admin_2",
            dev,
            now - 140 * MINUTE,
            "Dev started a video call.",
            kind = "call",
        )
        val wrap = message(
            "demo_design_6",
            viewer,
            now - 110 * MINUTE,
            "sounds good, I'll bring the deck",
        )
        return ThreadSpec(
            id = "demo_design",
            longId = "17800000000000002",
            title = "Design crew",
            isGroup = true,
            participants = listOf(viewer, maya, dev, sofia),
            nicknames = mapOf(dev.fbid to "Deck Dad"),
            messages = listOf(deck, skim, heart, palette, added, call, confetti, wrap),
            viewerWatermarkMs = now - 200 * MINUTE,
            otherWatermarkMs = now,
            readBy = mapOf(
                maya.fbid to now,
                dev.fbid to now,
                sofia.fbid to now - 180 * MINUTE,
            ),
            adminIds = listOf(viewer.fbid.toString(), maya.fbid.toString()),
        )
    }

    private fun devThread(now: Long): ThreadSpec {
        val shots = message(
            "demo_dev_1",
            viewer,
            now - 6 * HOUR,
            "here are the shots from the shoot",
            kind = "image",
            media = listOf(
                image("studio.jpg", 1200, 900),
                image("street.jpg", 1200, 1600),
            ),
        )
        val great = message(
            "demo_dev_2",
            dev,
            now - 330 * MINUTE,
            "these are great, the light is perfect",
        )
        val clip = message(
            "demo_dev_3",
            dev,
            now - 5 * HOUR,
            kind = "video",
            media = listOf(video("clip.mp4", "street.jpg", 720, 1280, 5_000)),
        )
        val vibe = message(
            "demo_dev_4",
            viewer,
            now - 270 * MINUTE,
            "this is the vibe",
            kind = "reel",
            media = listOf(
                reel(
                    "reel_cover.jpg",
                    "DEMO123",
                    "demo_reel_1",
                    1080,
                    1920,
                    title = "maya.chen",
                    subtitle = "the light at the end is unreal",
                ),
            ),
            reply = quote(great),
        )
        val sharedPost = message(
            "demo_dev_4b",
            dev,
            now - 260 * MINUTE,
            kind = "post",
            media = listOf(post("post_cover.jpg", "DEMOPOST1", "demo_post_1", 1200, 900)),
        )
        val sharedStory = message(
            "demo_dev_4c",
            dev,
            now - 255 * MINUTE,
            kind = "story",
            media = listOf(story("street.jpg", "demo_story_1", "demo_story_reel_1", 1080, 1920)),
        )
        val once = message(
            "demo_dev_5",
            dev,
            now - 4 * HOUR,
            kind = "image",
            media = listOf(
                JSONObject()
                    .put("type", "image")
                    .put("view_once", true)
                    .put("view_mode", "viewed"),
            ),
            reply = quote(great),
        )
        val replayable = message(
            "demo_dev_replay",
            dev,
            now - 235 * MINUTE,
            kind = "video",
            media = listOf(JSONObject().put("type", "video").put("view_once", true).put("view_mode", "replayed")),
        )
        val more = message(
            "demo_dev_6",
            viewer,
            now - 228 * MINUTE,
            "more coming tonight",
        )
        val song = message(
            "demo_dev_7",
            dev,
            now - 210 * MINUTE,
            kind = "music",
            media = listOf(music("Night Drive", "Demo Artist", "studio.jpg", "voice_note.m4a")),
            reply = quote(great),
        )
        val here = message(
            "demo_dev_8",
            dev,
            now - 190 * MINUTE,
            kind = "link",
            media = listOf(location(12.34, 56.78, "map.png")),
            reply = quote(great),
        )
        val shotList = message(
            "demo_dev_9",
            viewer,
            now - 150 * MINUTE,
            kind = "link",
            media = listOf(link("https://example.com/shot-list", "terrace.jpg", 1200, 800)),
        )
        val moodboard = message(
            "demo_dev_10",
            viewer,
            now - 149 * MINUTE,
            kind = "link",
            media = listOf(link("https://example.com/moodboard", "post_cover.jpg", 1200, 900)),
        )
        return ThreadSpec(
            id = "demo_dev",
            longId = "17800000000000003",
            title = "Dev Patel",
            isGroup = false,
            participants = listOf(viewer, dev),
            messages = listOf(
                shots,
                great,
                clip,
                vibe,
                sharedPost,
                sharedStory,
                once,
                replayable,
                more,
                song,
                here,
                shotList,
                moodboard,
            ),
            viewerWatermarkMs = now,
            otherWatermarkMs = now,
        )
    }

    private fun sofiaThread(now: Long): ThreadSpec {
        val photos = message(
            "demo_sofia_1",
            sofia,
            now - 28 * HOUR,
            "the photos came out so good 📸",
        )
        val notes = message(
            "demo_sofia_2",
            viewer,
            now - 27 * HOUR,
            "design notes for the launch",
            kind = "link",
            media = listOf(link("https://example.com/design-notes", "post_cover.jpg", 1200, 800)),
            reply = quote(photos),
        )
        val thanks = message(
            "demo_sofia_3",
            viewer,
            now - 26 * HOUR,
            "you're the best",
        )
        val voice = message(
            "demo_sofia_4",
            sofia,
            now - 1450 * MINUTE,
            kind = "audio",
            media = listOf(audio("voice_note.m4a", 6_200, waveform(46))),
        )
        return ThreadSpec(
            id = "demo_sofia",
            longId = "17800000000000004",
            title = "Sofia Rossi",
            isGroup = false,
            participants = listOf(viewer, sofia),
            messages = listOf(photos, notes, thanks, voice),
            viewerWatermarkMs = now - 1470 * MINUTE,
            otherWatermarkMs = now,
        )
    }

    private fun supperThread(now: Long): ThreadSpec {
        val table = message(
            "demo_supper_1",
            priya,
            now - 52 * HOUR,
            "table for six on friday?",
        )
        val booked = message(
            "demo_supper_2",
            viewer,
            now - 51 * HOUR,
            "booked it",
        )
        val dessert = message(
            "demo_supper_3",
            marcus,
            now - 50 * HOUR,
            "I'll bring dessert",
        )
        return ThreadSpec(
            id = "demo_supper",
            longId = "17800000000000005",
            title = "Supper club",
            isGroup = true,
            participants = listOf(viewer, priya, marcus),
            messages = listOf(table, booked, dessert),
            viewerWatermarkMs = now - 3030 * MINUTE,
            otherWatermarkMs = now,
            markedUnread = true,
            isMuted = true,
            adminIds = listOf(priya.fbid.toString()),
        )
    }

    private fun noahThread(now: Long): ThreadSpec {
        val files = message(
            "demo_noah_1",
            noah,
            now - 4 * DAY,
            "sent you the files",
        )
        val thanks = message(
            "demo_noah_2",
            viewer,
            now - 4 * DAY + 5 * MINUTE,
            "got them, thanks!",
        )
        return ThreadSpec(
            id = "demo_noah",
            longId = "17800000000000006",
            title = "Noah Kim",
            isGroup = false,
            participants = listOf(viewer, noah),
            messages = listOf(files, thanks),
            viewerWatermarkMs = now,
            otherWatermarkMs = now,
        )
    }

    private fun elenaThread(now: Long): ThreadSpec {
        val address = message(
            "demo_elena_1",
            elena,
            now - 12 * DAY,
            "still at the same address?",
        )
        val sent = message(
            "demo_elena_2",
            viewer,
            now - 12 * DAY + 20 * MINUTE,
            "yes — sending it over tonight",
        )
        return ThreadSpec(
            id = "demo_elena",
            longId = "17800000000000007",
            title = "Elena Duarte",
            isGroup = false,
            participants = listOf(viewer, elena),
            messages = listOf(address, sent),
            viewerWatermarkMs = now,
            otherWatermarkMs = now,
        )
    }

    private fun meta(spec: ThreadSpec): JSONObject {
        val directNickname = if (spec.isGroup) {
            ""
        } else {
            spec.participants.firstOrNull { !it.isViewer }?.let { spec.nicknames[it.fbid] }.orEmpty()
        }
        return JSONObject()
            .put("id", spec.id)
            .put("thread_id", spec.longId)
            .put("thread_fbid", spec.id)
            .put("thread_key", spec.id.hashCode().toLong())
            .put("subtype", if (spec.isGroup) "IG_GROUP" else "IG_ONLY_ONE_TO_ONE")
            .put("is_group", spec.isGroup)
            .put("title", directNickname.ifBlank { spec.title })
            .put("avatar_url", "")
            .put(
                "participants",
                array(spec.participants.map { person -> personJson(person, spec.nicknames[person.fbid].orEmpty()) }),
            )
            .put("folder", "PRIMARY")
            .put("system_folder", spec.systemFolder)
            .put("marked_as_unread", spec.markedUnread)
            .put("is_muted", spec.isMuted)
            .put("is_pinned", spec.isPinned)
            .put("last_activity_ms", spec.lastActivityMs)
    }

    private fun JSONObject.applyAdminInfo(spec: ThreadSpec): JSONObject = apply {
        if (spec.adminIds.isNotEmpty()) {
            put("admin_user_ids", JSONArray().apply { spec.adminIds.forEach(::put) })
            put("viewer_is_admin", VIEWER_FBID.toString() in spec.adminIds)
        }
    }

    private fun receipts(spec: ThreadSpec): JSONArray = JSONArray().apply {
        if (spec.viewerWatermarkMs > 0) {
            put(
                JSONObject()
                    .put("participant_fbid", VIEWER_FBID)
                    .put("watermark_ms", spec.viewerWatermarkMs)
                    .put("from_viewer", true),
            )
        }
        for (person in spec.participants.filterNot { it.isViewer }) {
            val watermark = spec.readBy[person.fbid] ?: spec.otherWatermarkMs
            if (watermark > 0) {
                put(
                    JSONObject()
                        .put("participant_fbid", person.fbid)
                        .put("watermark_ms", watermark),
                )
            }
        }
    }

    private fun olderCursor(spec: ThreadSpec): String =
        if (spec.olderMessages.isEmpty()) "" else "demo-older-${spec.id}"

    private fun viewerJson(): JSONObject = personJson(viewer)
        .put("ig_id", VIEWER_FBID.toString())

    private fun personJson(person: DemoPerson, nickname: String = ""): JSONObject = JSONObject()
        .put("ig_id", person.fbid.toString())
        .put("fbid", person.fbid)
        .put("username", person.username)
        .put("name", person.name)
        .put("nickname", nickname)
        .put("avatar_url", profilePhotoUrl(person))
        .put("is_viewer", person.isViewer)

    private fun lastMessage(message: JSONObject): JSONObject = JSONObject()
        .put("id", message.getString("id"))
        .put("timestamp_ms", message.getLong("timestamp_ms"))
        .put("text", message.optString("text"))
        .put("kind", message.optString("kind"))
        .put("is_from_viewer", message.optBoolean("is_from_viewer"))
        .put("sender_fbid", message.optLong("sender_fbid"))

    private fun message(
        id: String,
        sender: DemoPerson,
        timestampMs: Long,
        text: String = "",
        kind: String = "text",
        media: List<JSONObject> = emptyList(),
        reactions: List<JSONObject> = emptyList(),
        mentions: List<JSONObject> = emptyList(),
        reply: JSONObject? = null,
        editedAtMs: Long = 0L,
        editHistory: List<JSONObject> = emptyList(),
        isForwarded: Boolean = false,
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("offline_threading_id", id)
        .put("sender_fbid", sender.fbid)
        .put("sender_name", sender.name)
        .put("is_from_viewer", sender.isViewer)
        .put("timestamp_ms", timestampMs)
        .put("kind", kind)
        .put("text", text)
        .put("seen", sender.isViewer)
        .put("media_count", media.size)
        .apply {
            if (media.isNotEmpty()) put("media", array(media))
            if (reactions.isNotEmpty()) put("reactions", array(reactions))
            if (mentions.isNotEmpty()) put("mentions", array(mentions))
            reply?.let { put("replied_to_message", it) }
            if (editedAtMs > 0L) put("edited_at_ms", editedAtMs)
            if (editHistory.isNotEmpty()) put("edit_history", array(editHistory))
            if (isForwarded) put("is_forwarded", true)
        }

    private fun editEntry(text: String, timestampMs: Long): JSONObject = JSONObject()
        .put("text", text)
        .put("timestamp_ms", timestampMs)

    private fun mention(
        offset: Int,
        length: Int,
        type: String,
        fbid: Long,
    ): JSONObject = JSONObject()
        .put("offset", offset)
        .put("length", length)
        .put("type", type)
        .put("fbid", fbid)

    private fun quote(message: JSONObject): JSONObject = JSONObject()
        .put("id", message.getString("id"))
        .put("text", message.optString("text"))
        .put("sender_name", message.optString("sender_name"))
        .put("is_from_viewer", message.optBoolean("is_from_viewer"))
        .put("kind", message.optString("kind"))
        .put("media_count", message.optInt("media_count"))

    private fun reaction(emoji: String, sender: DemoPerson, at: Long): JSONObject = JSONObject()
        .put("emoji", emoji)
        .put("sender_fbid", sender.fbid)
        .put("is_from_viewer", sender.isViewer)
        .put("timestamp_ms", at)

    private fun image(name: String, width: Int, height: Int): JSONObject = JSONObject()
        .put("type", "image")
        .put("url", ASSET + name)
        .put("preview_url", ASSET + name)
        .put("width", width)
        .put("height", height)

    private fun video(
        name: String,
        preview: String,
        width: Int,
        height: Int,
        durationMs: Int,
    ): JSONObject = JSONObject()
        .put("type", "video")
        .put("url", ASSET + name)
        .put("preview_url", ASSET + preview)
        .put("width", width)
        .put("height", height)
        .put("duration_ms", durationMs)

    private fun gif(name: String, preview: String, width: Int, height: Int): JSONObject = JSONObject()
        .put("type", "gif")
        .put("url", ASSET + name)
        .put("preview_url", ASSET + preview)
        .put("width", width)
        .put("height", height)

    private fun sticker(name: String, alt: String): JSONObject = JSONObject()
        .put("type", "sticker")
        .put("url", ASSET + name)
        .put("preview_url", ASSET + name)
        .put("alt_text", alt)

    private fun audio(name: String, durationMs: Int, waveform: JSONArray): JSONObject = JSONObject()
        .put("type", "audio")
        .put("url", ASSET + name)
        .put("attachment_fbid", "demo_audio_$durationMs")
        .put("duration_ms", durationMs)
        .put("waveform", waveform)

    private fun reel(
        cover: String,
        shortcode: String,
        targetId: String,
        width: Int,
        height: Int,
        title: String = "",
        subtitle: String = "",
    ): JSONObject = JSONObject()
        .put("type", "reel")
        .put("preview_url", ASSET + cover)
        .put("width", width)
        .put("height", height)
        .put("shortcode", shortcode)
        .put("target_id", targetId)
        .apply {
            if (title.isNotBlank()) put("title", title)
            if (subtitle.isNotBlank()) put("subtitle", subtitle)
        }

    private fun post(
        cover: String,
        shortcode: String,
        targetId: String,
        width: Int,
        height: Int,
    ): JSONObject = JSONObject()
        .put("type", "post")
        .put("preview_url", ASSET + cover)
        .put("width", width)
        .put("height", height)
        .put("shortcode", shortcode)
        .put("target_id", targetId)
        .put("target_url", "https://www.instagram.com/p/$shortcode/")

    private fun story(
        cover: String,
        targetId: String,
        reelId: String,
        width: Int,
        height: Int,
    ): JSONObject = JSONObject()
        .put("type", "story")
        .put("preview_url", ASSET + cover)
        .put("width", width)
        .put("height", height)
        .put("target_id", targetId)
        .put("target_url", "https://www.instagram.com/stories/dev.patel/$targetId/?reel_id=$reelId")

    private fun link(url: String, cover: String, width: Int, height: Int): JSONObject = JSONObject()
        .put("type", "link")
        .put("url", url)
        .put("target_url", url)
        .put("preview_url", ASSET + cover)
        .put("width", width)
        .put("height", height)

    // No target_url: the demo must never open a browser from the artist line.
    private fun music(title: String, artist: String, artwork: String, audio: String): JSONObject =
        JSONObject()
            .put("type", "music")
            .put("url", ASSET + audio)
            .put("preview_url", ASSET + artwork)
            .put("title", title)
            .put("subtitle", artist)

    // Coordinates are fictional, so the demo pin never points at a real place.
    private fun location(latitude: Double, longitude: Double, map: String): JSONObject {
        val url = "instagram://live_location/?latitude=$latitude&longitude=$longitude" +
            "&session_id=demo"
        return JSONObject()
            .put("type", "link")
            .put("url", url)
            .put("target_url", url)
            .put("preview_url", ASSET + map)
            .put("width", 545)
            .put("height", 280)
    }

    private fun waveform(points: Int): JSONArray = JSONArray().apply {
        repeat(points) { index ->
            put(0.22 + (sin(index * 0.62) + 1.0) * 0.32)
        }
    }

    private fun array(items: List<JSONObject>): JSONArray = JSONArray().apply {
        items.forEach(::put)
    }
}
