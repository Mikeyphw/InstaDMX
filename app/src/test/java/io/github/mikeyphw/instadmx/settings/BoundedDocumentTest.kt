package io.github.mikeyphw.instadmx.settings

import io.github.mikeyphw.instadmx.appearance.AppearanceThemeMode
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.InboxAppearance
import com.goldrift.instadm.data.appearanceProfile
import com.goldrift.instadm.data.withAppearanceProfile
import com.goldrift.instadm.data.*
import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class BoundedDocumentTest {
    @Test fun preservesExactBoundAndRejectsMalformedEncoding() {
        val input = ByteArrayInputStream("a".repeat(256).toByteArray())
        assertEquals("a".repeat(256), readBoundedUtf8(input, 256))
        for (payload in listOf(ByteArray(257), byteArrayOf(0xc3.toByte(), 0x28))) {
            try {
                readBoundedUtf8(ByteArrayInputStream(payload), 256)
                fail("Accepted invalid document")
            } catch (_: IOException) { }
        }
    }

    @Test fun allSupportedProfilesRemainAppearanceOnly() {
        val initial = AppSettings(sendReadReceipts = false, sendTypingIndicators = false,
            showNotificationPreviews = false, voiceBackgroundPlayback = false,
            autoCheckUpdates = false, mediaCacheLimit = MediaCacheLimit.Large, doubleTapEmoji = "🧪")
        for (profile in listOf(AppearanceProfile(AppearanceThemeMode.Dark, false),
            AppearanceProfile(chat = ChatAppearance(amoled = true)),
            AppearanceProfile(chat = ChatAppearance(inbox = InboxAppearance(avatars = false))))) {
            val decoded = AppearanceProfile.decode(readBoundedUtf8(ByteArrayInputStream(profile.encode().toByteArray()), AppearanceProfile.MAX_BYTES))!!
            assertEquals(profile, decoded)
            assertEquals(initial, initial.withAppearanceProfile(decoded).withAppearanceProfile(initial.appearanceProfile()))
        }
    }
}
