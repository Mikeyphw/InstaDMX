package com.goldrift.instadm.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A message with its attachments and reactions for rendering. */
data class MessageWithMedia(
    @Embedded val message: MessageEntity,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val attachments: List<AttachmentEntity>,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val reactions: List<ReactionEntity>,
)

data class RestrictedAttachmentPart(
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "part_index") val partIndex: Int,
)

@Dao
interface MessageDao {
    @Transaction
    @Query(
        "SELECT * FROM messages WHERE thread_id = :threadId AND status != 'deleted' " +
            "ORDER BY timestamp_ms ASC, id ASC",
    )
    fun observeThread(threadId: String): Flow<List<MessageWithMedia>>

    /**
     * Newest [limit] visible transcript rows in descending order, backed by the
     * `(thread_id, timestamp_ms, id)` index so large threads do not scan or sort
     * the full history on every write.
     */
    @Transaction
    @Query(
        "SELECT * FROM messages WHERE thread_id = :threadId " +
            "AND status != 'deleted' AND kind != 'reaction-log' " +
            "ORDER BY timestamp_ms DESC, id DESC LIMIT :limit",
    )
    fun observeThreadWindowDesc(threadId: String, limit: Int): Flow<List<MessageWithMedia>>

    @Transaction
    @Query(
        "SELECT * FROM messages WHERE thread_id = :threadId AND status != 'deleted' " +
            "ORDER BY timestamp_ms ASC, id ASC LIMIT :limit",
    )
    suspend fun messages(threadId: String, limit: Int): List<MessageWithMedia>

    @Transaction
    @Query(
        """
        SELECT m.* FROM messages_fts
        INNER JOIN messages AS m ON m.rowid = messages_fts.rowid
        WHERE messages_fts MATCH :matchQuery AND m.status != 'deleted'
        ORDER BY m.timestamp_ms DESC, m.id DESC LIMIT :limit
        """,
    )
    suspend fun searchMessages(matchQuery: String, limit: Int): List<MessageWithMedia>

    @Transaction
    @Query(
        """
        SELECT * FROM messages
        WHERE status != 'deleted' AND text != ''
          AND text LIKE '%' || :needle || '%' COLLATE NOCASE
        ORDER BY timestamp_ms DESC, id DESC LIMIT :limit
        """,
    )
    suspend fun searchMessagesLike(needle: String, limit: Int): List<MessageWithMedia>

    @Query("SELECT * FROM messages WHERE id = :messageId")
    suspend fun message(messageId: String): MessageEntity?

    @Query("SELECT id FROM messages WHERE thread_id = :threadId")
    suspend fun messageIds(threadId: String): List<String>

