package io.github.mikeyphw.instadmx.updater

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest

data class UpdateApk(val url: String, val size: Long, val sha256: String)

/** Mirrors the independent fork publisher's version and asset naming contract. */
internal object UpdateSecurity {
    const val MAX_MANIFEST_BYTES = 64 * 1024
    const val MAX_APK_BYTES = 512L * 1024 * 1024
    const val RELEASE_ROOT = "https://github.com/Mikeyphw/InstaDMX/releases/download/"
    val abis = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    private val versionPattern = Regex("(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]?)\\.(0|[1-9][0-9]?)-x\\.([1-9][0-9]?)")
    private val shaPattern = Regex("[0-9a-fA-F]{64}")

    fun versionCode(version: String): Long? {
        val match = versionPattern.matchEntire(version) ?: return null
        val (major, minor, patch, revision) = match.destructured
        return (major.toLong() * 1_000_000 + minor.toLong() * 10_000 + patch.toLong() * 100 + revision.toLong())
            .takeIf { it in 1..2_100_000_000L }
    }

    // Never truncate fractional JSON numbers or coerce numeric strings.
    fun integer(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

    fun assetUrl(version: String, abi: String): String? =
        if (versionCode(version) != null && abi in abis) "${RELEASE_ROOT}instadmx-v$version/instadmx-$version-$abi.apk" else null

    fun apk(version: String, abi: String, url: String, size: Any?, sha: String): UpdateApk? {
        if (url != assetUrl(version, abi) || !shaPattern.matches(sha)) return null
        val bytes = integer(size)?.takeIf { it in 1..MAX_APK_BYTES } ?: return null
        return UpdateApk(url, bytes, sha.lowercase())
    }

    /** GitHub release assets may redirect to its signed asset CDN URLs. */
    fun allowedTransport(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.rawUserInfo == null && uri.rawFragment == null &&
            (uri.port == -1 || uri.port == 443) && uri.host in setOf(
                "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
                "github-releases.githubusercontent.com",
            )
    }.getOrDefault(false)
}

/** Verify bytes while streaming; never stage a byte beyond the advertised length. */
internal fun copyVerifiedUpdate(input: InputStream, output: OutputStream, apk: UpdateApk, onProgress: (Long) -> Unit) {
    if (apk.size !in 1..UpdateSecurity.MAX_APK_BYTES || !Regex("[0-9a-fA-F]{64}").matches(apk.sha256)) {
        throw IOException("Invalid APK transfer metadata")
    }
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var sent = 0L
    while (true) {
        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), apk.size - sent + 1).toInt())
        if (read < 0) break
        if (read == 0) throw IOException("APK read made no progress")
        if (read > apk.size - sent) throw IOException("Unexpected APK size")
        output.write(buffer, 0, read)
        digest.update(buffer, 0, read)
        sent += read
        onProgress(sent)
    }
    if (sent != apk.size) throw IOException("Unexpected APK size")
    val actual = digest.digest().joinToString("") { "%02x".format(it) }
    if (!actual.equals(apk.sha256, ignoreCase = true)) throw IOException("Checksum mismatch")
}
