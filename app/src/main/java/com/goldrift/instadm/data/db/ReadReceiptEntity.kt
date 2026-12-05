package com.goldrift.instadm.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * One participant's read watermark in a thread. Instagram sends a receipt per
 * member, so a group can show which people actually read an outgoing message.
 */
@Entity(
    tableName = "read_receipts",
    primaryKeys = ["thread_id", "participant_fbid"],
    foreignKeys = [
        ForeignKey(
            entity = ThreadEntity::class,
            parentColumns = ["id"],
            childColumns = ["thread_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("thread_id")],
)
data class ReadReceiptEntity(
    @ColumnInfo(name = "thread_id") val threadId: String,
    @ColumnInfo(name = "participant_fbid") val participantFbid: Long,
    @ColumnInfo(name = "watermark_ms") val watermarkMs: Long,
)
