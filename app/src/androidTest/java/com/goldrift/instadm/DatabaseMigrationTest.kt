package com.goldrift.instadm

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.db.InstaDmDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    @Test
    fun addsWaveformColumnToAttachments() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V1_ATTACHMENTS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            InstaDmDatabase.MIGRATION_1_2.migrate(db)
            db.query("SELECT waveform FROM attachments LIMIT 0").use { cursor ->
                assertEquals("waveform column is missing", 1, cursor.columnCount)
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsReplySnapshotColumnsToMessages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V2_MESSAGES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO messages (" +
                    "id, thread_id, sender_fbid, sender_name, timestamp_ms, kind, text, " +
                    "reply_to_id, otid, is_from_viewer, status, seen, media_count, " +
                    "edited_at, deleted_at" +
                    ") VALUES ('m1', 't1', 0, '', 0, 'text', 'hi', '', '', 0, 'sent', 0, 0, 0, 0)",
            )
            InstaDmDatabase.MIGRATION_2_3.migrate(db)
            db.query(
                "SELECT reply_to_text, reply_to_sender, reply_to_is_from_viewer, " +
                    "reply_to_kind, reply_to_media_count FROM messages",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals("", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals("", cursor.getString(3))
                assertEquals(0, cursor.getInt(4))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsViewOnceColumnsToAttachments() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V3_ATTACHMENTS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO attachments (" +
                    "message_id, part_index, kind, remote_fbid, url, preview_url, width, " +
                    "height, duration_ms, mime_type, local_path, waveform, download_state" +
                    ") VALUES ('m1', 0, 'image', '', 'https://cdn.example.invalid/image.jpg', " +
                    "'', 800, 600, 0, '', '', NULL, 'none')",
            )
            InstaDmDatabase.MIGRATION_3_4.migrate(db)
            db.query(
                "SELECT view_once, view_mode, url FROM attachments",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
                assertEquals("", cursor.getString(1))
                assertEquals("https://cdn.example.invalid/image.jpg", cursor.getString(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsSharedReelColumnsToAttachments() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V4_ATTACHMENTS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO attachments (" +
                    "message_id, part_index, kind, remote_fbid, url, preview_url, width, " +
                    "height, duration_ms, mime_type, local_path, waveform, view_once, " +
                    "view_mode, download_state" +
                    ") VALUES ('m1', 0, 'reel', '', '', 'https://cdn.example.invalid/reel.jpg', " +
                    "1080, 1920, 0, '', '', NULL, 0, '', 'none')",
            )
            InstaDmDatabase.MIGRATION_4_5.migrate(db)
            db.query(
                "SELECT target_id, shortcode, preview_url FROM attachments",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals("", cursor.getString(1))
                assertEquals("https://cdn.example.invalid/reel.jpg", cursor.getString(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsSharedTargetUrlColumnToAttachments() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V5_ATTACHMENTS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO attachments (" +
                    "message_id, part_index, kind, remote_fbid, url, preview_url, width, " +
                    "height, duration_ms, mime_type, local_path, waveform, view_once, " +
                    "view_mode, target_id, shortcode, download_state" +
                    ") VALUES ('m1', 0, 'reel', '', '', 'https://cdn.example.invalid/reel.jpg', " +
                    "1080, 1920, 0, '', '', NULL, 0, '', '123456789', 'ABC_123', 'none')",
            )
            InstaDmDatabase.MIGRATION_5_6.migrate(db)
            db.query(
                "SELECT target_url, target_id, shortcode FROM attachments",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals("123456789", cursor.getString(1))
                assertEquals("ABC_123", cursor.getString(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsMusicTitleColumnsToAttachments() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V8_ATTACHMENTS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO attachments (" +
                    "message_id, part_index, kind, remote_fbid, url, preview_url, width, " +
                    "height, duration_ms, mime_type, local_path, waveform, view_once, " +
                    "view_mode, target_id, shortcode, target_url, download_state" +
                    ") VALUES ('m1', 0, 'music', '', 'https://cdn.example.invalid/preview.mp4', " +
                    "'https://cdn.example.invalid/artwork.jpg', 0, 0, 0, '', '', NULL, 0, '', " +
                    "'', '', 'https://www.instagram.com/_u/demoartist', 'none')",
            )
            InstaDmDatabase.MIGRATION_8_9.migrate(db)
            db.query(
                "SELECT title, subtitle, kind, url, preview_url, target_url FROM attachments",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals("", cursor.getString(1))
                assertEquals("music", cursor.getString(2))
                assertEquals("https://cdn.example.invalid/preview.mp4", cursor.getString(3))
                assertEquals("https://cdn.example.invalid/artwork.jpg", cursor.getString(4))
                assertEquals("https://www.instagram.com/_u/demoartist", cursor.getString(5))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun createsPinnedMessagesTableOnV9ToV10() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V6_THREADS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            InstaDmDatabase.MIGRATION_9_10.migrate(db)
            db.execSQL(
                "INSERT INTO pinned_messages (thread_id, message_id, text, pinned_order) " +
                    "VALUES ('t1', 'm1', 'address', 0)",
            )
            db.query("SELECT thread_id, message_id, text, pinned_order FROM pinned_messages").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("t1", cursor.getString(0))
                assertEquals("m1", cursor.getString(1))
                assertEquals("address", cursor.getString(2))
                assertEquals(0, cursor.getInt(3))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun reArmsOlderHistoryPagingForResetCursors() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V6_THREADS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO threads (id, oldest_cursor, has_more_older) " +
                    "VALUES ('deep', 'deep-cursor', 0)",
            )
            db.execSQL(
                "INSERT INTO threads (id, oldest_cursor, has_more_older) " +
                    "VALUES ('fresh', '', 0)",
            )
            db.execSQL(
                "INSERT INTO threads (id, oldest_cursor, has_more_older) " +
                    "VALUES ('live', 'live-cursor', 1)",
            )
            InstaDmDatabase.MIGRATION_6_7.migrate(db)
            db.query(
                "SELECT id, has_more_older, oldest_cursor FROM threads ORDER BY id",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("deep", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
                assertEquals("deep-cursor", cursor.getString(2))
                assertTrue(cursor.moveToNext())
                assertEquals("fresh", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                assertEquals("", cursor.getString(2))
                assertTrue(cursor.moveToNext())
                assertEquals("live", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
                assertEquals("live-cursor", cursor.getString(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun reArmsThreadsAnEarlyEndingPageMarkedComplete() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V6_THREADS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO threads (id, oldest_cursor, has_more_older) " +
                    "VALUES ('stranded', 'deep-cursor', 0)",
            )
            db.execSQL(
                "INSERT INTO threads (id, oldest_cursor, has_more_older) " +
                    "VALUES ('unstarted', '', 0)",
            )
            InstaDmDatabase.MIGRATION_7_8.migrate(db)
            db.query(
                "SELECT id, has_more_older, oldest_cursor FROM threads ORDER BY id",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("stranded", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
                assertEquals("deep-cursor", cursor.getString(2))
                assertTrue(cursor.moveToNext())
                assertEquals("unstarted", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                assertEquals("", cursor.getString(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsMentionsJsonColumnToMessages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(10) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V2_MESSAGES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO messages (" +
                    "id, thread_id, sender_fbid, sender_name, timestamp_ms, kind, text, " +
                    "reply_to_id, otid, is_from_viewer, status, seen, media_count, " +
                    "edited_at, deleted_at" +
                    ") VALUES ('m1', 't1', 0, '', 0, 'text', 'hi', '', '', 0, 'sent', 0, 0, 0, 0)",
            )
            InstaDmDatabase.MIGRATION_10_11.migrate(db)
            db.query("SELECT mentions_json FROM messages WHERE id = 'm1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsAdminColumnsToThreadsOnV11ToV12() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(11) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V6_THREADS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO threads (id, oldest_cursor, has_more_older) " +
                    "VALUES ('g1', '', 0)",
            )
            InstaDmDatabase.MIGRATION_11_12.migrate(db)
            db.query("SELECT admin_user_ids, viewer_is_admin FROM threads WHERE id = 'g1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsEditHistoryJsonColumnToMessagesOnV12ToV13() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(12) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V2_MESSAGES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO messages (" +
                    "id, thread_id, sender_fbid, sender_name, timestamp_ms, kind, text, " +
                    "reply_to_id, otid, is_from_viewer, status, seen, media_count, " +
                    "edited_at, deleted_at" +
                    ") VALUES ('m1', 't1', 0, '', 0, 'text', 'hi', '', '', 0, 'sent', 0, 0, 0, 0)",
            )
            InstaDmDatabase.MIGRATION_12_13.migrate(db)
            db.query("SELECT edit_history_json FROM messages WHERE id = 'm1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun v14CreatesAndBackfillsMessageFts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V13_MESSAGES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO messages (" +
                    "id, thread_id, sender_fbid, sender_name, timestamp_ms, kind, text, " +
                    "mentions_json, reply_to_id, reply_to_text, reply_to_sender, " +
                    "reply_to_is_from_viewer, reply_to_kind, reply_to_media_count, otid, " +
                    "is_from_viewer, status, seen, media_count, edited_at, " +
                    "edit_history_json, deleted_at" +
                    ") VALUES ('m1', 't1', 0, '', 0, 'text', 'the one with the string lights?', " +
                    "'', '', '', '', 0, '', 0, '', 0, 'sent', 0, 0, 0, '', 0)",
            )
            InstaDmDatabase.MIGRATION_13_14.migrate(db)
            db.query("SELECT text FROM messages_fts WHERE messages_fts MATCH 'lights*'")
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("the one with the string lights?", cursor.getString(0))
                }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun v15CreatesTheReadReceiptsTable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `threads` (`id` TEXT NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("INSERT INTO `threads`(`id`) VALUES ('t1')")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            InstaDmDatabase.MIGRATION_14_15.migrate(db)
            db.execSQL(
                "INSERT INTO `read_receipts`(`thread_id`, `participant_fbid`, `watermark_ms`) " +
                    "VALUES ('t1', 222, 1700000000600)",
            )
            db.query("SELECT watermark_ms FROM read_receipts WHERE participant_fbid = 222")
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(1_700_000_000_600L, cursor.getLong(0))
                }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun v16AddsTheParticipantNicknameColumn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(15) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V15_PARTICIPANTS)
                        db.execSQL(
                            "INSERT INTO `participants` VALUES " +
                                "('t1', 'ig-maya', 200, 'maya.chen', 'Maya Chen', '', 0)",
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            InstaDmDatabase.MIGRATION_15_16.migrate(db)
            db.query("SELECT nickname, name FROM participants WHERE ig_user_id = 'ig-maya'")
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("", cursor.getString(0))
                    assertEquals("Maya Chen", cursor.getString(1))
                }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsIsForwardedColumnToMessagesOnV16ToV17() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(16) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V13_MESSAGES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO messages (" +
                    "id, thread_id, sender_fbid, sender_name, timestamp_ms, kind, text, " +
                    "mentions_json, reply_to_id, reply_to_text, reply_to_sender, " +
                    "reply_to_is_from_viewer, reply_to_kind, reply_to_media_count, " +
                    "otid, is_from_viewer, status, seen, media_count, edited_at, " +
                    "edit_history_json, deleted_at" +
                    ") VALUES (" +
                    "'m1', 't1', 0, '', 0, 'text', 'hi', '', '', '', '', 0, '', 0, " +
                    "'', 0, 'sent', 0, 0, 0, '', 0" +
                    ")",
            )
            InstaDmDatabase.MIGRATION_16_17.migrate(db)
            db.query("SELECT is_forwarded FROM messages WHERE id = 'm1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun addsTranscriptColumnToAttachmentsOnV17ToV18() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V8_ATTACHMENTS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            InstaDmDatabase.MIGRATION_17_18.migrate(db)
            db.query("SELECT transcript FROM attachments LIMIT 0").use { cursor ->
                assertEquals("transcript column is missing", 1, cursor.columnCount)
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    @Test
    fun createsBlockedUsersTableOnV18ToV19() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            InstaDmDatabase.MIGRATION_18_19.migrate(db)
            db.execSQL(
                "INSERT INTO blocked_users (ig_id, fbid, name, username, avatar_url, blocked_at) " +
                    "VALUES ('ig-maya', 100, 'Maya Chen', 'maya.chen', '', 1700000000000)",
            )
            db.query(
                "SELECT name, username FROM blocked_users WHERE ig_id = 'ig-maya'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Maya Chen", cursor.getString(0))
                assertEquals("maya.chen", cursor.getString(1))
            }
        } finally {
            helper.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    private companion object {
        const val TEST_DB = "instadm-migration-test"
        const val V13_MESSAGES =
            "CREATE TABLE IF NOT EXISTS `messages` (" +
                "`id` TEXT NOT NULL, `local_id` TEXT, `thread_id` TEXT NOT NULL, " +
                "`sender_fbid` INTEGER NOT NULL, `sender_name` TEXT NOT NULL, " +
                "`timestamp_ms` INTEGER NOT NULL, `kind` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                "`mentions_json` TEXT NOT NULL, `reply_to_id` TEXT NOT NULL, " +
                "`reply_to_text` TEXT NOT NULL, `reply_to_sender` TEXT NOT NULL, " +
                "`reply_to_is_from_viewer` INTEGER NOT NULL, `reply_to_kind` TEXT NOT NULL, " +
                "`reply_to_media_count` INTEGER NOT NULL, `otid` TEXT NOT NULL, " +
                "`is_from_viewer` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                "`seen` INTEGER NOT NULL, `media_count` INTEGER NOT NULL, " +
                "`edited_at` INTEGER NOT NULL, `edit_history_json` TEXT NOT NULL, " +
                "`deleted_at` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`thread_id`) REFERENCES `threads`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"

        const val V15_PARTICIPANTS =
            "CREATE TABLE IF NOT EXISTS `participants` (" +
                "`thread_id` TEXT NOT NULL, `ig_user_id` TEXT NOT NULL, " +
                "`fbid` INTEGER NOT NULL, `username` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`avatar_url` TEXT NOT NULL, `is_viewer` INTEGER NOT NULL, " +
                "PRIMARY KEY(`thread_id`, `ig_user_id`))"

        const val V6_THREADS =
            "CREATE TABLE IF NOT EXISTS `threads` (" +
                "`id` TEXT NOT NULL, `oldest_cursor` TEXT NOT NULL, " +
                "`has_more_older` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        const val V1_ATTACHMENTS =
            "CREATE TABLE IF NOT EXISTS `attachments` (" +
                "`message_id` TEXT NOT NULL, `part_index` INTEGER NOT NULL, " +
                "`kind` TEXT NOT NULL, `remote_fbid` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`preview_url` TEXT NOT NULL, `width` INTEGER NOT NULL, " +
                "`height` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, " +
                "`mime_type` TEXT NOT NULL, `local_path` TEXT NOT NULL, " +
                "`download_state` TEXT NOT NULL, PRIMARY KEY(`message_id`, `part_index`), " +
                "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        const val V3_ATTACHMENTS =
            "CREATE TABLE IF NOT EXISTS `attachments` (" +
                "`message_id` TEXT NOT NULL, `part_index` INTEGER NOT NULL, " +
                "`kind` TEXT NOT NULL, `remote_fbid` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`preview_url` TEXT NOT NULL, `width` INTEGER NOT NULL, " +
                "`height` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, " +
                "`mime_type` TEXT NOT NULL, `local_path` TEXT NOT NULL, " +
                "`waveform` TEXT, `download_state` TEXT NOT NULL, " +
                "PRIMARY KEY(`message_id`, `part_index`), " +
                "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        const val V4_ATTACHMENTS =
            "CREATE TABLE IF NOT EXISTS `attachments` (" +
                "`message_id` TEXT NOT NULL, `part_index` INTEGER NOT NULL, " +
                "`kind` TEXT NOT NULL, `remote_fbid` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`preview_url` TEXT NOT NULL, `width` INTEGER NOT NULL, " +
                "`height` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, " +
                "`mime_type` TEXT NOT NULL, `local_path` TEXT NOT NULL, " +
                "`waveform` TEXT, `view_once` INTEGER NOT NULL, " +
                "`view_mode` TEXT NOT NULL, `download_state` TEXT NOT NULL, " +
                "PRIMARY KEY(`message_id`, `part_index`), " +
                "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        const val V5_ATTACHMENTS =
            "CREATE TABLE IF NOT EXISTS `attachments` (" +
                "`message_id` TEXT NOT NULL, `part_index` INTEGER NOT NULL, " +
                "`kind` TEXT NOT NULL, `remote_fbid` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`preview_url` TEXT NOT NULL, `width` INTEGER NOT NULL, " +
                "`height` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, " +
                "`mime_type` TEXT NOT NULL, `local_path` TEXT NOT NULL, " +
                "`waveform` TEXT, `view_once` INTEGER NOT NULL, " +
                "`view_mode` TEXT NOT NULL, `target_id` TEXT NOT NULL, " +
                "`shortcode` TEXT NOT NULL, `download_state` TEXT NOT NULL, " +
                "PRIMARY KEY(`message_id`, `part_index`), " +
                "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        const val V8_ATTACHMENTS =
            "CREATE TABLE IF NOT EXISTS `attachments` (" +
                "`message_id` TEXT NOT NULL, `part_index` INTEGER NOT NULL, " +
                "`kind` TEXT NOT NULL, `remote_fbid` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`preview_url` TEXT NOT NULL, `width` INTEGER NOT NULL, " +
                "`height` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, " +
                "`mime_type` TEXT NOT NULL, `local_path` TEXT NOT NULL, " +
                "`waveform` TEXT, `view_once` INTEGER NOT NULL, " +
                "`view_mode` TEXT NOT NULL, `target_id` TEXT NOT NULL, " +
                "`shortcode` TEXT NOT NULL, `target_url` TEXT NOT NULL, " +
                "`download_state` TEXT NOT NULL, " +
                "PRIMARY KEY(`message_id`, `part_index`), " +
                "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        const val V2_MESSAGES =
            "CREATE TABLE IF NOT EXISTS `messages` (" +
                "`id` TEXT NOT NULL, `local_id` TEXT, `thread_id` TEXT NOT NULL, " +
                "`sender_fbid` INTEGER NOT NULL, `sender_name` TEXT NOT NULL, " +
                "`timestamp_ms` INTEGER NOT NULL, `kind` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                "`reply_to_id` TEXT NOT NULL, `otid` TEXT NOT NULL, " +
                "`is_from_viewer` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                "`seen` INTEGER NOT NULL, `media_count` INTEGER NOT NULL, " +
                "`edited_at` INTEGER NOT NULL, `deleted_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`), FOREIGN KEY(`thread_id`) REFERENCES `threads`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
    }
}
