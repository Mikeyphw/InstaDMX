package com.goldrift.instadm

import com.goldrift.instadm.data.RealtimeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ThreadDeleteTest {
    @Test
    fun realtimeEventParsesThreadDeleteDelta() {
        val deleted = RealtimeEvent.fromJson(
            """{"type":"thread.delete","thread_id":"t1","seq_id":401,"raw_type":"SlideUQPPDeleteThread"}""",
        )

        assertNotNull(deleted)
        assertEquals("thread.delete", deleted!!.type)
        assertEquals("t1", deleted.threadId)
        assertEquals(401L, deleted.seqId)
        assertEquals("SlideUQPPDeleteThread", deleted.rawType)
    }
}
