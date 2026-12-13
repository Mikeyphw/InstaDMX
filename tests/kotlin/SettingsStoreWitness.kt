import android.content.Context
import android.content.SharedPreferences
import com.goldrift.instadm.data.*
import io.github.mikeyphw.instadmx.appearance.*
import io.github.mikeyphw.instadmx.integration.ForkSettingsPort
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncSettings

private class Preferences : SharedPreferences {
    val values = mutableMapOf<String, Any?>()
    val writes = mutableListOf<Map<String, Any?>>()
    override fun getString(key: String, default: String?) = if (key in values) values[key] as String? else default
    override fun getBoolean(key: String, default: Boolean) = if (key in values) values[key] as Boolean else default
    override fun getLong(key: String, default: Long) = if (key in values) values[key] as Long else default
    override fun getInt(key: String, default: Int) = if (key in values) values[key] as Int else default
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        val pending = mutableMapOf<String, Any?>()
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun apply() { writes.add(pending.toMap()); values.putAll(pending) }
    }
}

private val expectedKeys = setOf(
    "chat_appearance", "appearance_revision", "media_cache_limit_mib",
    "instadmx_adaptive_sync_enabled", "instadmx_adaptive_sync_standby_minutes", "instadmx_adaptive_sync_quiet_minutes",
    "theme_mode", "dynamic_color", "double_tap_emoji", "send_typing", "send_read_receipts",
    "show_online_status", "notification_previews", "background_sync_mode", "voice_background_playback",
    "auto_check_updates", "notes_enabled", "voice_transcription_consent",
)

