import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.BackgroundSyncMode
import com.goldrift.instadm.data.MediaCacheLimit
import com.goldrift.instadm.data.ThemeMode
import com.goldrift.instadm.data.withAppearanceProfile
import com.goldrift.instadm.data.forkSettingsSnapshot
import io.github.mikeyphw.instadmx.appearance.*
import io.github.mikeyphw.instadmx.integration.*

fun main() {
    val old = AppSettings(sendReadReceipts = false, sendTypingIndicators = false,
        backgroundSyncMode = BackgroundSyncMode.Periodic, doubleTapEmoji = "x")
    var cases = 0
    for (theme in AppearanceThemeMode.entries) for (dynamic in listOf(true, false)) {
        for (limit in MediaCacheLimit.entries) for (rev in listOf(0L, 7L, Long.MAX_VALUE - 1)) {
            val profile = AppearanceProfile(theme, dynamic, ChatAppearance(amoled = true, fontPercent = 120))
            val settings = old.withAppearanceProfile(profile).copy(mediaCacheLimit = limit)
            val snap = settings.forkSettingsSnapshot(rev)
            check(settings.themeMode == when (theme) {
                AppearanceThemeMode.System -> ThemeMode.System
                AppearanceThemeMode.Light -> ThemeMode.Light
                AppearanceThemeMode.Dark -> ThemeMode.Dark
            })
            check(settings.dynamicColor == dynamic)
            check(snap.appearance == profile && snap.mediaCacheLimit == limit && snap.appearanceRevision == rev)
            val encoded = ForkPreferenceCodec.encode(snap)
            val decoded = ForkPreferenceCodec.decode(encoded.profile, encoded.revision, encoded.cacheMiB)
            check(decoded.chat == profile.chat && decoded.revision == rev && decoded.cacheLimit == limit)
            val draft = AppearanceDraft(snap.appearance, revision = rev).editColor(AppearanceColorSlot.Accent, "#112233")
            check(snap.canApply(draft))
            check(!snap.copy(appearanceRevision = rev + 1).canApply(draft))
            check(!snap.canApply(draft.editColor(AppearanceColorSlot.Accent, "#1")))
            check(snap.copy(mediaCacheLimit = MediaCacheLimit.ExtraLarge).canApply(draft))
            check(!settings.sendReadReceipts && !settings.sendTypingIndicators && settings.backgroundSyncMode == BackgroundSyncMode.Periodic)
            cases++
        }
    }
    for (bad in listOf(null, "", "bad", "x".repeat(300))) {
        val decoded = ForkPreferenceCodec.decode(bad, 9, 500)
        check(decoded.chat == ChatAppearance() && decoded.revision == 9L && decoded.cacheLimit == MediaCacheLimit.Large)
    }
    check(ForkPreferenceCodec.decode("instadmx-appearance-v1\ndark\nfalse\n", 4, -1).cacheLimit == MediaCacheLimit.Standard)
    check(ForkPreferenceCodec.APPEARANCE == "chat_appearance" && ForkPreferenceCodec.REVISION == "appearance_revision" && ForkPreferenceCodec.CACHE_LIMIT == "media_cache_limit_mib")
    println("PASS: $cases exact settings snapshot/codec/draft combinations; malformed field isolation and legacy key compatibility")
}
