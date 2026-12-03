import io.github.mikeyphw.instadmx.appearance.AppearanceThemeMode
import io.github.mikeyphw.instadmx.updater.UpdateApk
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.InboxAppearance
import com.goldrift.instadm.data.appearanceProfile
import com.goldrift.instadm.data.withAppearanceProfile
import io.github.mikeyphw.instadmx.settings.readBoundedUtf8
import io.github.mikeyphw.instadmx.updater.copyVerifiedUpdate
import io.github.mikeyphw.instadmx.updater.UpdateSecurity
import com.goldrift.instadm.data.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

private fun refuse(block: () -> Unit) {
    try {
        block()
        error("Unexpected success")
    } catch (_: IOException) { }
}

fun main() {
    var versions = 0
    for (major in listOf(0, 1, 2, 2099)) for (minor in listOf(0, 15, 99))
        for (patch in listOf(0, 2, 99)) for (rev in listOf(1, 2, 99)) {
            val version = "$major.$minor.$patch-x.$rev"
            check(UpdateSecurity.versionCode(version) == major.toLong() * 1_000_000 + minor * 10_000 + patch * 100 + rev)
            versions++
        }
    for (bad in listOf("1.15.0", "01.0.0-x.1", "1.100.0-x.1", "1.0.0-x.0", "1.0.0-x.100", "2100.0.0-x.1", "1.0.0-x.1\n")) {
        check(UpdateSecurity.versionCode(bad) == null)
    }
    check(UpdateSecurity.integer(1) == 1L && UpdateSecurity.integer(1L) == 1L)
    check(UpdateSecurity.integer(1.0) == null && UpdateSecurity.integer("1") == null)
    val version = "1.15.0-x.1"
    var assets = 0
    for (abi in UpdateSecurity.abis) {
        val url = UpdateSecurity.assetUrl(version, abi)!!
        check(UpdateSecurity.apk(version, abi, url, 42, "A".repeat(64))?.sha256 == "a".repeat(64))
        for (bad in listOf("https://other.invalid/a", "$url?x=1", url.replace("Mikeyphw", "other"), url.replace(version, "1.14.0-x.1"))) {
            check(UpdateSecurity.apk(version, abi, bad, 42, "a".repeat(64)) == null)
            assets++
        }
        for (size in listOf(0, -1, 42.5, "42", UpdateSecurity.MAX_APK_BYTES + 1)) {
            check(UpdateSecurity.apk(version, abi, url, size, "a".repeat(64)) == null)
            assets++
        }
    }
    for (url in listOf("https://github.com/x", "https://release-assets.githubusercontent.com/a?sig=b", "https://objects.githubusercontent.com/a")) {
        check(UpdateSecurity.allowedTransport(url))
    }
    for (url in listOf("http://github.com/a", "https://github.com.evil.invalid/a", "https://github.com@evil.invalid/a", "https://user@github.com/a", "https://github.com:444/a", "https://github.com/a#fragment", "file:///tmp/a")) {
        check(!UpdateSecurity.allowedTransport(url))
    }
    val payload = ByteArray(200_000) { (it % 251).toByte() }
    val hash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    val apk = UpdateApk("", payload.size.toLong(), hash)
    val staged = ByteArrayOutputStream()
    val progress = mutableListOf<Long>()
    copyVerifiedUpdate(ByteArrayInputStream(payload), staged, apk) { progress += it }
    check(staged.toByteArray().contentEquals(payload))
    check(progress.last() == apk.size && progress.zipWithNext().all { (a,b) -> b > a })
    for ((data, info) in listOf(payload.copyOf(payload.size - 1) to apk,
        (payload + byteArrayOf(1)) to apk, payload to apk.copy(sha256 = "0".repeat(64)),
        payload to apk.copy(size = UpdateSecurity.MAX_APK_BYTES + 1))) {
        val out = ByteArrayOutputStream()
        refuse { copyVerifiedUpdate(ByteArrayInputStream(data), out, info) {} }
        check(out.size() <= info.size)
    }
    for (limit in listOf(1, 256, UpdateSecurity.MAX_MANIFEST_BYTES)) {
        val content = "a".repeat(limit)
        check(readBoundedUtf8(ByteArrayInputStream(content.toByteArray()), limit) == content)
        refuse { readBoundedUtf8(ByteArrayInputStream((content + "a").toByteArray()), limit) }
    }
    refuse { readBoundedUtf8(ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28)), 256) }
    val old = AppSettings(sendReadReceipts = false, sendTypingIndicators = false,
        showNotificationPreviews = false, voiceBackgroundPlayback = false, autoCheckUpdates = false,
        mediaCacheLimit = MediaCacheLimit.Large, doubleTapEmoji = "🧪")
    val profiles = listOf(AppearanceProfile(AppearanceThemeMode.Dark, false),
        AppearanceProfile(chat = ChatAppearance(amoled = true)),
        AppearanceProfile(chat = ChatAppearance(inbox = InboxAppearance(avatars = false))))
    for (profile in profiles) {
        val decoded = AppearanceProfile.decode(readBoundedUtf8(ByteArrayInputStream(profile.encode().toByteArray()), AppearanceProfile.MAX_BYTES))!!
        check(decoded == profile)
        check(old.withAppearanceProfile(decoded).withAppearanceProfile(old.appearanceProfile()) == old)
    }
    check(AppearanceProfile.decode("instadmx-appearance-v1\ndark\ntrué\n") == null)
    println("PASS: $versions version encodings; $assets invalid asset controls; allowed/denied redirects; exact/truncated/oversized/corrupt transfers; strict UTF-8 bounds; V1/V2/V3 appearance isolation")
}
