package com.goldrift.instadm

import com.goldrift.instadm.ui.inbox.FabScrollState
import com.goldrift.instadm.ui.inbox.stepFabExpansion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxFabExpansionTest {
    @Test
    fun staysExpandedAtTopOfList() {
        val state = stepFabExpansion(
            state = FabScrollState(expanded = false, anchorIndex = 3, anchorOffset = 120),
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 0,
            isScrollInProgress = false,
            thresholdPx = 48,
        )
        assertTrue(state.expanded)
    }

    @Test
    fun collapsesAfterScrollingDownPastThreshold() {
        var state = FabScrollState()
        // Small downward jitter below threshold keeps the FAB expanded.
        state = stepFabExpansion(
            state = state,
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 20,
            isScrollInProgress = true,
            thresholdPx = 48,
        )
        assertTrue(state.expanded)

        // Accumulating past threshold collapses to the icon.
        state = stepFabExpansion(
            state = state,
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 48,
            isScrollInProgress = true,
            thresholdPx = 48,
        )
        assertFalse(state.expanded)
    }

    @Test
    fun expandsWhenScrollingUpPastThresholdAfterLongDownwardScroll() {
        var state = FabScrollState()
        state = stepFabExpansion(state, 0, 60, isScrollInProgress = true, thresholdPx = 48)
        assertFalse(state.expanded)

        // Continue scrolling further down; anchor should follow so reversing responds promptly.
        state = stepFabExpansion(state, 2, 200, isScrollInProgress = true, thresholdPx = 48)
        assertFalse(state.expanded)

        // Small upward wobble stays collapsed.
        state = stepFabExpansion(state, 2, 180, isScrollInProgress = true, thresholdPx = 48)
        assertFalse(state.expanded)

        // Scrolling up past threshold expands again.
        state = stepFabExpansion(state, 2, 150, isScrollInProgress = true, thresholdPx = 48)
        assertTrue(state.expanded)
    }

    @Test
    fun crossingItemBoundariesCollapsesDownAndExpandsUp() {
        var state = FabScrollState(expanded = true, anchorIndex = 1, anchorOffset = 100)
        state = stepFabExpansion(state, 2, 10, isScrollInProgress = true, thresholdPx = 48)
        assertFalse(state.expanded)

        state = stepFabExpansion(state, 1, 180, isScrollInProgress = true, thresholdPx = 48)
        assertTrue(state.expanded)
    }

    @Test
    fun ignoresListShiftsWhenUserIsNotScrolling() {
        var state = FabScrollState(expanded = true, anchorIndex = 1, anchorOffset = 40)
        // A new message arriving at the top shifts firstVisibleItemIndex while idle.
        state = stepFabExpansion(state, 2, 40, isScrollInProgress = false, thresholdPx = 48)
        assertTrue(state.expanded)

        // Same when collapsed and idle.
        val collapsed = stepFabExpansion(
            state = FabScrollState(expanded = false, anchorIndex = 4, anchorOffset = 80),
            firstVisibleItemIndex = 3,
            firstVisibleItemScrollOffset = 80,
            isScrollInProgress = false,
            thresholdPx = 48,
        )
        assertFalse(collapsed.expanded)
    }
}
