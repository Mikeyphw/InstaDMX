package com.goldrift.instadm

import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceColorSlot
import com.goldrift.instadm.data.AppSettings
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.appearanceProfile
import com.goldrift.instadm.data.BackgroundSyncMode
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
        store.setBackgroundSyncMode(BackgroundSyncMode.Periodic)

        assertEquals(ThemeMode.Dark, store.current.themeMode)
        assertEquals("😂", store.current.doubleTapEmoji)
        assertFalse(store.current.sendTypingIndicators)
        assertEquals(BackgroundSyncMode.Periodic, store.current.backgroundSyncMode)
        assertEquals(4, writes.size)
        assertEquals(store.current, writes.last())
    }

    @Test
    fun settingTheSameValueDoesNotWriteAgain() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(persist = { writes += it })

        store.setSendReadReceipts(true)
        store.setDynamicColor(true)
        store.setBackgroundSyncMode(BackgroundSyncMode.Live)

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
            initial = AppSettings(
                themeMode = ThemeMode.Light,
                sendTypingIndicators = false,
                backgroundSyncMode = BackgroundSyncMode.Periodic,
            ),
            persist = { writes += it },
        )

        store.reset()

        assertEquals(AppSettings(), store.current)
        assertEquals(listOf(AppSettings()), writes)
    }
    @Test fun appearanceChangesAndResetPreserveUnrelatedPreferences() {
        val initial = AppSettings(sendReadReceipts = false, mediaCacheLimit = MediaCacheLimit.Large, backgroundSyncMode = BackgroundSyncMode.Periodic)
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
    @Test fun appearanceDraftCommitsOnceAndRejectsReplacementEvenWhenProfileIsEqual() {
        val initial = AppSettings(sendReadReceipts = false, mediaCacheLimit = MediaCacheLimit.Large, backgroundSyncMode = BackgroundSyncMode.Periodic)
        val writes = mutableListOf<Pair<AppSettings, Long>>()
        val store = SettingsStore(initial, 7, persistWithRevision = { settings, revision -> writes += settings to revision })
        val base = store.current.appearanceProfile()
        val stale = AppearanceDraft(base, revision = 7).editColor(AppearanceColorSlot.Accent, "#112233")
        store.setAppearanceProfile(base)
        assertEquals(8L, store.appearanceRevision)
        assertEquals(listOf(initial to 8L), writes)
        assertFalse(store.applyAppearanceDraft(stale))
        val current = AppearanceDraft(base, revision = 8).editColor(AppearanceColorSlot.Accent, "#112233")
        val invalid = current.editColor(AppearanceColorSlot.Incoming, "#f")
        assertFalse(store.applyAppearanceDraft(invalid))
        store.setShowNotificationPreviews(false)
        assertEquals(8L, store.appearanceRevision)
        assertTrue(store.applyAppearanceDraft(current))
        assertFalse(store.applyAppearanceDraft(current))
        assertEquals(9L, store.appearanceRevision)
        assertEquals(current.value, store.current.appearanceProfile())
        assertFalse(store.current.sendReadReceipts)
        assertFalse(store.current.showNotificationPreviews)
        assertEquals(MediaCacheLimit.Large, store.current.mediaCacheLimit)
        assertEquals(BackgroundSyncMode.Periodic, store.current.backgroundSyncMode)
        assertEquals(3, writes.size)
        assertEquals(store.current to 9L, writes.last())
    }

    @Test fun backgroundModeChangeDoesNotInvalidateAppearanceDraft() {
        val store = SettingsStore()
        val revision = store.appearanceRevision
        val draft = AppearanceDraft(store.current.appearanceProfile(), revision = revision)
            .editColor(AppearanceColorSlot.Accent, "#112233")
        store.setBackgroundSyncMode(BackgroundSyncMode.Periodic)
        assertEquals(revision, store.appearanceRevision)
        assertTrue(store.applyAppearanceDraft(draft))
        assertEquals(BackgroundSyncMode.Periodic, store.current.backgroundSyncMode)
        assertEquals(draft.value, store.current.appearanceProfile())
    }

    @Test fun changingAppearanceAwayAndBackDoesNotReviveAnOldDraft() {
        val store = SettingsStore()
        val base = store.current.appearanceProfile()
        val draft = AppearanceDraft(base, revision = store.appearanceRevision).editColor(AppearanceColorSlot.Outgoing, "#123456")
        store.setThemeMode(ThemeMode.Dark)
        store.setThemeMode(ThemeMode.System)
        assertEquals(base, store.current.appearanceProfile())
        assertFalse(store.applyAppearanceDraft(draft))
    }
}
