package com.goldrift.instadm

import com.goldrift.instadm.data.ReplySnapshot
import com.goldrift.instadm.ui.inbox.InboxNote
import com.goldrift.instadm.ui.inbox.NoteMusic
import com.goldrift.instadm.ui.inbox.findNoteIdForQuote
import com.goldrift.instadm.ui.inbox.toInboxNote
import com.goldrift.instadm.ui.inbox.toNotesTray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesMappingTest {
    @Test
    fun mapsPlainAndMusicNotesFromTheTray() {
        val tray = JSONObject(
            """
            {
              "protocol_version": "1",
              "items": [
                {
                  "tray_item_id": "tray-1",
                  "type": "note",
                  "text": "shipping today",
                  "audience": 0,
                  "note_style": 0,
                  "is_emoji_only": false,
                  "created_at_ms": 1765000200000,
                  "author": {
                    "ig_id": "17841400000000042",
                    "fbid": 555002,
                    "username": "maya.chen",
                    "name": "Maya Chen",
                    "avatar_url": "https://cdn.example.invalid/maya.jpg",
                    "is_viewer": false
                  }
                },
                {
                  "tray_item_id": "tray-2",
                  "type": "note",
                  "text": "",
                  "note_style": 1,
                  "is_emoji_only": true,
                  "created_at_ms": 1765000300000,
                  "author": {
                    "ig_id": "17841400000000007",
                    "fbid": 555007,
                    "username": "theo",
                    "name": "Theo",
                    "is_viewer": true
                  },
                  "music": {
                    "title": "Example Song",
                    "artist": "Example Artist",
                    "cover_artwork_url": "https://cdn.example.invalid/cover.jpg",
                    "audio_url": "https://cdn.example.invalid/preview.mp3",
                    "audio_cluster_id": "12345",
                    "start_time_ms": 11000,
                    "is_explicit": true
                  }
                }
              ]
            }
            """.trimIndent(),
        )

        val notes = tray.toNotesTray()

        assertEquals(2, notes.size)
        val plain = notes[0]
        assertEquals("tray-1", plain.trayItemId)
        assertEquals("shipping today", plain.text)
        assertEquals(0, plain.audience)
        assertEquals(0, plain.noteStyle)
        assertFalse(plain.isEmojiOnly)
        assertEquals(1_765_000_200_000L, plain.createdAtMs)
        assertEquals("17841400000000042", plain.authorIgId)
        assertEquals(555_002L, plain.authorFbid)
        assertEquals("maya.chen", plain.authorUsername)
        assertEquals("Maya Chen", plain.authorName)
        assertEquals("https://cdn.example.invalid/maya.jpg", plain.authorAvatarUrl)
        assertFalse(plain.isViewer)
        assertNull(plain.music)

        val music = notes[1]
        assertEquals(1, music.noteStyle)
        assertTrue(music.isEmojiOnly)
        assertTrue(music.isViewer)
        assertEquals("", music.text)
        val song = requireNotNull(music.music)
        assertEquals("Example Song", song.title)
        assertEquals("Example Artist", song.artist)
        assertEquals("https://cdn.example.invalid/cover.jpg", song.coverArtworkUrl)
        assertEquals("https://cdn.example.invalid/preview.mp3", song.audioUrl)
        assertEquals("12345", song.audioClusterId)
        assertEquals(11_000L, song.startTimeMs)
        assertTrue(song.isExplicit)
    }

    @Test
    fun skipsNonNoteAndIdLessItems() {
        val tray = JSONObject()
            .put(
                "items",
                org.json.JSONArray()
                    .put(JSONObject().put("tray_item_id", "x").put("type", "story").put("text", "hi"))
                    .put(JSONObject().put("type", "note").put("text", "no id"))
                    .put(JSONObject().put("tray_item_id", "ok").put("type", "note").put("text", "kept")),
            )

        val notes = tray.toNotesTray()

        assertEquals(1, notes.size)
        assertEquals("ok", notes[0].trayItemId)
        assertEquals("", notes[0].authorName)
        assertEquals(0L, notes[0].authorFbid)
    }

    @Test
    fun createResultParsesAsSingleNote() {
        val created = JSONObject(
            """
            {
              "tray_item_id": "tray-new",
              "type": "note",
              "text": "hello inbox",
              "created_at_ms": 1765000400000,
              "author": {"ig_id": "17841400000000007", "username": "you", "is_viewer": true}
            }
            """.trimIndent(),
        )

        val note = created.toInboxNote()

        assertEquals("tray-new", note?.trayItemId)
        assertEquals("hello inbox", note?.text)
        assertTrue(note?.isViewer == true)
        assertNull(JSONObject().put("text", "x").toInboxNote())
    }

    @Test
    fun deduplicatesTrayItemsById() {
        val tray = JSONObject()
            .put(
                "items",
                org.json.JSONArray()
                    .put(JSONObject().put("tray_item_id", "dup").put("type", "note").put("text", "first"))
                    .put(JSONObject().put("tray_item_id", "dup").put("type", "note").put("text", "second"))
                    .put(JSONObject().put("tray_item_id", "other").put("type", "note").put("text", "kept")),
            )

        val notes = tray.toNotesTray()

        assertEquals(listOf("dup", "other"), notes.map { it.trayItemId })
        assertEquals("first", notes[0].text)
    }

    @Test
    fun findNoteIdForQuoteIgnoresBlankTextAndBlankSenderMatches() {
        val notes = listOf(
            InboxNote(
                trayItemId = "music-1",
                text = "",
                authorName = "",
                isViewer = false,
                music = NoteMusic(title = "Song A"),
            ),
            InboxNote(
                trayItemId = "text-2",
                text = "shipping today",
                authorName = "Maya Chen",
                isViewer = false,
            ),
        )

        // Blank quote text and blank sender name must not match the blank-text music note.
        val blankQuote = ReplySnapshot(
            id = "",
            senderName = "",
            isFromViewer = false,
            kind = "note",
            text = "",
        )
        assertNull(notes.findNoteIdForQuote(blankQuote))

        // Music title match still works.
        val musicQuote = ReplySnapshot(
            id = "",
            senderName = "Someone",
            isFromViewer = false,
            kind = "note",
            text = "Song A",
        )
        assertEquals("music-1", notes.findNoteIdForQuote(musicQuote))

        // Sender fallback still works when senderName is non-blank.
        val senderFallbackQuote = ReplySnapshot(
            id = "",
            senderName = "Maya Chen",
            isFromViewer = false,
            kind = "note",
            text = "older text",
        )
        assertEquals("text-2", notes.findNoteIdForQuote(senderFallbackQuote))
    }
}
