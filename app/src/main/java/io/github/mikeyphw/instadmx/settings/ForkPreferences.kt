package io.github.mikeyphw.instadmx.settings

import android.content.SharedPreferences
import io.github.mikeyphw.instadmx.integration.MediaCacheLimit
import io.github.mikeyphw.instadmx.integration.ForkPreferenceCodec
import io.github.mikeyphw.instadmx.integration.ForkSettingsSnapshot

/** Android adapter for fork fields, using the host editor's single atomic write. */
internal object ForkPreferences {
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
