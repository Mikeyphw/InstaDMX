package com.goldrift.instadm

import com.goldrift.instadm.data.InboxAppearance
import com.goldrift.instadm.data.hasTrailingMetadata
import com.goldrift.instadm.data.inboxCursorAdvanced
import com.goldrift.instadm.data.inboxHasOlderAction
import com.goldrift.instadm.data.shouldAutoLoadInbox
import com.goldrift.instadm.data.visibleInboxRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxAppearanceTest {
    @Test fun hiddenTimestampsDoNotReserveMetadataUnlessUnread() {
        val hidden = InboxAppearance(timestamps = false)
        assertFalse(hidden.hasTrailingMetadata(false, "9:30 AM"))
        assertTrue(hidden.hasTrailingMetadata(true, "9:30 AM"))
        assertFalse(InboxAppearance().hasTrailingMetadata(false, ""))
        assertTrue(InboxAppearance().hasTrailingMetadata(false, "9:30 AM"))
    }

    @Test fun filterKeepsCountAndMarkedUnreadInOriginalOrder() {
        data class Entry(val count: Int, val marked: Boolean)
        val read = Entry(0, false)
        val dot = Entry(0, true)
        val count = Entry(2, false)
        val rows = listOf(read, dot, count)
        assertEquals(listOf(dot, count), visibleInboxRows(rows, true, true) { it.count > 0 || it.marked })
        assertEquals(rows, visibleInboxRows(rows, false, true) { error("disabled filter") })
    }

    @Test fun emptyAndFailedPagesRemainReachableWithoutAutomaticRetry() {
        assertTrue(inboxHasOlderAction(true, false, false))
        assertTrue(inboxHasOlderAction(false, true, false))
        assertTrue(inboxHasOlderAction(false, false, true))
        assertFalse(inboxHasOlderAction(false, false, false))
        assertTrue(shouldAutoLoadInbox(false, true, false, false, false, 0, 1))
        assertFalse(shouldAutoLoadInbox(true, true, false, false, false, 0, 1))
        assertFalse(shouldAutoLoadInbox(false, true, false, true, false, 0, 1))
        assertFalse(shouldAutoLoadInbox(false, true, false, false, true, 0, 1))
        assertFalse(inboxCursorAdvanced("cursor", " cursor "))
        assertFalse(inboxCursorAdvanced("cursor", " "))
        assertTrue(inboxCursorAdvanced("cursor", "next"))
    }
}
