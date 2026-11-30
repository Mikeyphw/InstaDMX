package com.goldrift.instadm

import com.goldrift.instadm.data.AppSettings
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
}
