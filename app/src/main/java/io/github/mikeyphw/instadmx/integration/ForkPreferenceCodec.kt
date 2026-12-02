package io.github.mikeyphw.instadmx.integration

import com.goldrift.instadm.data.MediaCacheLimit
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance

/** Stable fork-owned keys in the existing device-local preferences file. No migration or new store. */
internal object ForkPreferenceCodec {
    const val APPEARANCE = "chat_appearance"
    const val REVISION = "appearance_revision"
    const val CACHE_LIMIT = "media_cache_limit_mib"

    data class Stored(val chat: ChatAppearance, val revision: Long, val cacheLimit: MediaCacheLimit)

    // Keep the theme/dynamic color authority in upstream keys. The profile's copies
    // are for document portability, not a second source of truth on application start.
    fun decode(profile: String?, revision: Long, cacheMiB: Int): Stored = Stored(
        profile?.let { AppearanceProfile.decode(it) }?.chat ?: ChatAppearance(),
        revision,
        MediaCacheLimit.fromStored(cacheMiB),
    )

    data class Encoded(val profile: String, val revision: Long, val cacheMiB: Int)

    fun encode(snapshot: ForkSettingsSnapshot): Encoded = Encoded(
        snapshot.appearance.encode(), snapshot.appearanceRevision, snapshot.mediaCacheLimit.mebibytes,
    )
}
