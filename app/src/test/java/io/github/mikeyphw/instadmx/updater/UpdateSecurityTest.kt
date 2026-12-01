package io.github.mikeyphw.instadmx.updater

import io.github.mikeyphw.instadmx.updater.UpdateApk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class UpdateSecurityTest {
    @Test fun exactPublisherIdentity() {
        assertEquals(1150001L, UpdateSecurity.versionCode("1.15.0-x.1"))
        assertNull(UpdateSecurity.versionCode("1.15.0"))
        assertNull(UpdateSecurity.versionCode("9999.0.0-x.1"))
        assertNull(UpdateSecurity.integer(12.5))
        assertNull(UpdateSecurity.integer("12"))
        for (abi in UpdateSecurity.abis) {
            val url = UpdateSecurity.assetUrl("1.15.0-x.1", abi)!!
            assertNotNull(UpdateSecurity.apk("1.15.0-x.1", abi, url, 20, "a".repeat(64)))
            assertNull(UpdateSecurity.apk("1.15.0-x.1", abi, "$url?x=1", 20, "a".repeat(64)))
        }
        assertNull(UpdateSecurity.assetUrl("1.15.0-x.1", "mips"))
    }

    @Test fun redirectDestinationsRemainBounded() {
        for (url in listOf("https://github.com/Mikeyphw/InstaDMX/releases/latest/download/latest.json",
            "https://release-assets.githubusercontent.com/a?sig=b", "https://objects.githubusercontent.com/a")) {
            assertTrue(url, UpdateSecurity.allowedTransport(url))
        }
        for (url in listOf("http://github.com/a", "https://github.com.evil.invalid/a", "https://github.com@evil.invalid/a",
            "https://user@github.com/a", "https://github.com:444/a", "https://github.com/a#fragment", "file:///tmp/a")) {
            assertFalse(url, UpdateSecurity.allowedTransport(url))
        }
    }

    @Test fun exactBytesAndChecksumAreBothRequired() {
        val bytes = ByteArray(150000) { (it % 251).toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val apk = UpdateApk("", bytes.size.toLong(), digest)
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        copyVerifiedUpdate(ByteArrayInputStream(bytes), out, apk) { progress += it }
        assertArrayEquals(bytes, out.toByteArray())
        assertEquals(bytes.size.toLong(), progress.last())
        for ((payload, expected) in listOf(bytes.copyOf(bytes.size - 1) to apk,
            (bytes + byteArrayOf(1)) to apk, bytes to apk.copy(sha256 = "0".repeat(64)),
            bytes to apk.copy(size = UpdateSecurity.MAX_APK_BYTES + 1))) {
            val staged = ByteArrayOutputStream()
            try {
                copyVerifiedUpdate(ByteArrayInputStream(payload), staged, expected) {}
                fail("Accepted invalid transfer")
            } catch (_: IOException) {
                assertTrue(staged.size() <= expected.size)
            }
        }
    }
}
