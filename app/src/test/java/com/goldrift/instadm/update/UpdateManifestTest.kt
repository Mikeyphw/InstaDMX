package com.goldrift.instadm.update

import io.github.mikeyphw.instadmx.updater.UpdateSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {
    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)

    private fun document(
        version: String = "1.2.3-x.1",
        versionCode: String = "1020301",
        notes: String = "\"What changed\"",
        apks: String = """
            "arm64-v8a": {
              "url": "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-arm64-v8a.apk",
              "size": 23140233,
              "sha256": "$shaA"
            },
            "x86": {
              "url": "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-x86.apk",
              "size": 20000000,
              "sha256": "$shaB"
            }
        """,
    ) = """
        {
          "version": "$version",
          "versionCode": $versionCode,
          "notes": $notes,
          "apks": { $apks }
        }
    """.trimIndent()

    @Test
    fun parsesFullDocument() {
        val manifest = UpdateManifest.parse(document())

        assertEquals("1.2.3-x.1", manifest?.version)
        assertEquals(1020301L, manifest?.versionCode)
        assertEquals("What changed", manifest?.notes)
        assertEquals(2, manifest?.apks?.size)
        assertEquals("https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-arm64-v8a.apk", manifest?.apks?.get("arm64-v8a")?.url)
        assertEquals(23140233L, manifest?.apks?.get("arm64-v8a")?.size)
        assertEquals(shaA, manifest?.apks?.get("arm64-v8a")?.sha256)
    }

    @Test
    fun missingNotesIsEmpty() {
        val json = """
            {
              "version": "1.2.3-x.1",
              "versionCode": 1020301,
              "apks": {
                "arm64-v8a": {
                  "url": "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-arm64-v8a.apk",
                  "size": 1,
                  "sha256": "$shaA"
                }
              }
            }
        """.trimIndent()

        assertEquals("", UpdateManifest.parse(json)?.notes)
    }

    @Test
    fun picksFirstSupportedAbi() {
        val manifest = UpdateManifest.parse(document())!!

        assertEquals(
            "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-arm64-v8a.apk",
            manifest.apkFor(listOf("arm64-v8a", "x86"))?.url,
        )
        assertEquals(
            "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-x86.apk",
            manifest.apkFor(listOf("x86", "arm64-v8a"))?.url,
        )
    }

    @Test
    fun missingAbiIsNull() {
        assertNull(UpdateManifest.parse(document())?.apkFor(listOf("mips")))
    }

    @Test
    fun malformedJsonIsNull() {
        assertNull(UpdateManifest.parse("{"))
        assertNull(UpdateManifest.parse(""))
        assertNull(UpdateManifest.parse("[]"))
        assertNull(UpdateManifest.parse(document() + "{}"))
        assertNull(UpdateManifest.parse(document() + "\u0000"))
    }

    @Test
    fun missingFieldsAreRejected() {
        assertNull(UpdateManifest.parse("""{"version": "1.2.3-x.1", "versionCode": 1}"""))
        assertNull(UpdateManifest.parse("""{"versionCode": 1020301, "apks": {}}"""))
        assertNull(UpdateManifest.parse(document(versionCode = "0")))
        assertNull(UpdateManifest.parse(document(versionCode = "-5")))
        assertNull(UpdateManifest.parse(document(versionCode = "\"1020301\"")))
    }

    @Test
    fun badSha256DropsApk() {
        val json = document(
            apks = """
                "arm64-v8a": {
                  "url": "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-arm64-v8a.apk",
                  "size": 1,
                  "sha256": "not-a-digest"
                },
                "x86": {
                  "url": "https://github.com/Mikeyphw/InstaDMX/releases/download/instadmx-v1.2.3-x.1/instadmx-1.2.3-x.1-x86.apk",
                  "size": 1,
                  "sha256": "$shaB"
                }
            """,
        )

        val manifest = UpdateManifest.parse(json)!!

        assertNull(manifest.apks["arm64-v8a"])
        assertEquals(shaB, manifest.apks["x86"]?.sha256)
    }

    @Test
    fun insecureUrlDropsApk() {
        val json = document(
            apks = """
                "arm64-v8a": {
                  "url": "http://example.com/a.apk",
                  "size": 1,
                  "sha256": "$shaA"
                }
            """,
        )

        assertNull(UpdateManifest.parse(json))
    }

    @Test
    fun newerVersionCodeWins() {
        val manifest = UpdateManifest.parse(document())!!

        assertTrue(manifest.isNewerThan(1020300))
        assertFalse(manifest.isNewerThan(1020301))
        assertFalse(manifest.isNewerThan(1020302))
    }

    @Test fun rejectsInconsistentVersionsAndNumericCoercion() {
        for (value in listOf("1020301.5", "1020301.0", "1020301e0", "1020302", "2100000001")) {
            assertNull(value, UpdateManifest.parse(document(versionCode = value)))
        }
        for (version in listOf("1.2.3", "01.2.3-x.1", "1.2.3-x.0", "1.2.3-x.100", "9999.0.0-x.1")) {
            assertNull(version, UpdateManifest.parse(document(version = version)))
        }
    }

    @Test fun refusesForeignAssetsAndOutOfBoundsManifest() {
        val valid = document()
        val arm = UpdateSecurity.assetUrl("1.2.3-x.1", "arm64-v8a")!!
        for (url in listOf("https://example.com/a.apk", arm.replace("Mikeyphw", "Other"),
            arm.replace("arm64-v8a", "x86"), "$arm?download=1", "https://github.com.evil.invalid/a.apk")) {
            val manifest = UpdateManifest.parse(valid.replace(arm, url))!!
            assertNull(url, manifest.apkFor(listOf("arm64-v8a")))
        }
        for (size in listOf("0", "1.5", "536870913", "\"1\"")) {
            assertNull(UpdateManifest.parse(valid.replace("23140233", size))!!.apkFor(listOf("arm64-v8a")))
        }
        assertNull(UpdateManifest.parse(valid + " ".repeat(UpdateSecurity.MAX_MANIFEST_BYTES)))
    }
}
