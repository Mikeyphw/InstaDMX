import io.github.mikeyphw.instadmx.appearance.*
import io.github.mikeyphw.instadmx.integration.*

fun main() {
    val legacy = "instadmx-appearance-v1\ndark\nfalse\n"
    val v2 = "instadmx-appearance-v2\nlight\ntrue\ntrue\n#112233\n-\n-\nOcean\n18\n125\nCompact\nfalse\ntrue\n"
    val v3 = v2.replace("v2\n", "v3\n") + "Spacious\nfalse\ntrue\nfalse\ntrue\n"
    check(AppearanceProfile.decode(legacy) == AppearanceProfile(AppearanceThemeMode.Dark, false))
    val chat = ChatAppearance(amoled = true, accentRgb = 0x112233, wallpaper = ChatWallpaper.Ocean,
        bubbleRadius = 18, fontPercent = 125, density = MessageDensity.Compact, swipeReply = false)
    val inbox = InboxAppearance(InboxDensity.Spacious, avatars = false, timestamps = false, filterBar = true)
    val expected = listOf(
        legacy to AppearanceProfile(AppearanceThemeMode.Dark, false),
        v2 to AppearanceProfile(AppearanceThemeMode.Light, true, chat),
        v3 to AppearanceProfile(AppearanceThemeMode.Light, true, chat.copy(inbox = inbox)),
    )
    for ((raw, profile) in expected) {
        check(AppearanceProfile.decode(raw) == profile)
        check(profile.encode() == raw)
        val snapshot = ForkSettingsSnapshot(profile, 42, MediaCacheLimit.Large)
        val encoded = ForkPreferenceCodec.encode(snapshot)
        check(encoded.profile == raw && encoded.revision == 42L && encoded.cacheMiB == 500)
        val decoded = ForkPreferenceCodec.decode(raw, 42, 500)
        check(decoded.chat == profile.chat && decoded.revision == 42L && decoded.cacheLimit == MediaCacheLimit.Large)
        val draft = AppearanceDraft(profile, revision = 42).editColor(AppearanceColorSlot.Incoming, "#445566")
        check(snapshot.canApply(draft) && !snapshot.copy(appearanceRevision = 43).canApply(draft))
        check(snapshot.copy(mediaCacheLimit = MediaCacheLimit.Small).canApply(draft))
    }
    check(AppearanceThemeMode.entries.map { it.storedValue } == listOf("system", "light", "dark"))
    check(AppearanceThemeMode.entries.map { it.isDark(true) } == listOf(true, false, true))
    check(AppearanceThemeMode.entries.map { it.isDark(false) } == listOf(false, false, true))
    check(MediaCacheLimit.entries.map { it.mebibytes } == listOf(100, 250, 500, 1024))
    check(MediaCacheLimit.entries.map { it.bytes } == listOf(104857600L, 262144000L, 524288000L, 1073741824L))
    check(ForkPreferenceCodec.decode("malformed", 73, -1) == ForkPreferenceCodec.Stored(ChatAppearance(), 73, MediaCacheLimit.Standard))
    println("PASS: independent fork domain; legacy v1/v2/v3 bytes, theme and cache policy, stale draft rejection and field isolation")
}
