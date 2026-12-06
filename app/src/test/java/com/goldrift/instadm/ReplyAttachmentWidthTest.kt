package com.goldrift.instadm

import androidx.compose.ui.unit.dp
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.ui.chat.PendingMedia
import com.goldrift.instadm.ui.chat.naturalVisualWidth
import com.goldrift.instadm.ui.chat.replyAttachmentWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyAttachmentWidthTest {
    @Test
    fun visualWidthTradesWidthForHeightUnderTheCaps() {
        assertEquals(260.dp, naturalVisualWidth(1.5f))
        assertEquals(160.dp, naturalVisualWidth(0.5f))
    }

    @Test
    fun replyBubbleAddsItsSideInsetsAroundAspectBoundContent() {
        val portrait = MessageMedia(type = "image", url = "", width = 1000, height = 1600)
        assertEquals(208.dp, replyAttachmentWidth(listOf(portrait), emptyList(), null))

        val reel = MessageMedia(type = "reel", url = "", width = 1080, height = 1920)
        assertEquals(188.dp, replyAttachmentWidth(emptyList(), listOf(reel), null))

        val pending = PendingMedia(
            uri = "content://capture/1",
            kind = "image",
            fileName = "capture.jpg",
            width = 1600,
            height = 1000,
        )
        assertEquals(268.dp, replyAttachmentWidth(emptyList(), emptyList(), pending))
    }

    @Test
    fun multiImageBubbleWrapsToTheWidestImage() {
        val landscape = MessageMedia(type = "image", url = "", width = 1200, height = 900)
        val portrait = MessageMedia(type = "image", url = "", width = 1200, height = 1600)

        assertEquals(
            268.dp,
            replyAttachmentWidth(listOf(portrait, landscape), emptyList(), null),
        )
    }

    @Test
    fun stretchableAndStickerContentKeepTheDefaultBubbleWidth() {
        val link = MessageMedia(type = "link", url = "https://example.com/notes")
        assertNull(replyAttachmentWidth(emptyList(), listOf(link), null))

        val sticker = MessageMedia(type = "sticker", url = "", width = 100, height = 100)
        assertNull(replyAttachmentWidth(listOf(sticker), emptyList(), null))
    }
}
