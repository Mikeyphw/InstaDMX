import io.github.mikeyphw.instadmx.media.limitedPolicy
import io.github.mikeyphw.instadmx.media.mergeAttachmentWithCache
import io.github.mikeyphw.instadmx.media.reconcileAttachmentPolicies
import io.github.mikeyphw.instadmx.media.restrictedNotice
import io.github.mikeyphw.instadmx.media.LimitedMediaPolicy
import io.github.mikeyphw.instadmx.media.limitedMediaPolicy
import com.goldrift.instadm.data.*
import com.goldrift.instadm.data.db.AttachmentEntity

fun main() {
    var combinations = 0
    for (flag in listOf(null, false, true, "false", "true", 0, 1, Any())) {
        for (mode in listOf(null, "", "viewed", "replayed", "unknown", "future", " ", 0, true, Any())) {
            val allowed = (flag == null || flag == false) && (mode == null || mode == "")
            val policy = limitedMediaPolicy(flag, mode)
            check(policy.restricted == !allowed) { "Unexpected authorization: $flag $mode" }
            if (policy == LimitedMediaPolicy.Once) check(mode == "viewed")
            if (policy == LimitedMediaPolicy.Replay) check(mode == "replayed")
            combinations++
        }
    }
    var modelCases = 0
    for (kind in listOf("image", "video", "gif", "sticker", "audio", "link", "reel", "music", "media")) {
        for (flag in listOf(false, true)) for (mode in listOf("", "viewed", "replayed", "unknown", "future")) {
            val media = MessageMedia(kind, "https://example.invalid/secret.mp4", fallbackUrl = "fallback", previewUrl = "preview", previewFallbackUrl = "previewFallback", localPath = "/cache/secret", targetId = "42", targetUrl = "https://example.invalid/share", viewOnce = flag, viewMode = mode)
            if (flag || mode.isNotEmpty()) {
                check(media.isRestricted)
                check(!media.isVisual && !media.isSticker && !media.isAudio && !media.isVoiceNote && !media.isMusic && !media.isLink && !media.isReel && !media.isLiveLocation)
                check(media.exportCategory == null)
                check(listOf(media.fullUrl, media.thumbnailUrl, media.shareUrl, media.stickerUrl, media.musicAudioUrl).all { it.isEmpty() })
            } else {
                check(!media.isRestricted && media.fullUrl == media.url)
            }
            modelCases++
        }
    }
    val ordinary = AttachmentEntity("m", 3, "video", remoteFbid = "remote", url = "secret", previewUrl = "preview", width = 640, height = 480, durationMs = 99, mimeType = "video/mp4", localPath = "/cache/secret", waveform = "[0.3]", targetId = "target", shortcode = "code", title = "title", subtitle = "subtitle", targetUrl = "target-url", downloadState = AttachmentEntity.DOWNLOAD_READY)
    var mergeCases = 0
    for (flag in listOf(false, true)) for (mode in listOf("", "viewed", "replayed", "unknown", "future")) {
        val item = ordinary.copy(viewOnce = flag, viewMode = mode)
        if (item.limitedPolicy.restricted) {
            val expected = AttachmentEntity("m", 3, "video", viewOnce = true, viewMode = item.limitedPolicy.wireMode)
            check(item.restrictedNotice() == expected)
            check(mergeAttachmentWithCache(item, ordinary, ordinary) == expected)
            check(mergeAttachmentWithCache(ordinary, item, ordinary) == expected)
            check(mergeAttachmentWithCache(ordinary, ordinary, item) == expected)
            check(reconcileAttachmentPolicies(emptyList(), mapOf(3 to item), emptyMap()) == listOf(expected))
            check(reconcileAttachmentPolicies(listOf(ordinary.copy(partIndex = 5)), mapOf(3 to item), emptyMap()).map { it.partIndex } == listOf(5, 3))
            mergeCases += 6
        } else {
            check(mergeAttachmentWithCache(item, null, null) == item)
            check(reconcileAttachmentPolicies(emptyList(), mapOf(3 to item), emptyMap()).isEmpty())
            mergeCases += 2
        }
    }
    val fresh = AttachmentEntity("m", 3, "video", url = "fresh")
    check(mergeAttachmentWithCache(fresh, ordinary, null) == fresh.copy(localPath = ordinary.localPath, downloadState = ordinary.downloadState, waveform = ordinary.waveform))
    println("PASS: $combinations policy inputs, $modelCases media-model cases, $mergeCases cache reconciliation controls and ordinary cache preservation")
}
