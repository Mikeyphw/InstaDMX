package com.goldrift.instadm

import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.service.PresenceSubscriptions
import com.goldrift.instadm.ui.chat.ActiveLabel
import com.goldrift.instadm.ui.chat.UserPresence
import com.goldrift.instadm.ui.chat.activeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceLabelTest {
    private val nowMs = 1_796_900_000_000L

    @Test
    fun activeStatusReadsActiveNow() {
        assertEquals(ActiveLabel.Now, activeLabel(UserPresence(status = 2, lastActiveSeconds = 0), nowMs))
        assertTrue(UserPresence(status = 2, lastActiveSeconds = 0).isActive)
    }

    @Test
    fun recentInactiveReadsMinutesAgo() {
        val lastSeconds = (nowMs - 5 * 60_000L) / 1_000
        assertEquals(
            ActiveLabel.Minutes(5),
            activeLabel(UserPresence(status = 0, lastActiveSeconds = lastSeconds), nowMs),
        )
    }

    @Test
    fun olderInactiveReadsHoursAgo() {
        val lastSeconds = (nowMs - 2 * 3_600_000L) / 1_000
        assertEquals(
            ActiveLabel.Hours(2),
            activeLabel(UserPresence(status = 0, lastActiveSeconds = lastSeconds), nowMs),
        )
    }

    @Test
    fun staleOrUnknownReadsNothing() {
        val threeDaysAgo = (nowMs - 3 * 86_400_000L) / 1_000
        assertNull(activeLabel(UserPresence(status = 0, lastActiveSeconds = threeDaysAgo), nowMs))
        assertNull(activeLabel(UserPresence(status = 0, lastActiveSeconds = 0), nowMs))
    }

    @Test
    fun presenceEventParses() {
        val event = RealtimeEvent.fromJson(
            """{"type":"presence","participant_fbid":111,"presence_status":2,"last_active_seconds":1796895627}""",
        )
        assertEquals("presence", event?.type)
        assertEquals(111L, event?.participantFbid)
        assertEquals(2, event?.presenceStatus)
        assertEquals(1_796_895_627L, event?.lastActiveSeconds)
    }

    @Test
    fun presenceEventPublishesToBus() {
        assertTrue(RealtimeEvent(type = "presence").shouldPublishToBus)
        assertTrue(RealtimeEvent(type = "typing").shouldPublishToBus)
        assertFalse(RealtimeEvent(type = "seq_id").shouldPublishToBus)
        assertFalse(RealtimeEvent(type = "connected").shouldPublishToBus)
    }

    @Test
    fun presenceSubscriptionsReplayAndResetOnClear() {
        val subscriptions = PresenceSubscriptions()
        assertEquals(listOf(111L, 222L), subscriptions.register(listOf(111L, 222L, 0L, 111L)))
        assertEquals(listOf(333L), subscriptions.register(listOf(111L, 333L)))
        assertEquals(setOf(111L, 222L, 333L), subscriptions.snapshot().toSet())

        assertFalse(subscriptions.isActive())
        subscriptions.setActive(true)
        assertTrue(subscriptions.isActive())

        subscriptions.clear()
        assertFalse(subscriptions.isActive())
        assertTrue(subscriptions.snapshot().isEmpty())
        assertEquals(listOf(111L), subscriptions.register(listOf(111L)))
    }
}