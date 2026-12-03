package io.github.mikeyphw.instadmx.integration

import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile

/** Version 2 of the settings host boundary. Read on the UI thread; mutations are synchronous. */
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
}

/** All limits fit the maximum size of a shared reel. The default is unchanged. */
enum class MediaCacheLimit(val mebibytes: Int) {
    Small(100), Standard(250), Large(500), ExtraLarge(1024);

    val bytes: Long get() = mebibytes * 1024L * 1024L

    companion object {
        fun fromStored(value: Int): MediaCacheLimit = entries.firstOrNull { it.mebibytes == value } ?: Standard
    }
}
