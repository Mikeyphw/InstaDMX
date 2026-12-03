package io.github.mikeyphw.instadmx.settings

import io.github.mikeyphw.instadmx.appearance.AppearanceThemeMode
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.data.SettingsStore
import com.goldrift.instadm.data.ThemeMode
import com.goldrift.instadm.data.MediaCacheLimit
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceColorSlot
import io.github.mikeyphw.instadmx.appearance.InboxAppearance
import io.github.mikeyphw.instadmx.appearance.InboxDensity
import org.junit.Assert.assertFalse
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
            val initial = AppearanceProfile(AppearanceThemeMode.Dark, false, ChatAppearance(fontPercent = 125))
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

    @Test fun productionStoreReloadsLegacyPreferencesAndRejectsStaleDrafts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "instadmx-hf04-test-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        // Redirect only the actual production preference-file lookup, not its codec or writes.
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                assertEquals("instadm.settings", name)
                assertEquals(Context.MODE_PRIVATE, mode)
                return prefs
            }
        }
        val legacy = "instadmx-appearance-v3\ndark\ntrue\ntrue\n#112233\n-\n-\nOcean\n18\n125\nCompact\nfalse\ntrue\nSpacious\nfalse\ntrue\nfalse\ntrue\n"
        try {
            assertTrue(prefs.edit().putString("chat_appearance", legacy)
                .putLong("appearance_revision", 7).putInt("media_cache_limit_mib", 500)
                .putString("theme_mode", "light").putBoolean("dynamic_color", false)
                .putBoolean("send_read_receipts", false).putBoolean("send_typing", false)
                .putBoolean("notification_previews", false).putBoolean("voice_background_playback", false)
                .putBoolean("auto_check_updates", false).putString("background_sync_mode", "periodic")
                .putString("double_tap_emoji", "🧪").putString("foreign_key", "keep").commit())
            var outcome: Result<Unit>? = null
            instrumentation.runOnMainSync {
                outcome = runCatching {
                    val store = SettingsStore.create(isolated)
                    val first = store.forkSnapshot
                    assertEquals(ThemeMode.Light, store.current.themeMode)
                    assertEquals(AppearanceThemeMode.Light, first.appearance.themeMode)
                    assertFalse(first.appearance.dynamicColor)
                    assertEquals(0x112233, first.appearance.chat.accentRgb)
                    assertEquals(InboxAppearance(InboxDensity.Spacious, avatars = false, timestamps = false, filterBar = true), first.appearance.chat.inbox)
                    assertEquals(7L, first.appearanceRevision)
                    assertEquals(MediaCacheLimit.Large, first.mediaCacheLimit)
                    val draft = AppearanceDraft(first.appearance, revision = first.appearanceRevision)
                        .editColor(AppearanceColorSlot.Accent, "#445566")
                    store.setMediaCacheLimit(MediaCacheLimit.ExtraLarge)
                    store.setBackgroundSyncMode(BackgroundSyncMode.Live)
                    assertEquals(7L, store.forkSnapshot.appearanceRevision)
                    assertTrue(store.applyAppearanceDraft(draft))
                    assertFalse(store.applyAppearanceDraft(draft))
                    assertEquals(8L, store.forkSnapshot.appearanceRevision)
                    assertEquals(0x445566, store.current.chatAppearance.accentRgb)
                    assertEquals(1024, prefs.getInt("media_cache_limit_mib", 0))
                    assertEquals(8L, prefs.getLong("appearance_revision", 0))
                    assertEquals("light", prefs.getString("theme_mode", null))
                    assertEquals("keep", prefs.getString("foreign_key", null))
                    val reloaded = SettingsStore.create(isolated)
                    assertEquals(store.current, reloaded.current)
                    assertEquals(store.forkSnapshot, reloaded.forkSnapshot)
                    assertFalse(reloaded.applyAppearanceDraft(draft))
                    val savedProfile = prefs.getString("chat_appearance", null)
                    assertTrue(prefs.edit().putBoolean("chat_appearance", true).commit())
                    val malformed = SettingsStore.create(isolated)
                    assertEquals(ChatAppearance(), malformed.current.chatAppearance)
                    assertEquals(8L, malformed.appearanceRevision)
                    assertEquals(MediaCacheLimit.ExtraLarge, malformed.current.mediaCacheLimit)
                    assertFalse(malformed.current.sendReadReceipts)
                    assertTrue(prefs.edit().putString("chat_appearance", savedProfile)
                        .putString("media_cache_limit_mib", "bad").commit())
                    val badCache = SettingsStore.create(isolated)
                    assertEquals(reloaded.current.chatAppearance, badCache.current.chatAppearance)
                    assertEquals(8L, badCache.appearanceRevision)
                    assertEquals(MediaCacheLimit.Standard, badCache.current.mediaCacheLimit)
                    assertTrue(prefs.edit().putInt("media_cache_limit_mib", 1024)
                        .putString("appearance_revision", "bad").commit())
                    val badRevision = SettingsStore.create(isolated)
                    assertEquals(reloaded.current.chatAppearance, badRevision.current.chatAppearance)
                    assertEquals(0L, badRevision.appearanceRevision)
                    assertEquals(MediaCacheLimit.ExtraLarge, badRevision.current.mediaCacheLimit)
                    assertTrue(prefs.edit().putLong("appearance_revision", 8).commit())
                    reloaded.setAppearanceProfile(AppearanceProfile())
                    val resetAppearance = SettingsStore.create(isolated)
                    assertEquals(9L, resetAppearance.appearanceRevision)
                    assertEquals(AppearanceProfile(), resetAppearance.forkSnapshot.appearance)
                    assertEquals(MediaCacheLimit.ExtraLarge, resetAppearance.current.mediaCacheLimit)
                    assertFalse(resetAppearance.current.sendReadReceipts)
                    assertFalse(resetAppearance.current.sendTypingIndicators)
                    assertFalse(resetAppearance.current.showNotificationPreviews)
                    assertFalse(resetAppearance.current.voiceBackgroundPlayback)
                    assertFalse(resetAppearance.current.autoCheckUpdates)
                    assertEquals("🧪", resetAppearance.current.doubleTapEmoji)
                    assertEquals(BackgroundSyncMode.Live, resetAppearance.current.backgroundSyncMode)
                    resetAppearance.reset()
                    assertEquals(AppSettings(), SettingsStore.create(isolated).current)
                    assertEquals(10L, prefs.getLong("appearance_revision", 0))
                    assertEquals("keep", prefs.getString("foreign_key", null))
                }
            }
            checkNotNull(outcome).getOrThrow()
        } finally {
            // Wait for preceding asynchronous writes before removing the isolated file.
            prefs.edit().commit()
            context.deleteSharedPreferences(name)
        }
    }
}
