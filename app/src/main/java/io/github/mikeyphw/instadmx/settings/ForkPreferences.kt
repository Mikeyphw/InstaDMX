package io.github.mikeyphw.instadmx.settings

import android.content.SharedPreferences
import io.github.mikeyphw.instadmx.integration.MediaCacheLimit
import io.github.mikeyphw.instadmx.integration.ForkPreferenceCodec
import io.github.mikeyphw.instadmx.integration.ForkSettingsSnapshot
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncSettings

/** Android adapter for fork fields, using the host editor's single atomic write. */
internal object ForkPreferences {
    private const val ADAPTIVE_ENABLED = "instadmx_adaptive_sync_enabled"
    private const val ADAPTIVE_STANDBY = "instadmx_adaptive_sync_standby_minutes"
    private const val ADAPTIVE_QUIET = "instadmx_adaptive_sync_quiet_minutes"

    fun loadAdaptiveSync(prefs: SharedPreferences): AdaptiveSyncSettings = AdaptiveSyncSettings.fromStored(
        runCatching { prefs.getBoolean(ADAPTIVE_ENABLED, false) }.getOrDefault(false),
        runCatching { prefs.getInt(ADAPTIVE_STANDBY, 15) }.getOrDefault(15),
        runCatching { prefs.getInt(ADAPTIVE_QUIET, 5) }.getOrDefault(5),
    )

    fun saveAdaptiveSync(editor: SharedPreferences.Editor, value: AdaptiveSyncSettings) {
        editor.putBoolean(ADAPTIVE_ENABLED, value.enabled)
        editor.putInt(ADAPTIVE_STANDBY, value.standbyMinutes)
        editor.putInt(ADAPTIVE_QUIET, value.quietMinutes)
    }

    fun load(prefs: SharedPreferences): ForkPreferenceCodec.Stored = ForkPreferenceCodec.decode(
        runCatching { prefs.getString(ForkPreferenceCodec.APPEARANCE, null) }.getOrNull(),
        runCatching { prefs.getLong(ForkPreferenceCodec.REVISION, 0) }.getOrDefault(0),
        runCatching { prefs.getInt(ForkPreferenceCodec.CACHE_LIMIT, MediaCacheLimit.Standard.mebibytes) }
            .getOrDefault(MediaCacheLimit.Standard.mebibytes),
    )

    fun save(editor: SharedPreferences.Editor, snapshot: ForkSettingsSnapshot) {
        val values = ForkPreferenceCodec.encode(snapshot)
        editor.putString(ForkPreferenceCodec.APPEARANCE, values.profile)
        editor.putLong(ForkPreferenceCodec.REVISION, values.revision)
        editor.putInt(ForkPreferenceCodec.CACHE_LIMIT, values.cacheMiB)
    }
}
