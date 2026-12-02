package io.github.mikeyphw.instadmx.settings

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.MediaCacheLimit
import com.goldrift.instadm.data.ThemeMode
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.integration.ForkSettingsSnapshot
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ForkPreferencesInstrumentedTest {
    @Test fun existingKeysRoundTripWithoutWritingUnrelatedPreferences() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "instadmx-m12-test-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            val initial = AppearanceProfile(ThemeMode.Dark, false, ChatAppearance(fontPercent = 125))
            assertTrue(prefs.edit().putString("chat_appearance", initial.encode())
                .putLong("appearance_revision", 7).putInt("media_cache_limit_mib", 500)
                .putBoolean("send_read_receipts", false).putString("theme_mode", "light").commit())
            val read = ForkPreferences.load(prefs)
            assertEquals(initial.chat, read.chat)
            assertEquals(7L, read.revision)
            assertEquals(MediaCacheLimit.Large, read.cacheLimit)
            val snapshot = ForkSettingsSnapshot(initial.copy(chat = ChatAppearance(amoled = true)),
                8, MediaCacheLimit.ExtraLarge)
            val editor = prefs.edit()
            ForkPreferences.save(editor, snapshot)
            assertTrue(editor.commit())
            assertEquals(snapshot.appearance.chat, ForkPreferences.load(prefs).chat)
            assertEquals(8L, ForkPreferences.load(prefs).revision)
            assertEquals(1024, prefs.getInt("media_cache_limit_mib", 0))
            assertEquals(false, prefs.getBoolean("send_read_receipts", true))
            assertEquals("light", prefs.getString("theme_mode", null))
            // Wrong types in one field must not discard the valid other fields.
            assertTrue(prefs.edit().putBoolean("chat_appearance", true).commit())
            val corrupt = ForkPreferences.load(prefs)
            assertEquals(ChatAppearance(), corrupt.chat)
            assertEquals(8L, corrupt.revision)
            assertEquals(MediaCacheLimit.ExtraLarge, corrupt.cacheLimit)
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}
