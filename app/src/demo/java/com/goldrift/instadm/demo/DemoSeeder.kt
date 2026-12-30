package com.goldrift.instadm.demo

import com.goldrift.instadm.data.ChatStore
import com.goldrift.instadm.data.db.BlockedUserEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Builds the demo database once per process. The seeder is the single source
 * for both Room and the fake protocol, so an inbox refresh and a thread open
 * always describe the same conversations.
 */
internal class DemoSeeder(private val chatStore: ChatStore) {
    private val mutex = Mutex()
    private var seed: DemoSeed? = null

    /** Threads the demo created on demand for a search result, by thread ID. */
    private val created = mutableMapOf<String, DemoPerson>()

    /** Groups the demo created on demand, with the members picked for each. */
    private val createdGroups = mutableMapOf<String, JSONObject>()
    private val createdGroupMembers = mutableMapOf<String, List<DemoPerson>>()
    private val blockedFbids = mutableSetOf<Long>()
    private var groupCounter = 0

    suspend fun reset() {
        mutex.withLock {
            created.clear()
            createdGroups.clear()
            createdGroupMembers.clear()
            blockedFbids.clear()
            groupCounter = 0
            chatStore.clear()
            seedLocked()
        }
    }

    suspend fun ensureSeeded() {
        if (seed != null) return
        mutex.withLock {
            if (seed == null) {
                chatStore.clear()
                seedLocked()
            }
        }
    }

    suspend fun mailbox(): JSONObject {
        ensureSeeded()
        return checkNotNull(seed).mailbox
    }

    suspend fun olderConversations(): JSONObject {
        ensureSeeded()
        return checkNotNull(seed).olderConversations
    }

    suspend fun folderPage(folder: String): JSONObject {
        ensureSeeded()
        val key = folder.trim().uppercase()
        return checkNotNull(seed).folders[key]
            ?: JSONObject()
                .put("folder", key)
                .put("threads", org.json.JSONArray())
                .put("has_next_page", false)
                .put("end_cursor", "")
    }

    suspend fun thread(threadId: String): JSONObject {
        ensureSeeded()
        return createdGroups[threadId]
            ?: checkNotNull(seed).metaThreads[threadId]
            ?: throw IllegalArgumentException("unknown demo thread $threadId")
    }

    suspend fun olderPage(threadId: String): JSONObject? {
        ensureSeeded()
        return checkNotNull(seed).olderPages[threadId]
    }

    suspend fun replyPerson(threadId: String): DemoPerson? {
        ensureSeeded()
        return created[threadId]
            ?: createdGroupMembers[threadId]?.firstOrNull()
            ?: checkNotNull(seed).replies[threadId]
    }

    /** Other members of a thread, in participant order. */
    suspend fun otherPeople(threadId: String): List<DemoPerson> {
        ensureSeeded()
        return created[threadId]?.let { listOf(it) }
            ?: createdGroupMembers[threadId]
            ?: checkNotNull(seed).others[threadId].orEmpty()
    }

    /** Demo accounts matching [query], for the offline search screen. */
    suspend fun searchUsers(query: String): List<DemoPerson> {
        ensureSeeded()
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return (checkNotNull(seed).others.values.flatten() + DemoData.searchOnly)
            .filter { person ->
                person.name.lowercase().contains(needle) ||
                    person.username.lowercase().contains(needle)
            }
            .distinctBy { it.fbid }
            .sortedBy { it.name }
    }

    /** The demo direct thread that lists [fbid] as a participant, if any. */
    suspend fun threadForPerson(fbid: Long): String? {
        ensureSeeded()
        val seed = checkNotNull(seed)
        return seed.others.entries
            .firstOrNull { (threadId, people) ->
                seed.metaThreads[threadId]?.optBoolean("is_group") == false &&
                    people.any { person -> person.fbid == fbid }
            }
            ?.key
    }

    /** A search result, whether or not the demo already has a conversation. */
    suspend fun personForFbid(fbid: Long): DemoPerson? {
        ensureSeeded()
        return (checkNotNull(seed).others.values.flatten() + DemoData.searchOnly)
            .firstOrNull { it.fbid == fbid }
    }

    /** Looks up a fictional account by the IG ID used in membership calls. */
    suspend fun personForIgId(igId: String): DemoPerson? {
        val fbid = igId.trim().toLongOrNull() ?: return null
        return personForFbid(fbid)
    }

    /** Creates the thread for a first message to an account the demo has not messaged. */
    suspend fun createThread(person: DemoPerson): String {
        ensureSeeded()
        val threadId = "demo_new_${person.username}"
        chatStore.ingestThread(DemoData.newThread(threadId, person))
        created[threadId] = person
        return threadId
    }

    /** Creates an offline group and lists it in the demo mailbox. */
    suspend fun createGroup(title: String, people: List<DemoPerson>): String {
        ensureSeeded()
        val threadId = "demo_group_${++groupCounter}"
        val group = DemoData.newGroup(threadId, title, people)
        createdGroups[threadId] = group
        createdGroupMembers[threadId] = people.filterNot { it.isViewer }
        mutex.withLock {
            val current = seed ?: return threadId
            val threads = current.mailbox.optJSONArray("threads") ?: org.json.JSONArray().also {
                current.mailbox.put("threads", it)
            }
            threads.put(group.getJSONObject("thread"))
        }
        return threadId
    }

