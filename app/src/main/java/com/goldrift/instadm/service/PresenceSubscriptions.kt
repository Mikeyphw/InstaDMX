package com.goldrift.instadm.service

/**
 * Thread-safe registry of direct-chat FBIDs whose presence the UI cares about.
 * Watch clients replay [snapshot] whenever a new GoClient starts so cold-start
 * races, background/foreground restarts, and mode switches never drop requests.
 */
internal class PresenceSubscriptions {
    private val fbids = LinkedHashSet<Long>()
    private var active = false

    @Synchronized
    fun register(ids: Collection<Long>): List<Long> {
        val fresh = mutableListOf<Long>()
        for (id in ids) {
            if (id != 0L && fbids.add(id)) {
                fresh += id
            }
        }
        return fresh
    }

    @Synchronized
    fun snapshot(): List<Long> = fbids.toList()

    @Synchronized
    fun setActive(value: Boolean) {
        active = value
    }

    @Synchronized
    fun isActive(): Boolean = active

    @Synchronized
    fun clear() {
        fbids.clear()
        active = false
    }

    companion object {
        val shared = PresenceSubscriptions()
    }
}
