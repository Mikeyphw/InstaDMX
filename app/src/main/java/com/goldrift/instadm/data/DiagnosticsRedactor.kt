package com.goldrift.instadm.data

/**
 * Scrubs credentials, signed URL queries, and account/thread/message identifiers
 * from diagnostic log lines before they are stored or exported.
 */
object DiagnosticsRedactor {
    private val jsonSecretPattern = Regex(
        """("(?:sessionid|csrftoken|ds_user_id|rur|mid|ig_did|datr|ig_nrcb|shbid|shbts|access_token|refresh_token|authorization|cookie|set-cookie|password|token)"\s*:\s*")([^"]*)(")""",
        RegexOption.IGNORE_CASE,
    )
    private val kvSecretPattern = Regex(
        """(\b(?:sessionid|csrftoken|ds_user_id|rur|mid|ig_did|datr|ig_nrcb|shbid|shbts|access_token|refresh_token)=)([^;\s,"')\]}]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val bearerPattern = Regex(
        """(\bBearer\s+)([A-Za-z0-9\-._~+/]+=*)""",
        RegexOption.IGNORE_CASE,
    )
    private val urlQueryPattern = Regex("""(https?://[^\s?]+)\?[^\s"'<>)]+""")
    private val messageIdPattern = Regex("""\bmid\.\$[A-Za-z0-9._-]+""")
    private val emailPattern = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val handlePattern = Regex("""(?<![A-Za-z0-9._%+-])@[A-Za-z0-9._]{2,30}\b""")
    private val longIdPattern = Regex("""(?<![A-Za-z0-9])\d{8,}(?![A-Za-z0-9])""")

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = jsonSecretPattern.replace(input, "$1[REDACTED]$3")
        out = kvSecretPattern.replace(out, "$1[REDACTED]")
        out = bearerPattern.replace(out, "$1[REDACTED]")
        out = urlQueryPattern.replace(out, "$1?[REDACTED]")
        out = messageIdPattern.replace(out, "[MSG_ID]")
        out = emailPattern.replace(out, "[EMAIL]")
        out = handlePattern.replace(out, "@[USER]")
        out = longIdPattern.replace(out, "[ID]")
        return out
    }
}
