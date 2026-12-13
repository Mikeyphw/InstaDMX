package com.goldrift.instadm.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class OutboxStateCount(
    val state: String,
    @ColumnInfo(name = "count") val count: Int,
)

@Dao
interface OutboxDao {
    @Insert
    suspend fun insert(entry: OutboxEntity): Long

    @Query(
        "SELECT * FROM outbox WHERE state IN ('pending', 'failed') " +
            "ORDER BY created_at ASC, id ASC",
    )
    suspend fun retryable(): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE state = 'sending'")
    suspend fun inFlight(): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE state = 'pending' ORDER BY created_at ASC, id ASC LIMIT 1")
    suspend fun nextPending(): OutboxEntity?

    @Query("UPDATE outbox SET state = 'pending', last_error = 'interrupted' WHERE state = 'sending'")
    suspend fun resetInFlight()

    @Query("SELECT * FROM outbox WHERE id = :id")
    suspend fun entry(id: Long): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE local_message_id = :localMessageId ORDER BY id DESC LIMIT 1")
    suspend fun byLocalMessage(localMessageId: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE thread_id = :threadId AND state IN ('pending', 'sending')")
    suspend fun activeForThread(threadId: String): List<OutboxEntity>

    @Query(
        "SELECT * FROM outbox WHERE thread_id = :threadId AND state IN ('pending', 'failed') " +
            "ORDER BY created_at ASC, id ASC",
    )
    suspend fun queuedForThread(threadId: String): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE state IN ('pending', 'sending') ORDER BY created_at ASC")
    fun observeActive(): Flow<List<OutboxEntity>>

    @Query(
        "UPDATE outbox SET state = :state, attempts = :attempts, last_error = :error, " +
            "updated_at = :now WHERE id = :id",
    )
    suspend fun updateState(
        id: Long,
        state: String,
        attempts: Int,
        error: String,
        now: Long,
    )

    @Query(
        "UPDATE outbox SET state = 'pending', attempts = 0, last_error = '', updated_at = :now " +
            "WHERE state = 'failed' AND kind NOT IN ('text', 'media')",
    )
    suspend fun requeueFailedNonSendActions(now: Long): Int

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM outbox WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM outbox WHERE kind = :kind AND state IN ('pending', 'failed')")
    suspend fun deleteQueuedByKind(kind: String)

    @Query("DELETE FROM outbox WHERE thread_id = :threadId")
    suspend fun deleteForThread(threadId: String)

    @Query("SELECT state, COUNT(*) AS count FROM outbox GROUP BY state")
    suspend fun stateCounts(): List<OutboxStateCount>

    @Query("DELETE FROM outbox")
    suspend fun clear()
}