    /** Applies a name change to the demo snapshots that later refreshes read. */
    suspend fun renameGroup(threadId: String, title: String) {
        if (threadId.isBlank() || title.isBlank()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            updateThreadField(current.metaThreads[threadId]?.optJSONObject("thread"), "title", title)
            updateThreadField(findMailboxThread(current.mailbox, threadId), "title", title)
            updateThreadField(createdGroups[threadId]?.optJSONObject("thread"), "title", title)
        }
    }

    /** Applies a group photo change; a blank URL removes it. */
    suspend fun setGroupAvatar(threadId: String, avatarUrl: String) {
        if (threadId.isBlank()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            updateThreadField(
                current.metaThreads[threadId]?.optJSONObject("thread"),
                "avatar_url",
                avatarUrl,
            )
            updateThreadField(findMailboxThread(current.mailbox, threadId), "avatar_url", avatarUrl)
            updateThreadField(createdGroups[threadId]?.optJSONObject("thread"), "avatar_url", avatarUrl)
        }
    }

    /** Adds admins and returns the resulting list. */
    suspend fun addAdmins(threadId: String, userIgIds: List<String>): List<String> {
        ensureSeeded()
        return mutex.withLock {
            val current = seed ?: return@withLock emptyList()
            val next = (adminIdsFor(current, threadId) + userIgIds)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            applyAdmins(current, threadId, next)
            next
        }
    }

    /** Removes admins and returns the resulting list. */
    suspend fun removeAdmins(threadId: String, userIgIds: List<String>): List<String> {
        ensureSeeded()
        val removed = userIgIds.map { it.trim() }.toSet()
        return mutex.withLock {
            val current = seed ?: return@withLock emptyList()
            val next = adminIdsFor(current, threadId).filterNot { it in removed }
            applyAdmins(current, threadId, next)
            next
        }
    }