    @Query(
        """
        SELECT m.*
        FROM messages AS m
        INNER JOIN threads AS t ON t.id = m.thread_id
        WHERE m.thread_id = :threadId
          AND m.is_from_viewer = 0
          AND m.status != 'deleted'
          AND m.timestamp_ms > t.read_watermark_ms
        ORDER BY m.timestamp_ms ASC, m.id ASC
        """,
    )
    suspend fun unreadIncoming(threadId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id IN (:messageIds)")
    suspend fun messagesByIds(messageIds: List<String>): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE thread_id = :threadId")
    suspend fun count(threadId: String): Int

    @Query("SELECT COUNT(*) FROM messages WHERE status != 'deleted'")
    suspend fun countAll(): Int

    @Query(
        "SELECT EXISTS(SELECT 1 FROM messages WHERE thread_id = :threadId " +
            "AND id != :excludingId AND status IN ('pending', 'sending'))",
    )
    suspend fun hasPendingMessages(threadId: String, excludingId: String): Boolean

    @Query("SELECT * FROM messages WHERE local_id = :localId LIMIT 1")
    suspend fun byLocalId(localId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE otid = :otid LIMIT 1")
    suspend fun byOtid(otid: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE otid IN (:otids)")
    suspend fun messagesByOtids(otids: List<String>): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE thread_id = :threadId AND status != 'deleted' " +
        "ORDER BY timestamp_ms DESC, id DESC LIMIT 1")
    suspend fun newest(threadId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE thread_id = :threadId AND kind = :kind " +
        "AND timestamp_ms = :timestampMs AND status != 'deleted' LIMIT 1")
    suspend fun activityLog(threadId: String, kind: String, timestampMs: Long): MessageEntity?

    /**
     * Newest unread hidden-activity timestamp of [kind] in [threadId], or null
     * when none. The transcript window excludes reaction-log rows, so a
     * watermark computed from visible messages never reaches them.
     */
    @Query(
        "SELECT MAX(m.timestamp_ms) FROM messages AS m " +
            "INNER JOIN threads AS t ON t.id = m.thread_id " +
            "WHERE m.thread_id = :threadId AND m.kind = :kind " +
            "AND m.is_from_viewer = 0 AND m.status != 'deleted' " +
            "AND m.timestamp_ms > t.read_watermark_ms",
    )
    suspend fun newestUnreadActivity(threadId: String, kind: String): Long?

    @Query("SELECT * FROM attachments WHERE message_id = :messageId")
    suspend fun attachments(messageId: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE message_id IN (:messageIds)")
    suspend fun attachmentsForMessages(messageIds: List<String>): List<AttachmentEntity>

    @Query("SELECT DISTINCT message_id FROM reactions WHERE message_id IN (:messageIds)")
    suspend fun reactionMessageIds(messageIds: List<String>): List<String>

    @Upsert
    suspend fun upsertMessage(message: MessageEntity)

    @Upsert
    suspend fun upsertMessages(messages: List<MessageEntity>)

    @Upsert
    suspend fun upsertAttachments(attachments: List<AttachmentEntity>)

    @Upsert
    suspend fun upsertReactions(reactions: List<ReactionEntity>)

    @Query("DELETE FROM attachments WHERE message_id = :messageId")
    suspend fun deleteAttachments(messageId: String)

    @Query("DELETE FROM attachments WHERE message_id IN (:messageIds)")
    suspend fun deleteAttachmentsForMessages(messageIds: List<String>)

    @Query("SELECT message_id, part_index FROM attachments WHERE (view_once != 0 OR view_mode != '') AND message_id IN (SELECT id FROM messages WHERE thread_id = :threadId)")
    fun observeRestrictedParts(threadId: String): Flow<List<RestrictedAttachmentPart>>

    @Query("SELECT attachments.* FROM attachments JOIN messages ON messages.id = attachments.message_id WHERE messages.thread_id = :threadId AND messages.status != 'deleted' AND attachments.message_id = :messageId AND attachments.part_index = :partIndex AND attachments.view_once = 0 AND attachments.view_mode = ''")
    suspend fun downloadableAttachment(threadId: String, messageId: String, partIndex: Int): AttachmentEntity?

    @Query(
        "UPDATE attachments SET local_path = :path, download_state = 'ready' " +
            "WHERE message_id = :messageId AND part_index = :partIndex AND view_once = 0 AND view_mode = ''",
    )
    suspend fun markAttachmentReady(messageId: String, partIndex: Int, path: String)

    @Query(
        "UPDATE attachments SET waveform = :waveform " +
            "WHERE message_id = :messageId AND part_index = :partIndex AND view_once = 0 AND view_mode = ''",
    )
    suspend fun setAttachmentWaveform(messageId: String, partIndex: Int, waveform: String)

    @Query(
        "UPDATE attachments SET transcript = :transcript " +
            "WHERE message_id = :messageId AND part_index = :partIndex AND view_once = 0 AND view_mode = '' " +
            "AND kind = 'audio' AND remote_fbid = :attachmentFbid AND remote_fbid != '' " +
            "AND message_id IN (SELECT id FROM messages WHERE thread_id = :threadId AND status != 'deleted')",
    )
    suspend fun setAttachmentTranscript(threadId: String, messageId: String, partIndex: Int, attachmentFbid: String, transcript: String): Int

    /**
     * Forgets downloaded copies after the media cache is cleared. Pending and
     * failed sends keep their outbox copies for retry. Sent attachments also
     * store a `file:` URL for their local copy, so that has to be dropped with
     * the path while remote CDN URLs stay intact.
     */
    @Query(
        "UPDATE attachments SET " +
            "local_path = '', " +
            "download_state = 'none', " +
            "url = CASE WHEN url LIKE 'file:%' THEN '' ELSE url END, " +
            "preview_url = CASE WHEN preview_url LIKE 'file:%' THEN '' ELSE preview_url END " +
            "WHERE local_path != '' AND message_id IN " +
            "(SELECT id FROM messages WHERE status = 'sent')",
    )
    suspend fun clearAttachmentFiles()

    @Query(
        "UPDATE attachments SET local_path = :path, url = :uri, preview_url = :uri, " +
            "download_state = 'ready' WHERE message_id = :messageId AND part_index = :partIndex AND view_once = 0 AND view_mode = ''",
    )
    suspend fun setAttachmentFile(messageId: String, partIndex: Int, path: String, uri: String)

    @Query("DELETE FROM reactions WHERE message_id = :messageId")
    suspend fun deleteReactions(messageId: String)

    @Query("DELETE FROM reactions WHERE message_id IN (:messageIds)")
    suspend fun deleteReactionsForMessages(messageIds: List<String>)

    @Query("DELETE FROM reactions WHERE message_id = :messageId AND sender_fbid = :senderFbid")
    suspend fun deleteReaction(messageId: String, senderFbid: Long)

    @Query("DELETE FROM reactions WHERE message_id = :messageId AND is_from_viewer = 1")
    suspend fun deleteViewerReaction(messageId: String)

    @Query(
        "DELETE FROM messages WHERE thread_id = :threadId AND id NOT IN (" +
            "SELECT id FROM messages WHERE thread_id = :threadId " +
            "ORDER BY timestamp_ms DESC, id DESC LIMIT :keep)",
    )
    suspend fun prune(threadId: String, keep: Int)

    @Query("UPDATE messages SET status = 'deleted', deleted_at = :at, text = '' WHERE id = :messageId")
    suspend fun tombstone(messageId: String, at: Long)

    @Query(
        "UPDATE messages SET text = :text, edited_at = :at, edit_history_json = :editHistoryJson " +
            "WHERE id = :messageId AND status != 'deleted'",
    )
    suspend fun editText(messageId: String, text: String, at: Long, editHistoryJson: String)

    @Query(
        "UPDATE messages SET seen = 1 WHERE thread_id = :threadId AND is_from_viewer = 1 " +
            "AND timestamp_ms <= :watermark AND status != 'deleted'",
    )
    suspend fun markSeen(threadId: String, watermark: Long)

    @Query("UPDATE messages SET status = :status WHERE id = :messageId")
    suspend fun setStatus(messageId: String, status: String)

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun delete(messageId: String)

    @Query("DELETE FROM messages WHERE id IN (:messageIds)")
    suspend fun deleteMessages(messageIds: List<String>)

    @Query("DELETE FROM messages")
    suspend fun clear()
}