fun main() {
    val prefs = Preferences()
    val context = object : Context() {
        override val applicationContext: Context get() = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            check(name == "instadm.settings" && mode == MODE_PRIVATE)
            return prefs
        }
    }
    prefs.values.putAll(mapOf(
        "chat_appearance" to "instadmx-appearance-v2\ndark\ntrue\ntrue\n#112233\n-\n-\nOcean\n18\n125\nCompact\nfalse\ntrue\n",
        "theme_mode" to "light", "dynamic_color" to false, "appearance_revision" to 7L,
        "media_cache_limit_mib" to 500, "background_sync_mode" to "periodic", "send_read_receipts" to false,
        "send_typing" to false, "notification_previews" to false, "voice_background_playback" to false,
        "show_online_status" to false, "notes_enabled" to false, "voice_transcription_consent" to true,
        "auto_check_updates" to false, "double_tap_emoji" to "🧪", "foreign_key" to "keep",
    ))
    val store = SettingsStore.create(context)
    val port: ForkSettingsPort = store
    val old = port.forkSnapshot
    check(old.appearance.themeMode == AppearanceThemeMode.Light && !old.appearance.dynamicColor)
    check(old.appearance.chat.accentRgb == 0x112233 && old.appearanceRevision == 7L)
    check(store.current.backgroundSyncMode == BackgroundSyncMode.Periodic && !store.current.sendReadReceipts)
    check(!store.current.showOnlineStatus && !store.current.notesEnabled && store.current.voiceTranscriptionConsent)
    val draft = AppearanceDraft(old.appearance, revision = old.appearanceRevision).editColor(AppearanceColorSlot.Accent, "#445566")
    port.setMediaCacheLimit(MediaCacheLimit.ExtraLarge)
    store.setBackgroundSyncMode(BackgroundSyncMode.Live)
    check(port.forkSnapshot.appearanceRevision == 7L)
    check(port.applyAppearanceDraft(draft) && !port.applyAppearanceDraft(draft))
    check(prefs.writes.size == 3 && prefs.writes.all { it.keys == expectedKeys && it["show_online_status"] == false && it["notes_enabled"] == false && it["voice_transcription_consent"] == true })
    check(prefs.values["theme_mode"] == "light" && prefs.values["appearance_revision"] == 8L && prefs.values["media_cache_limit_mib"] == 1024)
    check(prefs.values["foreign_key"] == "keep")
    val reload = SettingsStore.create(context)
    check(reload.current == store.current && reload.forkSnapshot == store.forkSnapshot)
    check(!reload.applyAppearanceDraft(draft))
    val savedProfile = prefs.values["chat_appearance"]
    prefs.values["chat_appearance"] = true
    val corrupt = SettingsStore.create(context)
    check(corrupt.current.chatAppearance == ChatAppearance() && corrupt.appearanceRevision == 8L)
    check(corrupt.current.mediaCacheLimit == MediaCacheLimit.ExtraLarge && !corrupt.current.sendReadReceipts)
    prefs.values["chat_appearance"] = savedProfile
    prefs.values["media_cache_limit_mib"] = "bad"
    val badCache = SettingsStore.create(context)
    check(badCache.current.chatAppearance == reload.current.chatAppearance && badCache.appearanceRevision == 8L)
    check(badCache.current.mediaCacheLimit == MediaCacheLimit.Standard)
    prefs.values["media_cache_limit_mib"] = 1024
    prefs.values["appearance_revision"] = "bad"
    val badRevision = SettingsStore.create(context)
    check(badRevision.current.chatAppearance == reload.current.chatAppearance && badRevision.appearanceRevision == 0L)
    check(badRevision.current.mediaCacheLimit == MediaCacheLimit.ExtraLarge)
    prefs.values["appearance_revision"] = 8L
    check(prefs.writes.size == 3)
    reload.setAppearanceProfile(AppearanceProfile())
    val appearanceReset = SettingsStore.create(context)
    check(appearanceReset.forkSnapshot.appearance == AppearanceProfile() && appearanceReset.appearanceRevision == 9L)
    check(appearanceReset.current.mediaCacheLimit == MediaCacheLimit.ExtraLarge)
    with(appearanceReset.current) {
        check(!sendReadReceipts && !sendTypingIndicators && !showNotificationPreviews && !voiceBackgroundPlayback && !autoCheckUpdates)
        check(!showOnlineStatus && !notesEnabled && voiceTranscriptionConsent)
        check(doubleTapEmoji == "🧪" && backgroundSyncMode == BackgroundSyncMode.Live)
    }
    appearanceReset.reset()
    check(SettingsStore.create(context).current == AppSettings() && prefs.values["appearance_revision"] == 10L)
    check(prefs.values["foreign_key"] == "keep" && prefs.writes.size == 5)
    val adaptiveStore = SettingsStore.create(context)
    check(!adaptiveStore.current.usesAdaptiveSync)
    val revision = adaptiveStore.appearanceRevision
    adaptiveStore.setAdaptiveSyncSettings(AdaptiveSyncSettings(true, 30, 10))
    check(adaptiveStore.current.usesAdaptiveSync && adaptiveStore.current.backgroundSyncMode == BackgroundSyncMode.Periodic)
    check(SettingsStore.create(context).current == adaptiveStore.current)
    check(adaptiveStore.appearanceRevision == revision && prefs.writes.last().keys == expectedKeys)
    adaptiveStore.setBackgroundSyncMode(BackgroundSyncMode.Live)
    check(!adaptiveStore.current.usesAdaptiveSync && adaptiveStore.current.adaptiveSync == AdaptiveSyncSettings(false, 30, 10))
    adaptiveStore.setBackgroundSyncMode(BackgroundSyncMode.Periodic)
    check(!adaptiveStore.current.usesAdaptiveSync)
    prefs.values["instadmx_adaptive_sync_enabled"] = "corrupt"
    prefs.values["instadmx_adaptive_sync_standby_minutes"] = -1
    prefs.values["instadmx_adaptive_sync_quiet_minutes"] = "corrupt"
    check(SettingsStore.create(context).current.adaptiveSync == AdaptiveSyncSettings())
    adaptiveStore.setShowOnlineStatus(false)
    adaptiveStore.setNotesEnabled(false)
    adaptiveStore.setVoiceTranscriptionConsent(true)
    check(SettingsStore.create(context).current == adaptiveStore.current)
    check(!adaptiveStore.current.showOnlineStatus && !adaptiveStore.current.notesEnabled && adaptiveStore.current.voiceTranscriptionConsent)
    check(prefs.writes.all { it.keys == expectedKeys } && prefs.values["foreign_key"] == "keep")
    println("PASS: production SettingsStore/codec with controlled JVM preference fixture; atomic editor writes, reload, stale drafts, reset, adaptive mode independence, corruption isolation and upstream preference preservation")
}
