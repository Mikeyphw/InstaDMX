package io.github.mikeyphw.instadmx.integration

import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.MediaCacheLimit
import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.appearanceProfile

/** Version 1 of the settings host boundary. Read on the UI thread; mutations are synchronous. */
interface ForkSettingsPort {
    val forkSnapshot: ForkSettingsSnapshot
    fun setAppearanceProfile(profile: AppearanceProfile)
    fun applyAppearanceDraft(draft: AppearanceDraft): Boolean
    fun setMediaCacheLimit(value: MediaCacheLimit)
}

/** A single read binds the appearance draft to its revision and current cache policy. */
data class ForkSettingsSnapshot(
    val appearance: AppearanceProfile = AppearanceProfile(),
    val appearanceRevision: Long = 0,
    val mediaCacheLimit: MediaCacheLimit = MediaCacheLimit.Standard,
) {
    fun canApply(draft: AppearanceDraft): Boolean = draft.canApplyTo(appearance, appearanceRevision)

    companion object {
        fun from(settings: AppSettings, revision: Long) = ForkSettingsSnapshot(
            settings.appearanceProfile(), revision, settings.mediaCacheLimit,
        )
    }
}
