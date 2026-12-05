package com.goldrift.instadm.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadReceiptDao {
    @Query("SELECT * FROM read_receipts WHERE thread_id = :threadId")
    fun observeThread(threadId: String): Flow<List<ReadReceiptEntity>>

    @Query(
        "SELECT * FROM read_receipts WHERE thread_id = :threadId " +
            "AND participant_fbid = :participantFbid",
    )
    suspend fun receipt(threadId: String, participantFbid: Long): ReadReceiptEntity?

    @Upsert
    suspend fun upsert(receipt: ReadReceiptEntity)
}
