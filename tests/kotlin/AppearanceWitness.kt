import com.goldrift.instadm.data.*

fun main() {
    val defaults = AppearanceProfile()
    check(defaults.encode() == "instadmx-appearance-v1\nsystem\ntrue\n")
    check(AppearanceProfile.decode(defaults.encode()) == defaults)
    val chat = ChatAppearance(true, 0xffffff, 0x000000, 0xff0066, ChatWallpaper.Forest, 0, 150, MessageDensity.Compact, false, false)
    val custom = AppearanceProfile(ThemeMode.Dark, false, chat)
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
}
