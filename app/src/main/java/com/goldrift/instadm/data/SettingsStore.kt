package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.appearanceProfile
import io.github.mikeyphw.instadmx.appearance.withAppearanceProfile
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
) {
    var current by mutableStateOf(initial)
        private set

    var appearanceRevision by mutableStateOf(initialAppearanceRevision)
        private set

    fun setThemeMode(value: ThemeMode) = update { it.copy(themeMode = value) }

    fun setDynamicColor(value: Boolean) = update { it.copy(dynamicColor = value) }

    fun setAppearanceProfile(profile: AppearanceProfile) = replaceAppearance(profile)

    fun applyAppearanceDraft(draft: AppearanceDraft): Boolean {
        if (!draft.canApplyTo(current.appearanceProfile(), appearanceRevision)) return false
        replaceAppearance(draft.value)
        return true
    }

    private fun replaceAppearance(profile: AppearanceProfile) {
        val next = current.withAppearanceProfile(profile)
        val changed = next != current
        appearanceRevision++
        current = next
        if (changed || persistWithRevision != null) saveCurrent()
    }

    fun setDoubleTapEmoji(value: String) =
        update { it.copy(doubleTapEmoji = normalizeDoubleTapEmoji(value)) }

    fun setSendTypingIndicators(value: Boolean) =
        update { it.copy(sendTypingIndicators = value) }

    fun setSendReadReceipts(value: Boolean) =
        update { it.copy(sendReadReceipts = value) }

    fun setShowNotificationPreviews(value: Boolean) =
        update { it.copy(showNotificationPreviews = value) }

    fun setBackgroundSyncMode(value: BackgroundSyncMode) =
        update { it.copy(backgroundSyncMode = value) }

    fun setVoiceBackgroundPlayback(value: Boolean) =
        update { it.copy(voiceBackgroundPlayback = value) }

    fun setMediaCacheLimit(value: MediaCacheLimit) = update { it.copy(mediaCacheLimit = value) }

    fun setAutoCheckUpdates(value: Boolean) =
        update { it.copy(autoCheckUpdates = value) }

    fun reset() {
        appearanceRevision++
        current = AppSettings()
        saveCurrent()
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(current)
        if (next == current) return
        if (next.appearanceProfile() != current.appearanceProfile()) appearanceRevision++
        current = next
        saveCurrent()
    }

    private fun saveCurrent() {
        if (persistWithRevision != null) persistWithRevision.invoke(current, appearanceRevision) else persist(current)
    }

    companion object {
        private const val PREFS = "instadm.settings"
        private const val KEY_APPEARANCE_REVISION = "appearance_revision"
        private const val KEY_CHAT_APPEARANCE = "chat_appearance"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_DOUBLE_TAP_EMOJI = "double_tap_emoji"
        private const val KEY_SEND_TYPING = "send_typing"
        private const val KEY_SEND_READ_RECEIPTS = "send_read_receipts"
        private const val KEY_NOTIFICATION_PREVIEWS = "notification_previews"
        private const val KEY_BACKGROUND_SYNC_MODE = "background_sync_mode"
        private const val KEY_VOICE_BACKGROUND = "voice_background_playback"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_MEDIA_CACHE_LIMIT = "media_cache_limit_mib"

        fun create(context: Context): SettingsStore {
            val prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val initial = runCatching { load(prefs) }.getOrDefault(AppSettings())
            val revision = runCatching { prefs.getLong(KEY_APPEARANCE_REVISION, 0) }.getOrDefault(0)
            return SettingsStore(initial, revision, persistWithRevision = { settings, epoch -> save(prefs, settings, epoch) })
        }

        private fun load(prefs: SharedPreferences): AppSettings {
            val defaults = AppSettings()
            return AppSettings(
                chatAppearance = prefs.stringOr(KEY_CHAT_APPEARANCE, null)?.let { AppearanceProfile.decode(it) }?.chat ?: defaults.chatAppearance,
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
                mediaCacheLimit = MediaCacheLimit.fromStored(runCatching { prefs.getInt(KEY_MEDIA_CACHE_LIMIT, defaults.mediaCacheLimit.mebibytes) }.getOrDefault(defaults.mediaCacheLimit.mebibytes)),
                autoCheckUpdates = prefs.booleanOr(
                    KEY_AUTO_CHECK_UPDATES,
                    defaults.autoCheckUpdates,
                ),
            )
        }

        private fun SharedPreferences.stringOr(key: String, default: String?): String? =
            runCatching { getString(key, default) }.getOrDefault(default)

        private fun SharedPreferences.booleanOr(key: String, default: Boolean): Boolean =
            runCatching { getBoolean(key, default) }.getOrDefault(default)

        private fun save(prefs: SharedPreferences, settings: AppSettings, revision: Long) {
            prefs.edit {
                putLong(KEY_APPEARANCE_REVISION, revision)
                putString(KEY_CHAT_APPEARANCE, settings.appearanceProfile().encode())
                putString(KEY_THEME_MODE, settings.themeMode.storedValue)
                putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
                putString(KEY_DOUBLE_TAP_EMOJI, settings.doubleTapEmoji)
                putBoolean(KEY_SEND_TYPING, settings.sendTypingIndicators)
                putBoolean(KEY_SEND_READ_RECEIPTS, settings.sendReadReceipts)
                putBoolean(KEY_NOTIFICATION_PREVIEWS, settings.showNotificationPreviews)
                putString(KEY_BACKGROUND_SYNC_MODE, settings.backgroundSyncMode.storedValue)
                putBoolean(KEY_VOICE_BACKGROUND, settings.voiceBackgroundPlayback)
                putBoolean(KEY_AUTO_CHECK_UPDATES, settings.autoCheckUpdates)
                putInt(KEY_MEDIA_CACHE_LIMIT, settings.mediaCacheLimit.mebibytes)
            }
        }
    }
}
