package com.goldrift.instadm

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.db.InstaDmDatabase
import com.goldrift.instadm.data.db.MessageEntity
import com.goldrift.instadm.data.db.ThreadEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageFtsTest {
    private lateinit var db: InstaDmDatabase

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, InstaDmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun indexedQueryFindsCachedMessageText() = runBlocking {
        seedMessages()

        val hits = db.messages().searchMessages("\"lights*\"", 10)

        assertEquals(listOf("m-1"), hits.map { it.message.id })
        assertEquals("the one with the string lights?", hits.single().message.text)
    }

    @Test
    fun scanFallbackKeepsInfixMatching() = runBlocking {
        seedMessages()

        val hits = db.messages().searchMessagesLike("tring l", 10)

        assertEquals(listOf("m-1"), hits.map { it.message.id })
    }

    private suspend fun seedMessages() {
        db.threads().upsert(ThreadEntity(id = "t-1", title = "Maya"))
        db.messages().upsertMessages(
            listOf(
                MessageEntity(
                    id = "m-1",
                    threadId = "t-1",
                    text = "the one with the string lights?",
                    timestampMs = 100L,
                ),
                MessageEntity(
                    id = "m-2",
                    threadId = "t-1",
                    text = "",
                    kind = "image",
                    timestampMs = 200L,
                ),
            ),
        )
    }
}
