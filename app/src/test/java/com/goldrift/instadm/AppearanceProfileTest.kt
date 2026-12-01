package com.goldrift.instadm

import com.goldrift.instadm.data.InboxAppearance
import com.goldrift.instadm.data.InboxDensity
import com.goldrift.instadm.data.AppearanceDraft
import com.goldrift.instadm.data.AppearancePreset
import com.goldrift.instadm.data.visibleInboxRows
import com.goldrift.instadm.data.showPreview
import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.BubbleCorners
import com.goldrift.instadm.data.appearanceBubbleCorners
import com.goldrift.instadm.data.ChatWallpaper
import com.goldrift.instadm.data.MessageDensity
import com.goldrift.instadm.data.MediaCacheLimit
import com.goldrift.instadm.data.parseAppearanceRgb
import com.goldrift.instadm.data.appearanceUsesBlackText
import com.goldrift.instadm.data.AppearanceProfile
import com.goldrift.instadm.data.ThemeMode
import com.goldrift.instadm.data.appearanceProfile
import com.goldrift.instadm.data.withAppearanceProfile
import org.junit.Assert.*
import org.junit.Test

class AppearanceProfileTest {
    @Test fun profileOnlyChangesAppearance() {
        val before = AppSettings(sendReadReceipts = false, sendTypingIndicators = false)
        val profile = AppearanceProfile(ThemeMode.Dark, false)
        assertEquals("instadmx-appearance-v1\ndark\nfalse\n", profile.encode())
        val after = before.withAppearanceProfile(AppearanceProfile.decode(profile.encode())!!)
        assertEquals(profile, after.appearanceProfile())
        assertEquals(before, after.withAppearanceProfile(before.appearanceProfile()))
    }
    @Test fun rejectsMalformedAndOversizedProfiles() {
        for (raw in listOf("", "x".repeat(257), "instadmx-appearance-v1\nunknown\ntrue\n", "instadmx-appearance-v1\ndark\nTRUE\n", "instadmx-appearance-v2\ndark\ntrue\n", "instadmx-appearance-v1\ndark\ntrue\nsecret")) {
            assertNull(AppearanceProfile.decode(raw))
        }
    }
    @Test fun customProfileRoundTripsWithoutChangingPrivacyOrMediaSettings() {
        val old = AppSettings(sendReadReceipts = false, sendTypingIndicators = false,
            mediaCacheLimit = MediaCacheLimit.ExtraLarge, doubleTapEmoji = "🧪")
        val profile = AppearanceProfile(ThemeMode.Dark, false, ChatAppearance(
            amoled = true, accentRgb = 0xffffff, outgoingRgb = 0, incomingRgb = 0xff0066,
            wallpaper = ChatWallpaper.Forest, bubbleRadius = 0, fontPercent = 150,
            density = MessageDensity.Compact, swipeReply = false, doubleTapReaction = false,
        ))
        assertEquals(profile, AppearanceProfile.decode(profile.encode()))
        val updated = old.withAppearanceProfile(profile)
        assertEquals(profile, updated.appearanceProfile())
        assertEquals(old, updated.withAppearanceProfile(old.appearanceProfile()))
        val legacy = AppearanceProfile.decode("instadmx-appearance-v1\ndark\nfalse\n")!!
        assertEquals(ChatAppearance(), legacy.chat)
    }

    @Test fun rejectsMalformedV2Fields() {
        val lines = AppearanceProfile(chat = ChatAppearance(amoled = true)).encode().split('\n')
        for ((index, bad) in listOf(0 to "instadmx-appearance-v3", 1 to "unknown", 2 to "TRUE",
            3 to "invalid", 4 to "#11223344", 5 to "-1", 6 to "#G12233", 7 to "unknown",
            8 to "33", 8 to "-1", 9 to "84", 9 to "151", 10 to "unknown", 11 to "1", 12 to "FALSE", 13 to "trailing")) {
            val invalid = lines.toMutableList().apply { this[index] = bad }.joinToString("\n")
            assertNull("field $index", AppearanceProfile.decode(invalid))
        }
        assertEquals(0xabcdef, parseAppearanceRgb("#aBcDeF"))
        assertNull(parseAppearanceRgb("##123456"))
        assertNull(parseAppearanceRgb("#01234567"))
        assertTrue(appearanceUsesBlackText(0xffffff))
        assertFalse(appearanceUsesBlackText(0))
    }
    @Test fun groupedCornersPreserveUpstreamAndStayBounded() {
        assertEquals(BubbleCorners(24, 6, 6, 24), appearanceBubbleCorners(24, true, true, true))
        assertEquals(BubbleCorners(6, 24, 24, 6), appearanceBubbleCorners(24, false, true, true))
        assertEquals(BubbleCorners(24, 24, 6, 24), appearanceBubbleCorners(24, true, false, true))
        assertEquals(BubbleCorners(6, 24, 24, 24), appearanceBubbleCorners(24, false, true, false))
        for (radius in 0..32) for (mine in listOf(true, false)) for (above in listOf(true, false)) for (below in listOf(true, false)) {
            val c = appearanceBubbleCorners(radius, mine, above, below)
            assertTrue(listOf(c.topStart, c.topEnd, c.bottomStart, c.bottomEnd).all { it in 0..radius })
        }
    }
    @Test fun inboxProfileV3RoundTripsAndRejectsMalformedFields() {
        for (density in InboxDensity.entries) for (avatars in listOf(true, false)) for (previews in listOf(true, false)) {
            val inbox = InboxAppearance(density, avatars, previews, timestamps = false, filterBar = true)
            val profile = AppearanceProfile(chat = ChatAppearance(inbox = inbox))
            assertEquals(profile, AppearanceProfile.decode(profile.encode()))
            assertTrue(inbox.showPreview(true))
            assertEquals(previews, inbox.showPreview(false))
            val lines = profile.encode().split('\n').toMutableList()
            lines[13] = "invalid"
            assertNull(AppearanceProfile.decode(lines.joinToString("\n")))
        }
    }
    @Test fun inboxFilterPreservesOrderAndSource() {
        val rows = listOf(4, 1, 2, 3)
        assertSame(rows, visibleInboxRows(rows, false, true) { error("filter disabled") })
        assertSame(rows, visibleInboxRows(rows, true, false) { error("filter inactive") })
        assertEquals(listOf(4, 2), visibleInboxRows(rows, true, true) { it % 2 == 0 })
        assertEquals(listOf(4, 1, 2, 3), rows)
    }
    @Test fun restoredDraftCannotOverrideNewProfile() {
        val base = AppearanceProfile(chat = ChatAppearance(swipeReply = false))
        val draft = AppearancePreset.Midnight.applyTo(base)
        assertFalse(draft.chat.swipeReply)
        val encoded = AppearanceDraft(base, draft).encode()
        assertEquals(draft, AppearanceDraft.restore(encoded, base).value)
        val imported = AppearanceProfile(ThemeMode.Light)
        assertEquals(imported, AppearanceDraft.restore(encoded, imported).value)
        assertEquals(base, AppearanceDraft.restore(encoded + "\u0000extra", base).value)
    }
}
