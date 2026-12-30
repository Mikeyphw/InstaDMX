package com.goldrift.instadm

import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.ShareComment
import com.goldrift.instadm.data.parseLiveLocation
import com.goldrift.instadm.data.parseMedia
import com.goldrift.instadm.data.waveformJson
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaModelsTest {
    @Test
    fun treatsGifTypeAsVideoEvenWithoutAnMp4Suffix() {
        val media = MessageMedia(
            type = "gif",
            url = "https://cdn.example/animated",
            previewUrl = "https://cdn.example/animated-preview.jpg",
        )

        assertTrue(media.isVideo)
        assertTrue(media.isVisual)
        assertEquals("https://cdn.example/animated-preview.jpg", media.thumbnailUrl)
    }

    @Test
    fun treatsMp4FallbackUrlAsVideo() {
        val media = MessageMedia(
            type = "media",
            url = "",
            fallbackUrl = "https://cdn.example/video.mp4?token=abc",
        )

        assertTrue(media.isVideo)
        assertTrue(media.isVisual)
    }

    @Test
    fun doesNotUseVideoUrlAsAnImageThumbnail() {
        val media = MessageMedia(
            type = "video",
            url = "https://cdn.example/clip.mp4",
        )

        assertTrue(media.isVideo)
        assertEquals("", media.thumbnailUrl)
    }

    @Test
    fun prefersPreviewForThumbnailAndOriginalForViewing() {
        val media = MessageMedia(
            type = "image",
            url = "https://cdn.example/full.jpg",
            previewUrl = "https://cdn.example/preview.jpg",
        )

        assertEquals("https://cdn.example/preview.jpg", media.thumbnailUrl)
        assertEquals("https://cdn.example/full.jpg", media.fullUrl)
    }

    @Test
    fun clampsExtremeAspectRatios() {
        val tall = MessageMedia(type = "image", url = "u", width = 100, height = 1000)
        val wide = MessageMedia(type = "image", url = "u", width = 1000, height = 100)
        val square = MessageMedia(type = "image", url = "u")

        assertEquals(0.6f, tall.aspectRatio)
        assertEquals(1.8f, wide.aspectRatio)
        assertEquals(1f, square.aspectRatio)
    }

    @Test
    fun audioIsNotVisual() {
        val media = MessageMedia(type = "audio", url = "https://cdn.example/audio.mp4")

        assertFalse(media.isVisual)
        assertFalse(media.isVideo)
    }

    @Test
    fun recognizesVoiceNotes() {
        val downloaded = MessageMedia(
            type = "audio",
            url = "https://cdn.example/voice.m4a",
            localPath = "/tmp/voice.m4a",
            waveform = listOf(0.2f, 0.8f),
        )
        val remote = MessageMedia(type = "audio", url = "https://cdn.example/voice.m4a")

        assertTrue(downloaded.isVoiceNote)
        assertTrue(remote.isVoiceNote)
        assertFalse(MessageMedia(type = "image", url = "u").isVoiceNote)
        assertEquals(listOf(0.2f, 0.8f), downloaded.waveform)
    }

    @Test
    fun parseMediaKeepsVoiceAttachmentFbid() {
        val parsed = parseMedia(
            JSONArray(
                """
                [
                  {
                    "type": "audio",
                    "url": "https://cdn.example.invalid/voice.m4a",
                    "attachment_fbid": "1034614268988314",
                    "duration_ms": 5364
                  }
                ]
                """.trimIndent(),
            ),
        )

        assertEquals(1, parsed.size)
        assertEquals("1034614268988314", parsed[0].attachmentFbid)
    }

    @Test
    fun viewOnceMediaIsNotRenderedInline() {
        val media = MessageMedia(
            type = "image",
            url = "",
            viewOnce = true,
            viewMode = "viewed",
        )

        assertTrue(media.viewOnce)
        assertFalse(media.isVisual)
        assertEquals("", media.thumbnailUrl)
        assertEquals("", media.fullUrl)
    }

    @Test
    fun serializesWaveformAmplitudes() {
        assertEquals("", waveformJson(emptyList()))
        assertEquals("[0.25,1.0]", waveformJson(listOf(0.25f, 2f)))
        assertEquals("[0.0,0.5]", waveformJson(listOf(-1f, 0.5f)))
    }

    @Test
    fun reelsArePlayableAndUseAPortraitCard() {
        val reel = MessageMedia(
            type = "reel",
            url = "",
            previewUrl = "https://cdn.example/reel.jpg",
            targetId = "123456789",
            shortcode = "ABC_123",
        )

        assertTrue(reel.isReel)
        assertTrue(reel.isVideo)
        assertTrue(reel.isVisual)
        assertEquals("https://cdn.example/reel.jpg", reel.thumbnailUrl)
        assertEquals(9f / 16f, reel.aspectRatio)
        assertEquals("123456789", reel.targetId)
        assertEquals("ABC_123", reel.shortcode)
    }

    @Test
    fun sharedPostsAndStoriesAreSharedMediaAndSurviveParseWithoutPreview() {
        val parsed = parseMedia(
            JSONArray(
                """
                [
                  {
                    "type": "post",
                    "target_id": "987654321",
                    "shortcode": "POST123",
                    "target_url": "https://www.instagram.com/p/POST123/"
                  },
                  {
                    "type": "story",
                    "target_id": "555666777",
                    "target_url": "https://www.instagram.com/stories/alice/555666777/?reel_id=42"
                  }
                ]
                """.trimIndent(),
            ),
        )

        assertEquals(2, parsed.size)
        val post = parsed[0]
        assertTrue(post.isPost)
        assertTrue(post.isSharedMedia)
        assertFalse(post.isVideo)
        assertEquals("https://www.instagram.com/p/POST123/", post.shareUrl)
        assertEquals(1f, post.aspectRatio)

        val story = parsed[1]
        assertTrue(story.isStory)
        assertTrue(story.isSharedMedia)
        assertFalse(story.isVideo)
        assertEquals("https://www.instagram.com/stories/alice/555666777/?reel_id=42", story.shareUrl)
        assertEquals(9f / 16f, story.aspectRatio)
    }

    @Test
    fun postRebuildsShareUrlFromShortcodeWhenTargetUrlMissing() {
        val post = MessageMedia(
            type = "post",
            url = "",
            targetId = "987654321",
            shortcode = "POST_ABC",
        )
        assertEquals("https://www.instagram.com/p/POST_ABC/", post.shareUrl)
    }

    @Test
    fun linksAreNotVideoAndUseOnlyThePreviewForTheThumbnail() {
        val link = MessageMedia(
            type = "link",
            url = "https://www.instagram.com/p/POST123/",
            previewUrl = "https://cdn.example/post.jpg",
        )

        assertTrue(link.isLink)
        assertFalse(link.isVideo)
        assertFalse(link.isVisual)
        assertEquals("https://cdn.example/post.jpg", link.thumbnailUrl)
        assertEquals("https://www.instagram.com/p/POST123/", link.fullUrl)
        assertEquals("https://www.instagram.com/p/POST123/", link.shareUrl)
    }

    @Test
    fun shareUrlPrefersTheTargetUrlCarriedByAReelShare() {
        val reel = MessageMedia(
            type = "reel",
            url = "",
            previewUrl = "https://cdn.example/reel.jpg",
            targetId = "123456789",
            shortcode = "ABC_123",
            targetUrl = "https://www.instagram.com/reel/ABC_123/",
        )

        assertEquals("https://www.instagram.com/reel/ABC_123/", reel.shareUrl)
    }

    @Test
    fun shareUrlRebuildsTheReelLinkFromItsShortcode() {
        val reel = MessageMedia(type = "reel", url = "", targetId = "123456789", shortcode = "ABC_123")
        val withoutIdentifiers = MessageMedia(type = "reel", url = "", targetId = "123456789")

        assertEquals("https://www.instagram.com/reel/ABC_123/", reel.shareUrl)
        assertEquals("", withoutIdentifiers.shareUrl)
    }

    @Test
    fun plainAttachmentsHaveNoShareUrl() {
        val image = MessageMedia(
            type = "image",
            url = "https://cdn.example/image.jpg",
            shortcode = "ABC_123",
        )

        assertEquals("", image.shareUrl)
    }

    @Test
    fun stickersPreferTheAnimatedWebpOverTheStaticPreview() {
        val media = MessageMedia(
            type = "sticker",
            url = "https://cdn.example/sticker.webp",
            previewUrl = "https://cdn.example/sticker-preview.jpg",
            altText = "A bunny in the dark",
        )

        assertTrue(media.isSticker)
        assertTrue(media.isVisual)
        assertEquals("https://cdn.example/sticker.webp", media.stickerUrl)
        assertEquals("A bunny in the dark", media.altText)
    }

    @Test
    fun stickerWithoutAFullUrlFallsBackToThePreview() {
        val media = MessageMedia(
            type = "sticker",
            url = "",
            previewUrl = "https://cdn.example/sticker.webp",
        )

        assertEquals("https://cdn.example/sticker.webp", media.stickerUrl)
    }

    @Test
    fun linkWithoutPreviewDoesNotUseThePageAsAnImage() {
        val link = MessageMedia(type = "link", url = "https://www.instagram.com/p/POST123/")

        assertEquals("", link.thumbnailUrl)
    }

    @Test
    fun reelShareExposesItsCommentAndBlankShareHasNone() {
        val author = randomTestToken("author")
        val comment = randomTestToken("comment")
        val targetId = randomTestDigits()
        val shortcode = randomTestShortcode()
        val commented = MessageMedia(
            type = "reel",
            url = "",
            targetId = targetId,
            shortcode = shortcode,
            title = author,
            subtitle = comment,
        )
        assertEquals(ShareComment(author, comment), commented.shareComment)
        assertNull(MessageMedia(type = "reel", url = "").shareComment)
        assertNull(commented.copy(viewOnce = true, viewMode = "viewed").shareComment)
        assertNull(commented.copy(viewMode = "unknown").shareComment)
        assertNull(
            MessageMedia(
                type = "link",
                url = "https://" + randomTestToken("example") + ".invalid",
                title = randomTestToken("page"),
                subtitle = randomTestToken("summary"),
            ).shareComment,
        )
    }

    @Test
    fun parseMediaKeepsAReelShareComment() {
        val author = randomTestToken("author")
        val comment = randomTestToken("comment")
        val targetId = randomTestDigits()
        val shortcode = randomTestShortcode()
        val previewUrl = "https://cdn.example.invalid/" + randomTestToken("reel") + ".jpg"
        val targetUrl = "https://www.instagram.com/reel/" + shortcode + "/"
        val parsed = parseMedia(
            JSONArray(
                """
                [
                  {
                    "type": "reel",
                    "url": "",
                    "preview_url": "$previewUrl",
                    "target_id": "$targetId",
                    "shortcode": "$shortcode",
                    "target_url": "$targetUrl",
                    "title": "$author",
                    "subtitle": "$comment"
                  }
                ]
                """.trimIndent(),
            ),
        )

        val reel = parsed.single()
        assertEquals("reel", reel.type)
        assertEquals(previewUrl, reel.previewUrl)
        assertEquals(targetId, reel.targetId)
        assertEquals(shortcode, reel.shortcode)
        assertEquals(targetUrl, reel.targetUrl)
        assertEquals(ShareComment(author, comment), reel.shareComment)
    }

    @Test
    fun parseMediaKeepsAMusicShareWithItsArtworkTitleAndArtist() {
        val parsed = parseMedia(
            JSONArray(
                """
                [
                  {
                    "type": "music",
                    "url": "https://cdn.example.invalid/preview.mp4",
                    "preview_url": "https://cdn.example.invalid/artwork.jpg",
                    "target_url": "https://www.instagram.com/_u/demoartist",
                    "title": "Night Drive",
                    "subtitle": "Demo Artist"
                  }
                ]
                """.trimIndent(),
            ),
        )

        assertEquals(1, parsed.size)
        val music = parsed.single()
        assertEquals("music", music.type)
        assertEquals("https://cdn.example.invalid/preview.mp4", music.url)
        assertEquals("https://cdn.example.invalid/artwork.jpg", music.previewUrl)
        assertEquals("https://www.instagram.com/_u/demoartist", music.targetUrl)
        assertEquals("Night Drive", music.title)
        assertEquals("Demo Artist", music.subtitle)
        assertTrue(music.isMusic)
    }

    @Test
    fun musicPreviewIsNotAVisualVideoAndKeepsTheArtworkThumbnail() {
        val media = MessageMedia(
            type = "music",
            url = "https://cdn.example.invalid/preview.mp4",
            previewUrl = "https://cdn.example.invalid/artwork.jpg",
        )

        assertFalse(media.isVideo)
        assertFalse(media.isVisual)
        assertEquals("https://cdn.example.invalid/artwork.jpg", media.thumbnailUrl)
        assertFalse(media.isVoiceNote)
    }

    @Test
    fun musicWithOnlyArtworkOffersNoPlayback() {
        val media = MessageMedia(
            type = "music",
            url = "",
            previewUrl = "https://cdn.example.invalid/artwork.jpg",
        )

        assertEquals("", media.musicAudioUrl)
        assertTrue(media.isMusic)
        assertFalse(media.isVisual)
        assertEquals("https://cdn.example.invalid/artwork.jpg", media.thumbnailUrl)
    }

    @Test
    fun musicPreviewMp4IsTheAudioSource() {
        val media = MessageMedia(
            type = "music",
            url = "https://cdn.example.invalid/preview.mp4",
            previewUrl = "https://cdn.example.invalid/artwork.jpg",
        )

        assertEquals("https://cdn.example.invalid/preview.mp4", media.musicAudioUrl)
    }

    @Test
    fun parsesALiveLocationDeepLink() {
        val location = parseLiveLocation(
            "instagram://live_location/?latitude=12.345678901234&longitude=-56.789012345678" +
                "&session_id=9876543210&xma_update=nav",
        ) ?: error("expected a live location")

        assertEquals(12.345678901234, location.latitude, 0.0)
        assertEquals(-56.789012345678, location.longitude, 0.0)
    }

    @Test
    fun rejectsALiveLocationWithoutLongitude() {
        assertNull(
            parseLiveLocation(
                "instagram://live_location/?latitude=12.345678901234&session_id=9876543210",
            ),
        )
    }

    @Test
    fun rejectsALiveLocationDeepLinkWithAWebScheme() {
        assertNull(parseLiveLocation("https://www.instagram.com/live_location/?latitude=1&longitude=2"))
    }

    @Test
    fun rejectsAnInstagramDeepLinkWithAnotherHost() {
        assertNull(parseLiveLocation("instagram://other/?latitude=1&longitude=2"))
    }

    @Test
    fun rejectsAnOutOfRangeLatitude() {
        assertNull(parseLiveLocation("instagram://live_location/?latitude=999&longitude=2"))
    }

    @Test
    fun rejectsAnOutOfRangeLongitude() {
        assertNull(parseLiveLocation("instagram://live_location/?latitude=1&longitude=181"))
    }

    @Test
    fun rejectsAnEmptyLiveLocationString() {
        assertNull(parseLiveLocation(""))
    }

    @Test
    fun rejectsANonNumericLatitude() {
        assertNull(parseLiveLocation("instagram://live_location/?latitude=abc&longitude=2"))
    }

    @Test
    fun recognizesALiveLocationLinkInEitherUrlField() {
        val deepLink = "instagram://live_location/?latitude=12.345678901234&longitude=-56.789012345678" +
            "&session_id=9876543210&xma_update=nav"
        val withUrl = MessageMedia(type = "link", url = deepLink, targetUrl = deepLink)
        // Live-location URLs are not openable http links, so parseMedia may keep
        // the item only through its preview; the target URL is enough on its own.
        val withTargetUrlOnly = MessageMedia(type = "link", url = "", targetUrl = deepLink)

        assertTrue(withUrl.isLiveLocation)
        assertTrue(withTargetUrlOnly.isLiveLocation)
    }

    @Test
    fun ordinaryLinksAndMusicAreNotLiveLocations() {
        val ordinaryLink = MessageMedia(
            type = "link",
            url = "https://example.com/a",
            targetUrl = "https://example.com/a",
        )
        val music = MessageMedia(
            type = "music",
            url = "https://cdn.example.invalid/preview.mp4",
            previewUrl = "https://cdn.example.invalid/artwork.jpg",
        )

        assertFalse(ordinaryLink.isLiveLocation)
        assertFalse(music.isLiveLocation)
    }
}

private fun randomTestToken(prefix: String): String {
    val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    val suffix = buildString {
        repeat(12) { append(alphabet[kotlin.random.Random.nextInt(alphabet.length)]) }
    }
    return "$prefix-$suffix"
}

private fun randomTestDigits(): String =
    buildString {
        append(kotlin.random.Random.nextInt(1, 10))
        repeat(15) { append(kotlin.random.Random.nextInt(10)) }
    }

private fun randomTestShortcode(): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    return buildString {
        repeat(11) { append(alphabet[kotlin.random.Random.nextInt(alphabet.length)]) }
    }
}
