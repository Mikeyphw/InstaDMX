package com.goldrift.instadm.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local cache of the inbox and open threads. The database is the UI's source
 * of truth; the Go core stays the owner of the session and protocol cursor.
 *
 * The file lives in the standard `databases/` directory and is excluded from
 * backup in `backup_rules.xml` and `data_extraction_rules.xml`.
 */
@Database(
    entities = [
        AppMetaEntity::class,
        ThreadEntity::class,
        ParticipantEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        ReactionEntity::class,
        PinnedMessageEntity::class,
        OutboxEntity::class,
        MessageFtsEntity::class,
        ReadReceiptEntity::class,
        BlockedUserEntity::class,
    ],
    version = 20,
    exportSchema = true,
)
abstract class InstaDmDatabase : RoomDatabase() {
    abstract fun appMeta(): AppMetaDao
    abstract fun threads(): ThreadDao
    abstract fun messages(): MessageDao
    abstract fun pinnedMessages(): PinnedMessageDao
    abstract fun outbox(): OutboxDao
    abstract fun readReceipts(): ReadReceiptDao
    abstract fun blockedUsers(): BlockedUserDao

    companion object {
        const val NAME = "instadm.db"

        // Existing databases can contain legacy metadata from before policy hardening.
        // Do not delete files by an untrusted path; remove the database references.
        internal const val REDACT_RESTRICTED_ATTACHMENTS_SQL =
            "UPDATE attachments SET view_once = 1, " +
                "view_mode = CASE WHEN view_mode IN ('viewed', 'replayed') THEN view_mode ELSE 'unknown' END, " +
                "remote_fbid = '', url = '', preview_url = '', local_path = '', mime_type = '', " +
                "width = 0, height = 0, duration_ms = 0, waveform = NULL, download_state = 'none', " +
                "target_id = '', shortcode = '', title = '', subtitle = '', target_url = '' " +
                "WHERE (view_once != 0 OR view_mode != '') AND " +
                "(view_once != 1 OR view_mode NOT IN ('viewed', 'replayed', 'unknown') OR " +
                "remote_fbid != '' OR url != '' OR preview_url != '' OR local_path != '' OR mime_type != '' OR " +
                "width != 0 OR height != 0 OR duration_ms != 0 OR waveform IS NOT NULL OR download_state != 'none' OR " +
                "target_id != '' OR shortcode != '' OR title != '' OR subtitle != '' OR target_url != '')"

        // The transcript column is present only in v18 and later.
        internal const val REDACT_RESTRICTED_TRANSCRIPTS_SQL =
            "UPDATE attachments SET transcript = NULL WHERE (view_once != 0 OR view_mode != '') AND transcript IS NOT NULL"

        /** v2 adds voice-note waveforms to attachments. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE attachments ADD COLUMN waveform TEXT")
            }
        }

        /** v3 stores the quoted snapshot embedded in a reply. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN reply_to_text TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE messages ADD COLUMN reply_to_sender TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "ALTER TABLE messages ADD COLUMN reply_to_is_from_viewer " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL("ALTER TABLE messages ADD COLUMN reply_to_kind TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "ALTER TABLE messages ADD COLUMN reply_to_media_count " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** v4 remembers view-once attachments so the bubble can show a notice. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN view_once INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN view_mode TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /** v5 stores the media ID for native reel shares. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN target_id TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN shortcode TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /** v6 keeps a shared item's public URL so reel cards can show their link. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN target_url TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /**
         * v7 re-arms older-history paging for threads whose cursor a newest-page
         * refresh had reset. The corrected paging advances the cursor instead of
         * treating the next duplicate page as the start of the archive.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE threads SET has_more_older = 1 " +
                        "WHERE oldest_cursor != '' AND has_more_older = 0",
                )
            }
        }

        /**
         * v8 re-arms paging for threads an early-ending page had marked as
         * complete. A page that stored messages no longer ends a thread, so
         * these threads fetch on until a page returns nothing.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE threads SET has_more_older = 1 " +
                        "WHERE oldest_cursor != '' AND has_more_older = 0",
                )
            }
        }

        /** v9 stores a music share's track title and artist line. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN title TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "ALTER TABLE attachments ADD COLUMN subtitle TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /** v10 adds per-thread pinned message snapshots. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pinned_messages` (" +
                        "`thread_id` TEXT NOT NULL, " +
                        "`message_id` TEXT NOT NULL, " +
                        "`sender_fbid` INTEGER NOT NULL DEFAULT 0, " +
                        "`sender_name` TEXT NOT NULL DEFAULT '', " +
                        "`is_from_viewer` INTEGER NOT NULL DEFAULT 0, " +
                        "`timestamp_ms` INTEGER NOT NULL DEFAULT 0, " +
                        "`kind` TEXT NOT NULL DEFAULT '', " +
                        "`text` TEXT NOT NULL DEFAULT '', " +
                        "`media_count` INTEGER NOT NULL DEFAULT 0, " +
                        "`pinned_order` INTEGER NOT NULL DEFAULT 0, " +
                        "PRIMARY KEY(`thread_id`, `message_id`), " +
                        "FOREIGN KEY(`thread_id`) REFERENCES `threads`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pinned_messages_thread_id` " +
                        "ON `pinned_messages` (`thread_id`)",
                )
            }
        }

        /** v11 stores normalized mention spans alongside message text. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE messages ADD COLUMN mentions_json TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /** v12 stores group admin IG user IDs and whether the viewer is an admin. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE threads ADD COLUMN admin_user_ids TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "ALTER TABLE threads ADD COLUMN viewer_is_admin INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** v13 stores per-message edit history snapshots. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE messages ADD COLUMN edit_history_json TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /** v14 indexes cached message text for local full-text search. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `messages_fts` " +
                        "USING FTS4(`text` TEXT NOT NULL, tokenize=unicode61, content=`messages`)",
                )
                db.execSQL(
                    "INSERT INTO `messages_fts`(`docid`, `text`) " +
                        "SELECT `rowid`, `text` FROM `messages` " +
                        "WHERE `status` != 'deleted' AND `text` IS NOT NULL AND `text` != ''",
                )
            }
        }

        /** v15 stores each group member's read watermark for seen avatars. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `read_receipts` (" +
                        "`thread_id` TEXT NOT NULL, " +
                        "`participant_fbid` INTEGER NOT NULL, " +
                        "`watermark_ms` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`thread_id`, `participant_fbid`), " +
                        "FOREIGN KEY(`thread_id`) REFERENCES `threads`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_read_receipts_thread_id` " +
                        "ON `read_receipts` (`thread_id`)",
                )
            }
        }

        /** v16 stores each member's chat-specific nickname. */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE participants ADD COLUMN nickname TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /** v17 marks forwarded messages so bubbles can show a forwarded label. */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE messages ADD COLUMN is_forwarded INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** v18 caches on-demand voice-note transcriptions on attachments. */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE attachments ADD COLUMN transcript TEXT")
            }
        }

        /** v19 stores accounts blocked from the app for the account menu list. */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `blocked_users` (" +
                        "`ig_id` TEXT NOT NULL, " +
                        "`fbid` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`username` TEXT NOT NULL, " +
                        "`avatar_url` TEXT NOT NULL, " +
                        "`blocked_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`ig_id`))",
                )
            }
        }

        /** v20 caches each thread's active chat theme for offline rendering. */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE threads ADD COLUMN chat_theme_id TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "ALTER TABLE threads ADD COLUMN chat_theme_json TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        fun build(context: Context): InstaDmDatabase =
            Room.databaseBuilder(context, InstaDmDatabase::class.java, NAME)
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                    MIGRATION_16_17,
                    MIGRATION_17_18,
                    MIGRATION_18_19,
                    MIGRATION_19_20,
                )
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.execSQL(REDACT_RESTRICTED_ATTACHMENTS_SQL)
                        db.execSQL(REDACT_RESTRICTED_TRANSCRIPTS_SQL)
                    }
                })
                .build()
    }
}
