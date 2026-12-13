package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.integration.ForkPreferenceCodec
import io.github.mikeyphw.instadmx.integration.ForkSettingsPort
import io.github.mikeyphw.instadmx.integration.ForkSettingsSnapshot
import io.github.mikeyphw.instadmx.settings.ForkPreferences
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncSettings
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/**
 * Process-scoped settings backed by SharedPreferences. Compose state makes
 * changes observable app-wide; the store is written from the main thread and
 * read by the UI and by protocol helpers when they act.
 */
@Stable
class SettingsStore(
    initial: AppSettings = AppSettings(),
    initialAppearanceRevision: Long = 0,
    private val persistWithRevision: ((AppSettings, Long) -> Unit)? = null,
    private val persist: (AppSettings) -> Unit = {},
) : ForkSettingsPort {
    private data class State(val settings: AppSettings, val revision: Long)
    private var state by mutableStateOf(State(initial, initialAppearanceRevision))
    val current: AppSettings get() = state.settings
    val appearanceRevision: Long get() = state.revision

    override val forkSnapshot: ForkSettingsSnapshot
        get() = state.let { it.settings.forkSettingsSnapshot(it.revision) }

    fun setThemeMode(value: ThemeMode) = update { it.copy(themeMode = value) }

    fun setDynamicColor(value: Boolean) = update { it.copy(dynamicColor = value) }

    override fun setAppearanceProfile(profile: AppearanceProfile) = replaceAppearance(profile)

    override fun applyAppearanceDraft(draft: AppearanceDraft): Boolean {
        if (!forkSnapshot.canApply(draft)) return false
        replaceAppearance(draft.value)
        return true
    }

    private fun replaceAppearance(profile: AppearanceProfile) {
        val previous = state
        val next = previous.settings.withAppearanceProfile(profile)
        state = State(next, previous.revision + 1)
        if (next != previous.settings || persistWithRevision != null) saveCurrent()
    }

    fun setDoubleTapEmoji(value: String) =
        update { it.copy(doubleTapEmoji = normalizeDoubleTapEmoji(value)) }

    fun setSendTypingIndicators(value: Boolean) =
        update { it.copy(sendTypingIndicators = value) }

    fun setSendReadReceipts(value: Boolean) =
        update { it.copy(sendReadReceipts = value) }

    fun setShowOnlineStatus(value: Boolean) =
        update { it.copy(showOnlineStatus = value) }

    fun setShowNotificationPreviews(value: Boolean) =
        update { it.copy(showNotificationPreviews = value) }

    fun setBackgroundSyncMode(value: BackgroundSyncMode) =
        update { it.copy(backgroundSyncMode = value, adaptiveSync = it.adaptiveSync.copy(enabled = false)) }

    fun setAdaptiveSyncSettings(value: AdaptiveSyncSettings) = update {
        it.copy(
            backgroundSyncMode = if (value.enabled) BackgroundSyncMode.Periodic else it.backgroundSyncMode,
            adaptiveSync = value,
        )
    }

    fun setVoiceBackgroundPlayback(value: Boolean) =
        update { it.copy(voiceBackgroundPlayback = value) }

    override fun setMediaCacheLimit(value: MediaCacheLimit) = update { it.copy(mediaCacheLimit = value) }

    fun setAutoCheckUpdates(value: Boolean) =
        update { it.copy(autoCheckUpdates = value) }

    fun setNotesEnabled(value: Boolean) =
        update { it.copy(notesEnabled = value) }

    fun setVoiceTranscriptionConsent(value: Boolean) =
        update { it.copy(voiceTranscriptionConsent = value) }

    fun reset() {
        state = State(AppSettings(), state.revision + 1)
        saveCurrent()
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        val previous = state
        val next = transform(previous.settings)
        if (next == previous.settings) return
        val revision = if (next.appearanceProfile() != previous.settings.appearanceProfile()) previous.revision + 1 else previous.revision
        state = State(next, revision)
        saveCurrent()
    }

    private fun saveCurrent() {
        val saved = state
        if (persistWithRevision != null) persistWithRevision.invoke(saved.settings, saved.revision) else persist(saved.settings)
    }

    companion object {
        private const val PREFS = "instadm.settings"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_DOUBLE_TAP_EMOJI = "double_tap_emoji"
        private const val KEY_SEND_TYPING = "send_typing"
        private const val KEY_SEND_READ_RECEIPTS = "send_read_receipts"
        private const val KEY_SHOW_ONLINE_STATUS = "show_online_status"
        private const val KEY_NOTIFICATION_PREVIEWS = "notification_previews"
        private const val KEY_BACKGROUND_SYNC_MODE = "background_sync_mode"
        private const val KEY_VOICE_BACKGROUND = "voice_background_playback"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_NOTES_ENABLED = "notes_enabled"
        private const val KEY_VOICE_TRANSCRIPTION_CONSENT = "voice_transcription_consent"

        fun create(context: Context): SettingsStore {
            val prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val fork = ForkPreferences.load(prefs)
            val initial = runCatching { load(prefs, fork) }.getOrDefault(AppSettings(chatAppearance = fork.chat, mediaCacheLimit = fork.cacheLimit))
            return SettingsStore(initial, fork.revision, persistWithRevision = { settings, epoch -> save(prefs, settings, epoch) })
        }

        private fun load(prefs: SharedPreferences, fork: ForkPreferenceCodec.Stored): AppSettings {
            val defaults = AppSettings()
            return AppSettings(
                chatAppearance = fork.chat,
                themeMode = ThemeMode.fromStored(prefs.stringOr(KEY_THEME_MODE, null)),
                dynamicColor = prefs.booleanOr(KEY_DYNAMIC_COLOR, defaults.dynamicColor),
                doubleTapEmoji = normalizeDoubleTapEmoji(
                    prefs.stringOr(KEY_DOUBLE_TAP_EMOJI, defaults.doubleTapEmoji).orEmpty(),
                ),
                sendTypingIndicators = prefs.booleanOr(
                    KEY_SEND_TYPING,
                    defaults.sendTypingIndicators,
                ),
                sendReadReceipts = prefs.booleanOr(
                    KEY_SEND_READ_RECEIPTS,
                    defaults.sendReadReceipts,
                ),
                showOnlineStatus = prefs.booleanOr(
                    KEY_SHOW_ONLINE_STATUS,
                    defaults.showOnlineStatus,
                ),
                showNotificationPreviews = prefs.booleanOr(
                    KEY_NOTIFICATION_PREVIEWS,
                    defaults.showNotificationPreviews,
                ),
                backgroundSyncMode = BackgroundSyncMode.fromStored(
                    prefs.stringOr(KEY_BACKGROUND_SYNC_MODE, null),
                ),
                voiceBackgroundPlayback = prefs.booleanOr(
                    KEY_VOICE_BACKGROUND,
                    defaults.voiceBackgroundPlayback,
                ),
                mediaCacheLimit = fork.cacheLimit,
                adaptiveSync = ForkPreferences.loadAdaptiveSync(prefs),
                autoCheckUpdates = prefs.booleanOr(
                    KEY_AUTO_CHECK_UPDATES,
                    defaults.autoCheckUpdates,
                ),
                notesEnabled = prefs.booleanOr(
                    KEY_NOTES_ENABLED,
                    defaults.notesEnabled,
                ),
                voiceTranscriptionConsent = prefs.booleanOr(
                    KEY_VOICE_TRANSCRIPTION_CONSENT,
                    defaults.voiceTranscriptionConsent,
                ),
            )
        }

        private fun SharedPreferences.stringOr(key: String, default: String?): String? =
            runCatching { getString(key, default) }.getOrDefault(default)

        private fun SharedPreferences.booleanOr(key: String, default: Boolean): Boolean =
            runCatching { getBoolean(key, default) }.getOrDefault(default)

        private fun save(prefs: SharedPreferences, settings: AppSettings, revision: Long) {
            prefs.edit {
                ForkPreferences.save(this, settings.forkSettingsSnapshot(revision))
                ForkPreferences.saveAdaptiveSync(this, settings.adaptiveSync)
                putString(KEY_THEME_MODE, settings.themeMode.storedValue)
                putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
                putString(KEY_DOUBLE_TAP_EMOJI, settings.doubleTapEmoji)
                putBoolean(KEY_SEND_TYPING, settings.sendTypingIndicators)
                putBoolean(KEY_SEND_READ_RECEIPTS, settings.sendReadReceipts)
                putBoolean(KEY_SHOW_ONLINE_STATUS, settings.showOnlineStatus)
                putBoolean(KEY_NOTIFICATION_PREVIEWS, settings.showNotificationPreviews)
                putString(KEY_BACKGROUND_SYNC_MODE, settings.backgroundSyncMode.storedValue)
                putBoolean(KEY_VOICE_BACKGROUND, settings.voiceBackgroundPlayback)
                putBoolean(KEY_AUTO_CHECK_UPDATES, settings.autoCheckUpdates)
                putBoolean(KEY_NOTES_ENABLED, settings.notesEnabled)
                putBoolean(KEY_VOICE_TRANSCRIPTION_CONSENT, settings.voiceTranscriptionConsent)
            }
        }
    }
}
