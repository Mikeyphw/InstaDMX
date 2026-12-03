import io.github.mikeyphw.instadmx.appearance.AppearanceThemeMode
import io.github.mikeyphw.instadmx.appearance.AmoledSurfaceRgb
import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearancePreset
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.BubbleCorners
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.ChatWallpaper
import io.github.mikeyphw.instadmx.appearance.InboxAppearance
import io.github.mikeyphw.instadmx.appearance.InboxDensity
import io.github.mikeyphw.instadmx.appearance.MessageDensity
import io.github.mikeyphw.instadmx.appearance.appearanceBubbleCorners
import com.goldrift.instadm.data.appearanceProfile
import io.github.mikeyphw.instadmx.appearance.appearanceReadableRgb
import io.github.mikeyphw.instadmx.appearance.appearanceRgbText
import io.github.mikeyphw.instadmx.appearance.appearanceUsesBlackText
import io.github.mikeyphw.instadmx.appearance.parseAppearanceRgb
import io.github.mikeyphw.instadmx.appearance.showPreview
import io.github.mikeyphw.instadmx.appearance.visibleInboxRows
import com.goldrift.instadm.data.withAppearanceProfile
import com.goldrift.instadm.data.*

fun main() {
    val defaults = AppearanceProfile()
    check(defaults.encode() == "instadmx-appearance-v1\nsystem\ntrue\n")
    check(AppearanceProfile.decode(defaults.encode()) == defaults)
    val chat = ChatAppearance(true, 0xffffff, 0x000000, 0xff0066, ChatWallpaper.Forest, 0, 150, MessageDensity.Compact, false, false)
    val custom = AppearanceProfile(AppearanceThemeMode.Dark, false, chat)
    check(AppearanceProfile.decode(custom.encode()) == custom)
    val old = AppSettings(sendReadReceipts = false, sendTypingIndicators = false, mediaCacheLimit = MediaCacheLimit.ExtraLarge, doubleTapEmoji = "🧪")
    val result = old.withAppearanceProfile(custom)
    check(result.appearanceProfile() == custom)
    check(result.withAppearanceProfile(old.appearanceProfile()) == old)
    val lines = custom.encode().split('\n')
    for ((index, bad) in listOf(0 to "instadmx-appearance-v3", 1 to "bad", 2 to "TRUE", 3 to "bad", 4 to "#11223344", 5 to "-1", 6 to "#G12233", 7 to "bad", 8 to "33", 8 to "-1", 9 to "84", 9 to "151", 10 to "bad", 11 to "1", 12 to "FALSE", 13 to "trailing")) {
        val modified = lines.toMutableList().apply { this[index] = bad }.joinToString("\n")
        check(AppearanceProfile.decode(modified) == null) { "invalid field accepted: $index=$bad" }
    }
    check(AppearanceProfile.decode("x".repeat(257)) == null)
    check(appearanceUsesBlackText(0xffffff)); check(!appearanceUsesBlackText(0))
    check(parseAppearanceRgb("#aBcDeF") == 0xabcdef)
    check(parseAppearanceRgb("123456") == 0x123456)
    check(parseAppearanceRgb("##123456") == null)
    check(parseAppearanceRgb("#01234567") == null)
    check(parseAppearanceRgb(" 123456") == null)
    for (r in 0..255 step 17) for (g in 0..255 step 17) for (b in 0..255 step 17) {
        val rgb = (r shl 16) or (g shl 8) or b
        fun linear(channel: Int): Double { val s = channel / 255.0; return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        val l = 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
        val contrast = if (appearanceUsesBlackText(rgb)) (l+0.05)/0.05 else 1.05/(l+0.05)
        check(contrast >= 4.5) { "low contrast $rgb $contrast" }
        check(parseAppearanceRgb(appearanceRgbText(rgb)) == rgb)
    }
    fun independentLuminance(rgb: Int): Double {
        fun linear(c: Int): Double { val v = c / 255.0; return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear(rgb shr 16 and 255) + 0.7152 * linear(rgb shr 8 and 255) + 0.0722 * linear(rgb and 255)
    }
    fun contrast(a: Int, b: Int): Double {
        val x = independentLuminance(a); val y = independentLuminance(b)
        return (maxOf(x,y)+0.05)/(minOf(x,y)+0.05)
    }
    val lightSurfaces = listOf(0xfaf8ff, 0xffffff, 0xf2f3ff, 0xecedfb, 0xe6e7f5, 0xe0e2ef, 0xd8d9e7, 0xdfe2f2)
    val darkSurfaces = listOf(0x10131c, 0x0b0e17, 0x181b25, 0x1c1f29, 0x272a34, 0x32343f, 0x363943, 0x434654)
    val amoled = listOf(AmoledSurfaceRgb.base, AmoledSurfaceRgb.low, AmoledSurfaceRgb.container,
        AmoledSurfaceRgb.high, AmoledSurfaceRgb.highest, AmoledSurfaceRgb.bright)
    check(amoled.zipWithNext().all { (a,b) -> a < b })
    check(amoled.all { it shr 16 == (it shr 8 and 255) && it shr 16 == (it and 255) })
    check(AmoledSurfaceRgb.variant == AmoledSurfaceRgb.highest)
    // Original two-surface check accepts this dark accent despite failing on
    // surfaceContainerHighest. The actual replacement must adjust it.
    check(contrast(0x919191, 0x10131c) >= 4.5 && contrast(0x919191, 0x272a34) >= 4.5)
    check(contrast(0x919191, 0x32343f) < 4.5)
    check(appearanceReadableRgb(0x919191, darkSurfaces) != 0x919191)
    var paletteCases = 0
    for (r in 0..255 step 17) for (g in 0..255 step 17) for (b in 0..255 step 17) {
        val rgb = (r shl 16) or (g shl 8) or b
        for (surfaces in listOf(lightSurfaces, darkSurfaces, amoled + AmoledSurfaceRgb.variant, listOf(0x2d303a), listOf(0xe0e2ef))) {
            val resolved = appearanceReadableRgb(rgb, surfaces)
            check(resolved in 0..0xffffff && surfaces.all { contrast(resolved, it) >= 4.5 }) { "contrast failed: $rgb -> $resolved on $surfaces" }
            if (surfaces.all { contrast(rgb, it) >= 4.5 }) check(resolved == rgb)
            check(appearanceReadableRgb(resolved, surfaces) == resolved)
            paletteCases++
        }
    }
    check(appearanceReadableRgb(0x919191, listOf(0, 0x777777)) in 0..0xffffff)
    check(runCatching { appearanceReadableRgb(-1, lightSurfaces) }.isFailure)
    check(runCatching { appearanceReadableRgb(0, emptyList()) }.isFailure)
    println("PASS: $paletteCases custom accent/neutral/inverse role cases, exact readable tone preservation and AMOLED elevation ordering; original contrast gap reproduced")
    check(MessageDensity.Compact.separatedDp < MessageDensity.Standard.separatedDp)
    check(MessageDensity.Standard.separatedDp < MessageDensity.Spacious.separatedDp)
    check(appearanceBubbleCorners(24, true, true, true) == BubbleCorners(24, 6, 6, 24))
    check(appearanceBubbleCorners(24, false, true, true) == BubbleCorners(6, 24, 24, 6))
    check(appearanceBubbleCorners(24, true, false, true) == BubbleCorners(24, 24, 6, 24))
    check(appearanceBubbleCorners(24, false, true, false) == BubbleCorners(6, 24, 24, 24))
    for (radius in 0..32) for (mine in listOf(true, false)) for (above in listOf(true, false)) for (below in listOf(true, false)) {
        val c = appearanceBubbleCorners(radius, mine, above, below)
        check(listOf(c.topStart, c.topEnd, c.bottomStart, c.bottomEnd).all { it in 0..radius })
    }
    println("PASS: appearance V1/V2, privacy isolation, 16 malformed fields, 4096 contrast and RGB round trips, density and 264 grouped corner configurations")
    val prior = AppSettings(sendReadReceipts = false, sendTypingIndicators = false, mediaCacheLimit = MediaCacheLimit.ExtraLarge)
    var count = 0
    for (density in InboxDensity.entries) for (avatars in listOf(true, false)) for (previews in listOf(true, false))
        for (timestamps in listOf(true, false)) for (filter in listOf(true, false)) {
            val inbox = InboxAppearance(density, avatars, previews, timestamps, filter)
            val profile = AppearanceProfile(chat = ChatAppearance(inbox = inbox))
            check(AppearanceProfile.decode(profile.encode()) == profile)
            check(prior.withAppearanceProfile(profile).withAppearanceProfile(prior.appearanceProfile()) == prior)
            check(inbox.showPreview(true) && inbox.showPreview(false) == previews)
            check(density.minHeightDp >= 48 && density.avatarDp + 2 * density.verticalPaddingDp <= density.minHeightDp)
            val source = listOf(1, 2, 3, 4)
            check(visibleInboxRows(source, filter, true) { it % 2 == 0 } == if (filter) listOf(2, 4) else source)
            check(visibleInboxRows(source, filter, false) { error("predicate must not run") } === source)
            count++
        }
    val inboxCustom = AppearanceProfile(chat = ChatAppearance(inbox = InboxAppearance(filterBar = true)))
    for ((index, bad) in listOf(0 to "instadmx-appearance-v2", 13 to "invalid", 14 to "TRUE", 15 to "1", 16 to "false ", 17 to "", 18 to "extra")) {
        val inboxLines = inboxCustom.encode().split('\n').toMutableList(); inboxLines[index] = bad
        check(AppearanceProfile.decode(inboxLines.joinToString("\n")) == null)
    }
    for (preset in AppearancePreset.entries) {
        val base = AppearanceProfile(chat = ChatAppearance(swipeReply = false, doubleTapReaction = false))
        val value = preset.applyTo(base)
        check(!value.chat.swipeReply && !value.chat.doubleTapReaction)
        val serialized = AppearanceDraft(base, value).encode()
        check(AppearanceDraft.restore(serialized, base).value == value)
        check(AppearanceDraft.restore(serialized, inboxCustom).value == inboxCustom)
        check(AppearanceDraft.restore("broken", base).value == base)
        check(AppearanceDraft.restore(serialized + "\u0000extra", base).value == base)
    }
    println("PASS: $count inbox combinations, 7 malformed V3 fields, 4 presets and stale/malformed draft rejection")
}
