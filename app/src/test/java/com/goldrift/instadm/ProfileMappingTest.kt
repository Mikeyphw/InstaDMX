package com.goldrift.instadm

import com.goldrift.instadm.ui.profile.toProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileMappingTest {
    @Test
    fun mapsEveryFieldOfTheGoProfile() {
        val json = JSONObject(
            """
            {
              "protocol_version": "1",
              "ig_id": "17841400000000042",
              "fbid": 200000000000001,
              "username": "maya.chen",
              "name": "Maya Chen",
              "avatar_url": "file:///android_asset/demo/terrace.jpg",
              "is_verified": true,
              "following": true,
              "blocking": false,
              "is_restricted": true
            }
            """.trimIndent(),
        )

        val profile = json.toProfile()

        assertEquals("1", profile.protocolVersion)
        assertEquals("17841400000000042", profile.igId)
        assertEquals(200_000_000_000_001L, profile.fbid)
        assertEquals("maya.chen", profile.username)
        assertEquals("Maya Chen", profile.name)
        assertEquals("file:///android_asset/demo/terrace.jpg", profile.avatarUrl)
        assertTrue(profile.isVerified)
        assertTrue(profile.following)
        assertFalse(profile.blocking)
        assertTrue(profile.isRestricted)
    }

    @Test
    fun omittedOptionalFieldsBecomeEmptyAndFalse() {
        val json = JSONObject(
            """
            {
              "protocol_version": "1",
              "ig_id": "17841400000000099",
              "fbid": 200000000000099,
              "username": "noah.kim",
              "name": ""
            }
            """.trimIndent(),
        )

        val profile = json.toProfile()

        assertEquals("", profile.avatarUrl)
        assertFalse(profile.isVerified)
        assertFalse(profile.following)
        assertFalse(profile.blocking)
        assertFalse(profile.isRestricted)
        assertEquals("noah.kim", profile.displayName)
        assertEquals("@noah.kim", profile.handle)
    }

    @Test
    fun blankNameFallsBackToUsernameForDisplay() {
        val json = JSONObject()
            .put("ig_id", "17841400000000077")
            .put("fbid", 200000000000077L)
            .put("username", "dev.patel")
            .put("name", "  ")

        assertEquals("dev.patel", json.toProfile().displayName)
    }
}
