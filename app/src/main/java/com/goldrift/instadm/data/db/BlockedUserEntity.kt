package com.goldrift.instadm.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** An account blocked from this app, kept so the account menu can list it. */
@Entity(tableName = "blocked_users")
data class BlockedUserEntity(
    @PrimaryKey @ColumnInfo(name = "ig_id") val igId: String,
    val fbid: Long = 0,
    val name: String = "",
    val username: String = "",
    @ColumnInfo(name = "avatar_url") val avatarUrl: String = "",
    @ColumnInfo(name = "blocked_at") val blockedAt: Long = 0,
)

@Dao
interface BlockedUserDao {
    @Query("SELECT * FROM blocked_users ORDER BY blocked_at DESC")
    fun observeAll(): Flow<List<BlockedUserEntity>>

    @Query("SELECT * FROM blocked_users WHERE ig_id = :igId LIMIT 1")
    suspend fun get(igId: String): BlockedUserEntity?

    @Upsert
    suspend fun upsert(user: BlockedUserEntity)

    @Query("DELETE FROM blocked_users WHERE ig_id = :igId")
    suspend fun delete(igId: String)
}