    private fun adminIdsFor(current: DemoSeed, threadId: String): List<String> {
        // ChatStore reads admin fields from the response root, next to `thread`.
        val root = current.metaThreads[threadId] ?: createdGroups[threadId] ?: return emptyList()
        val array = root.optJSONArray("admin_user_ids") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val id = array.optString(index).trim()
                if (id.isNotEmpty()) add(id)
            }
        }
    }

    private fun applyAdmins(current: DemoSeed, threadId: String, adminIds: List<String>) {
        val viewerIsAdmin = DemoData.viewerFbid.toString() in adminIds
        val array = org.json.JSONArray().apply { adminIds.forEach(::put) }
        val targets = listOf(
            current.metaThreads[threadId],
            createdGroups[threadId],
        )
        for (target in targets) {
            if (target == null) continue
            target.put("admin_user_ids", array)
            target.put("viewer_is_admin", viewerIsAdmin)
        }
    }

    /** Updates in-memory demo snapshots after adding members so later refreshes keep them. */
    suspend fun addMembers(threadId: String, added: List<DemoPerson>) {
        if (added.isEmpty()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            updateParticipantsInThreadJson(current.metaThreads[threadId]?.optJSONObject("thread"), add = added)
            updateParticipantsInThreadJson(findMailboxThread(current.mailbox, threadId), add = added)
            updateParticipantsInThreadJson(createdGroups[threadId]?.optJSONObject("thread"), add = added)
        }
    }

    /** Updates in-memory demo snapshots after removing a member so later refreshes keep them removed. */
    suspend fun removeMember(threadId: String, userIgId: String) {
        if (userIgId.isBlank()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            updateParticipantsInThreadJson(
                current.metaThreads[threadId]?.optJSONObject("thread"),
                removeIgId = userIgId,
            )
            updateParticipantsInThreadJson(
                findMailboxThread(current.mailbox, threadId),
                removeIgId = userIgId,
            )
            updateParticipantsInThreadJson(
                createdGroups[threadId]?.optJSONObject("thread"),
                removeIgId = userIgId,
            )
            applyAdmins(
                current,
                threadId,
                adminIdsFor(current, threadId).filterNot { it == userIgId },
            )
        }
    }

    /** Removes a left group from the demo mailbox snapshot so pull-to-refresh does not resurrect it. */
    suspend fun leaveGroup(threadId: String) = deleteThread(threadId)

    /** Removes a deleted thread from the demo mailbox and folder snapshots so refresh does not resurrect it. */
    suspend fun deleteThread(threadId: String) {
        if (threadId.isBlank()) return
        ensureSeeded()
        createdGroups.remove(threadId)
        createdGroupMembers.remove(threadId)
        mutex.withLock {
            val current = seed ?: return@withLock
            removeThreadFromContainer(current.mailbox, threadId)
            current.folders.values.forEach { removeThreadFromContainer(it, threadId) }
        }
    }

    /** Moves a demo message request into the main inbox snapshot. */
    suspend fun acceptMessageRequest(threadId: String) {
        if (threadId.isBlank()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            current.metaThreads[threadId]?.optJSONObject("thread")?.put("system_folder", "INBOX")
            var moved: JSONObject? = null
            current.folders.values.forEach { container ->
                val removed = removeThreadFromContainer(container, threadId)
                if (removed != null) moved = removed
            }
            val item = moved ?: return@withLock
            item.put("system_folder", "INBOX")
            if (findMailboxThread(current.mailbox, threadId) == null) {
                val existing = current.mailbox.optJSONArray("threads") ?: org.json.JSONArray()
                val updated = org.json.JSONArray().put(item)
                for (index in 0 until existing.length()) {
                    updated.put(existing.get(index))
                }
                current.mailbox.put("threads", updated)
            }
        }
    }

    private fun removeThreadFromContainer(container: JSONObject, threadId: String): JSONObject? {
        val threads = container.optJSONArray("threads") ?: return null
        val kept = org.json.JSONArray()
        var removed: JSONObject? = null
        for (index in 0 until threads.length()) {
            val item = threads.optJSONObject(index) ?: continue
            if (item.optString("id") == threadId) {
                removed = item
            } else {
                kept.put(item)
            }
        }
        container.put("threads", kept)
        return removed
    }

    /** Updates the in-memory demo mute flag so later refreshes preserve the toggle. */
    suspend fun setMuted(threadId: String, isMuted: Boolean) {
        if (threadId.isBlank()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            current.metaThreads[threadId]?.optJSONObject("thread")?.put("is_muted", isMuted)
            findMailboxThread(current.mailbox, threadId)?.put("is_muted", isMuted)
            createdGroups[threadId]?.optJSONObject("thread")?.put("is_muted", isMuted)
        }
    }

    /** Updates the in-memory demo block set so profiles and the demo list match. */
    suspend fun setBlocked(fbid: Long, blocked: Boolean) {
        ensureSeeded()
        mutex.withLock {
            if (blocked) blockedFbids.add(fbid) else blockedFbids.remove(fbid)
        }
    }

    /** True when the viewer has blocked [fbid] in this demo process. */
    fun isBlocked(fbid: Long): Boolean = fbid in blockedFbids

    /** Updates the in-memory demo pin flag so later refreshes preserve the toggle. */
    suspend fun setPinned(threadId: String, isPinned: Boolean) {
        if (threadId.isBlank()) return
        ensureSeeded()
        mutex.withLock {
            val current = seed ?: return@withLock
            current.metaThreads[threadId]?.optJSONObject("thread")?.put("is_pinned", isPinned)
            findMailboxThread(current.mailbox, threadId)?.put("is_pinned", isPinned)
            createdGroups[threadId]?.optJSONObject("thread")?.put("is_pinned", isPinned)
        }
    }

    private fun updateThreadField(threadJson: JSONObject?, field: String, value: String) {
        threadJson?.put(field, value)
    }

    private fun findMailboxThread(mailbox: JSONObject, threadId: String): JSONObject? {
        val threads = mailbox.optJSONArray("threads") ?: return null
        for (index in 0 until threads.length()) {
            val item = threads.optJSONObject(index) ?: continue
            if (item.optString("id") == threadId) return item
        }
        return null
    }

    private fun updateParticipantsInThreadJson(
        threadJson: JSONObject?,
        add: List<DemoPerson> = emptyList(),
        removeIgId: String = "",
    ) {
        if (threadJson == null) return
        val existing = threadJson.optJSONArray("participants") ?: org.json.JSONArray()
        val updated = org.json.JSONArray()
        val seenIgIds = HashSet<String>()
        for (index in 0 until existing.length()) {
            val item = existing.optJSONObject(index) ?: continue
            val igId = item.optString("ig_id")
            if (removeIgId.isNotBlank() && igId == removeIgId) continue
            seenIgIds.add(igId)
            updated.put(item)
        }
        for (person in add) {
            val igId = person.fbid.toString()
            if (seenIgIds.add(igId)) {
                updated.put(
                    JSONObject()
                        .put("ig_id", igId)
                        .put("fbid", person.fbid)
                        .put("username", person.username)
                        .put("name", person.name)
                        .put("avatar_url", "")
                        .put("is_viewer", person.isViewer),
                )
            }
        }
        threadJson.put("participants", updated)
    }

    private suspend fun seedLocked() {
        val built = DemoData.build(System.currentTimeMillis())
        chatStore.ingestMailbox(built.mailbox)
        built.folders.forEach { (folder, json) -> chatStore.ingestFolder(json, folder) }
        built.fullThreads.values.forEach { chatStore.ingestThread(it) }
        DemoData.initiallyBlocked.forEach { person ->
            blockedFbids += person.fbid
            chatStore.saveBlockedUser(
                BlockedUserEntity(
                    igId = person.fbid.toString(),
                    fbid = person.fbid,
                    name = person.name,
                    username = person.username,
                    avatarUrl = profilePhotoUrl(person),
                    blockedAt = System.currentTimeMillis(),
                ),
            )
        }
        seed = built
    }
}
