package com.goldrift.instadm

import com.goldrift.instadm.data.DiagnosticsRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DiagnosticsRedactorTest {
    @Test
    fun redactsCookieKeyValuePairsAndHeaders() {
        val raw = "Cookie: sessionid=12345%3AabcDEF%3A27; csrftoken=xyz987654321; ds_user_id=9876543210; rur=ASH"
        val redacted = DiagnosticsRedactor.redact(raw)

        assertFalse(redacted.contains("12345%3AabcDEF%3A27"))
        assertFalse(redacted.contains("xyz987654321"))
        assertFalse(redacted.contains("9876543210"))
        assertEquals(
            "Cookie: sessionid=[REDACTED]; csrftoken=[REDACTED]; ds_user_id=[REDACTED]; rur=[REDACTED]",
            redacted,
        )
    }

    @Test
    fun redactsJsonCookieAndTokenFields() {
        val raw = """{"sessionid":"secret_val","csrftoken":"tok_123","access_token":"eaab_xyz","ok":true}"""
        val redacted = DiagnosticsRedactor.redact(raw)

        assertFalse(redacted.contains("secret_val"))
        assertFalse(redacted.contains("tok_123"))
        assertFalse(redacted.contains("eaab_xyz"))
        assertEquals(
            """{"sessionid":"[REDACTED]","csrftoken":"[REDACTED]","access_token":"[REDACTED]","ok":true}""",
            redacted,
        )
    }

    @Test
    fun redactsBearerAuthorizationTokens() {
        val raw = "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig failed"
        val redacted = DiagnosticsRedactor.redact(raw)

        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertEquals("Authorization: Bearer [REDACTED] failed", redacted)
    }

    @Test
    fun stripsQueryParametersFromUrls() {
        val raw = "download failed for https://scontent.cdninstagram.com/v/t51.2885-15/photo.jpg?oh=00_AfSecret&oe=6789ABCD&_nc_sid=1234"
        val redacted = DiagnosticsRedactor.redact(raw)

        assertFalse(redacted.contains("00_AfSecret"))
        assertFalse(redacted.contains("6789ABCD"))
        assertEquals(
            "download failed for https://scontent.cdninstagram.com/v/t51.2885-15/photo.jpg?[REDACTED]",
            redacted,
        )
    }

    @Test
    fun redactsMessageIdsHandlesEmailsAndLongNumericIds() {
        val raw = "event message.new thread=340282366841710300949128123456789012345 msg=mid.\$gAA123_abc-9 user=@maya.chen mail=maya@example.com code=404"
        val redacted = DiagnosticsRedactor.redact(raw)

        assertFalse(redacted.contains("340282366841710300949128123456789012345"))
        assertFalse(redacted.contains("gAA123_abc-9"))
        assertFalse(redacted.contains("maya.chen"))
        assertFalse(redacted.contains("maya@example.com"))
        assertEquals(
            "event message.new thread=[ID] msg=[MSG_ID] user=@[USER] mail=[EMAIL] code=404",
            redacted,
        )
    }

    @Test
    fun preservesNormalOperationalMessagesAndShortNumbers() {
        val raw = "watch reconnect attempt 3 after 15s (HTTP 502)"
        assertEquals(raw, DiagnosticsRedactor.redact(raw))
    }
}
