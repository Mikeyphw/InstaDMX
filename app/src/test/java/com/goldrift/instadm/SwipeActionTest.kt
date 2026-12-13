package com.goldrift.instadm

import com.goldrift.instadm.ui.chat.SwipeAction
import com.goldrift.instadm.ui.chat.swipeActionFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwipeActionTest {
    @Test
    fun `a drag past the threshold picks the action for its direction`() {
        assertEquals(SwipeAction.Reply, swipeActionFor(80f, 56f))
        assertEquals(SwipeAction.Edit, swipeActionFor(-80f, 56f))
        assertNull(swipeActionFor(20f, 56f))
        assertNull(swipeActionFor(-20f, 56f))
    }

    @Test
    fun `the threshold itself already arms the action`() {
        assertEquals(SwipeAction.Reply, swipeActionFor(56f, 56f))
        assertEquals(SwipeAction.Edit, swipeActionFor(-56f, 56f))
    }
}
