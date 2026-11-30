package com.goldrift.instadm

import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.AppearanceProfile
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.appearanceProfile
import com.goldrift.instadm.data.SettingsStore
import com.goldrift.instadm.data.ThemeMode
import com.goldrift.instadm.data.MediaCacheLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreTest {
    @Test
    fun settersNormalizeAndPersist() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(persist = { writes += it })

        store.setThemeMode(ThemeMode.Dark)
        store.setDoubleTapEmoji("  😂 ")
        store.setSendTypingIndicators(false)

        assertEquals(ThemeMode.Dark, store.current.themeMode)
        assertEquals("😂", store.current.doubleTapEmoji)
        assertFalse(store.current.sendTypingIndicators)
        assertEquals(3, writes.size)
        assertEquals(store.current, writes.last())
    }

    @Test
    fun settingTheSameValueDoesNotWriteAgain() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(persist = { writes += it })

        store.setSendReadReceipts(true)
        store.setDynamicColor(true)

        assertTrue(writes.isEmpty())
    }

    @Test
    fun voiceBackgroundPlaybackDefaultsOnAndPersists() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(persist = { writes += it })

        assertTrue(store.current.voiceBackgroundPlayback)

        store.setVoiceBackgroundPlayback(false)

        assertFalse(store.current.voiceBackgroundPlayback)
        assertEquals(listOf(store.current), writes)
    }

    @Test
    fun cacheLimitChangesPersistWithoutResettingOtherPreferences() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(AppSettings(sendReadReceipts = false), persist = { writes += it })
        assertEquals(250L * 1024 * 1024, store.current.mediaCacheLimit.bytes)
        store.setMediaCacheLimit(MediaCacheLimit.Large)
        store.setMediaCacheLimit(MediaCacheLimit.Large)
        assertEquals(500L * 1024 * 1024, store.current.mediaCacheLimit.bytes)
        assertFalse(store.current.sendReadReceipts)
        assertEquals(listOf(store.current), writes)
        assertEquals(MediaCacheLimit.Standard, MediaCacheLimit.fromStored(-1))
    }

    @Test
    fun resetRestoresDefaultsAndPersists() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(
            initial = AppSettings(themeMode = ThemeMode.Light, sendTypingIndicators = false),
            persist = { writes += it },
        )

        store.reset()

        assertEquals(AppSettings(), store.current)
        assertEquals(listOf(AppSettings()), writes)
    }
    @Test fun appearanceChangesAndResetPreserveUnrelatedPreferences() {
        val initial = AppSettings(sendReadReceipts = false, mediaCacheLimit = MediaCacheLimit.Large)
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(initial, persist = { writes += it })
        val custom = AppearanceProfile(ThemeMode.Dark, false, ChatAppearance(amoled = true, fontPercent = 125))
        store.setAppearanceProfile(custom)
        store.setAppearanceProfile(custom)
        assertEquals(custom, store.current.appearanceProfile())
        assertEquals(1, writes.size)
        store.setThemeMode(ThemeMode.Light)
        assertEquals(custom.chat, store.current.chatAppearance)
        store.setAppearanceProfile(AppearanceProfile())
        assertEquals(initial, store.current)
        assertEquals(3, writes.size)
    }
}
