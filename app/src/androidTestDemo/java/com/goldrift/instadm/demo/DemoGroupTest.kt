package com.goldrift.instadm.demo

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.ChatStore
import com.goldrift.instadm.data.db.InstaDmDatabase
import com.goldrift.instadm.data.parseAdminUserIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Demo group mutations and thread deltas. Room and the demo snapshots only
 * exist on a device, so this lives in the demo androidTest source set.
 */
@RunWith(AndroidJUnit4::class)
class DemoGroupTest {
    private lateinit var context: Context
    private lateinit var db: InstaDmDatabase
    private lateinit var store: ChatStore
    private lateinit var seeder: DemoSeeder
    private lateinit var scope: CoroutineScope

    private val viewerIgId = "900000000000001"
    private val mayaIgId = "200000000000001"
    private val devIgId = "200000000000002"

    @Before
    fun setUp() = runBlocking {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, InstaDmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = ChatStore(db)
        seeder = DemoSeeder(store)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        seeder.ensureSeeded()
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    @Test
    fun adminChangesKeepEveryAdminAndTheViewerStatusOnTheResponseRoot() = runBlocking {
        val afterAdd = seeder.addAdmins("demo_design", listOf(devIgId))

        assertEquals(listOf(viewerIgId, mayaIgId, devIgId), afterAdd)
        val response = seeder.thread("demo_design")
        assertEquals(
            listOf(viewerIgId, mayaIgId, devIgId),
            response.getJSONArray("admin_user_ids").toStringList(),
        )
        assertTrue(response.getBoolean("viewer_is_admin"))

        store.ingestThread(response)
        val stored = store.threadWithParticipants("demo_design")!!.thread
        assertTrue(stored.viewerIsAdmin)
        assertEquals(
            listOf(viewerIgId, mayaIgId, devIgId),
            parseAdminUserIds(stored.adminUserIds),
        )

        val afterRemove = seeder.removeAdmins("demo_design", listOf(mayaIgId))
        assertEquals(listOf(viewerIgId, devIgId), afterRemove)
        store.ingestThread(seeder.thread("demo_design"))
        assertTrue(store.threadWithParticipants("demo_design")!!.thread.viewerIsAdmin)
    }

    @Test
    fun simulatedThreadDeltasUpdateTheTitleAndPhoto() = runBlocking {
        val protocol = DemoProtocol(context, store, seeder, scope)

        protocol.simulateThreadName("demo_design", "Design guild")
        assertEquals(
            "Design guild",
            seeder.thread("demo_design").getJSONObject("thread").getString("title"),
        )
        assertEquals(
            "Design guild",
            store.threadWithParticipants("demo_design")!!.thread.title,
        )

        protocol.simulateThreadImage("demo_design", "https://cdn.example.invalid/group.jpg")
        assertEquals(
            "https://cdn.example.invalid/group.jpg",
            seeder.thread("demo_design").getJSONObject("thread").getString("avatar_url"),
        )
        assertEquals(
            "https://cdn.example.invalid/group.jpg",
            store.threadWithParticipants("demo_design")!!.thread.avatarUrl,
        )

        protocol.simulateThreadImage("demo_design", "")
        assertEquals("", store.threadWithParticipants("demo_design")!!.thread.avatarUrl)
    }

    private fun JSONArray.toStringList(): List<String> = buildList(length()) {
        for (index in 0 until length()) add(optString(index))
    }
}
