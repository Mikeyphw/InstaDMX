package com.goldrift.instadm

import com.goldrift.instadm.data.OutboxCoalescePlan
import com.goldrift.instadm.data.db.OutboxEntity
import com.goldrift.instadm.data.db.OutboxKind
import com.goldrift.instadm.data.db.OutboxState
import com.goldrift.instadm.data.planOutboxActionCoalescing
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxActionCoalescingTest {
    private fun row(
        id: Long,
        kind: String,
        payload: JSONObject,
        state: String = OutboxState.PENDING,
        threadId: String = "thread-1",
    ) = OutboxEntity(
        id = id,
        threadId = threadId,
        kind = kind,
        payloadJson = payload.toString(),
        otid = "otid-$id",
        state = state,
    )

    @Test
    fun reactionSupersedesQueuedReactionOnSameMessageOnly() {
        val existing = listOf(
            row(1, OutboxKind.REACTION, JSONObject().put("message_id", "mid.1").put("emoji", "❤️")),
            row(2, OutboxKind.REACTION, JSONObject().put("message_id", "mid.1").put("emoji", "😂"), state = OutboxState.FAILED),
            row(3, OutboxKind.REACTION, JSONObject().put("message_id", "mid.1").put("emoji", "🔥"), state = OutboxState.SENDING),
            row(4, OutboxKind.REACTION, JSONObject().put("message_id", "mid.2").put("emoji", "❤️")),
            row(5, OutboxKind.EDIT, JSONObject().put("message_id", "mid.1").put("text", "edited")),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.REACTION,
            messageId = "mid.1",
            timestampMs = 1_000L,
        )

        assertEquals(OutboxCoalescePlan(deleteIds = listOf(1L, 2L), enqueueNew = true), plan)
    }

    @Test
    fun editSupersedesQueuedEditOnSameMessageOnly() {
        val existing = listOf(
            row(1, OutboxKind.EDIT, JSONObject().put("message_id", "mid.1").put("text", "v1")),
            row(2, OutboxKind.EDIT, JSONObject().put("message_id", "mid.2").put("text", "other")),
            row(3, OutboxKind.PIN, JSONObject().put("message_id", "mid.1").put("pinned", true)),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.EDIT,
            messageId = "mid.1",
            timestampMs = 1_000L,
        )

        assertEquals(OutboxCoalescePlan(deleteIds = listOf(1L), enqueueNew = true), plan)
    }

    @Test
    fun pinSupersedesQueuedPinOrUnpinOnSameMessageOnly() {
        val existing = listOf(
            row(1, OutboxKind.PIN, JSONObject().put("message_id", "mid.1").put("pinned", true)),
            row(2, OutboxKind.PIN, JSONObject().put("message_id", "mid.2").put("pinned", true)),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.PIN,
            messageId = "mid.1",
            timestampMs = 1_000L,
        )

        assertEquals(OutboxCoalescePlan(deleteIds = listOf(1L), enqueueNew = true), plan)
    }

    @Test
    fun unsendSupersedesAllQueuedMutationsOnSameMessage() {
        val existing = listOf(
            row(1, OutboxKind.REACTION, JSONObject().put("message_id", "mid.1").put("emoji", "❤️")),
            row(2, OutboxKind.EDIT, JSONObject().put("message_id", "mid.1").put("text", "v2")),
            row(3, OutboxKind.PIN, JSONObject().put("message_id", "mid.1").put("pinned", true)),
            row(4, OutboxKind.UNSEND, JSONObject().put("message_id", "mid.1"), state = OutboxState.FAILED),
            row(5, OutboxKind.EDIT, JSONObject().put("message_id", "mid.1").put("text", "in-flight"), state = OutboxState.SENDING),
            row(6, OutboxKind.REACTION, JSONObject().put("message_id", "mid.2").put("emoji", "👍")),
            row(7, OutboxKind.READ, JSONObject().put("message_id", "mid.1").put("timestamp_ms", 500L)),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.UNSEND,
            messageId = "mid.1",
            timestampMs = 1_000L,
        )

        assertEquals(OutboxCoalescePlan(deleteIds = listOf(1L, 2L, 3L, 4L), enqueueNew = true), plan)
    }

    @Test
    fun newerReadReplacesOlderPendingOrFailedRead() {
        val existing = listOf(
            row(1, OutboxKind.READ, JSONObject().put("message_id", "mid.1").put("timestamp_ms", 100L)),
            row(2, OutboxKind.READ, JSONObject().put("message_id", "mid.2").put("timestamp_ms", 200L), state = OutboxState.FAILED),
            row(3, OutboxKind.READ, JSONObject().put("message_id", "mid.0").put("timestamp_ms", 50L), state = OutboxState.SENDING),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.READ,
            messageId = "mid.3",
            timestampMs = 300L,
        )

        assertEquals(OutboxCoalescePlan(deleteIds = listOf(1L, 2L), enqueueNew = true), plan)
    }

    @Test
    fun olderReadDoesNotRegressNewerPendingRead() {
        val existing = listOf(
            row(1, OutboxKind.READ, JSONObject().put("message_id", "mid.2").put("timestamp_ms", 200L)),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.READ,
            messageId = "mid.1",
            timestampMs = 100L,
        )

        assertFalse(plan.enqueueNew)
        assertTrue(plan.deleteIds.isEmpty())
    }

    @Test
    fun equalTimestampReadReplacesFailedReadToRetryIt() {
        val existing = listOf(
            row(1, OutboxKind.READ, JSONObject().put("message_id", "mid.2").put("timestamp_ms", 200L), state = OutboxState.FAILED),
        )

        val plan = planOutboxActionCoalescing(
            existing = existing,
            kind = OutboxKind.READ,
            messageId = "mid.2",
            timestampMs = 200L,
        )

        assertEquals(OutboxCoalescePlan(deleteIds = listOf(1L), enqueueNew = true), plan)
    }
}
