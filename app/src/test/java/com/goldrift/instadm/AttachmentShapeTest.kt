package com.goldrift.instadm

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.ui.chat.ClusterPosition
import com.goldrift.instadm.ui.chat.hasTightAttachmentInset
import com.goldrift.instadm.ui.chat.nestedCardShape
import com.goldrift.instadm.ui.chat.quoteCardShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentShapeTest {
    @Test
    fun soloBubbleCornersPullInByTheAttachmentInset() {
        assertEquals(
            RoundedCornerShape(20.dp),
            nestedCardShape(
                isMine = false,
                position = ClusterPosition.Solo,
                touchesTop = true,
                touchesBottom = true,
            ),
        )
    }

    @Test
    fun aCardThatTouchesEveryCornerMirrorsTheCluster() {
        assertEquals(
            RoundedCornerShape(20.dp, 20.dp, 2.dp, 20.dp),
            nestedCardShape(
                isMine = true,
                position = ClusterPosition.First,
                touchesTop = true,
                touchesBottom = true,
            ),
        )
        assertEquals(
            RoundedCornerShape(2.dp, 20.dp, 20.dp, 2.dp),
            nestedCardShape(
                isMine = false,
                position = ClusterPosition.Middle,
                touchesTop = true,
                touchesBottom = true,
            ),
        )
    }

    @Test
    fun voiceBarInsideAClusterHasARoomyTopAndMirroredBottom() {
        assertEquals(
            RoundedCornerShape(20.dp, 20.dp, 20.dp, 2.dp),
            nestedCardShape(
                isMine = false,
                position = ClusterPosition.Middle,
                touchesTop = false,
                touchesBottom = true,
            ),
        )
    }

    @Test
    fun aCardWithCaptionBelowAlsoGetsARoomyBottom() {
        assertEquals(
            RoundedCornerShape(20.dp),
            nestedCardShape(
                isMine = false,
                position = ClusterPosition.Middle,
                touchesTop = false,
                touchesBottom = false,
            ),
        )
    }

    @Test
    fun quoteCardFollowsTheBubbleTopCornersAndTheQuoteInset() {
        assertEquals(
            RoundedCornerShape(20.dp),
            quoteCardShape(isMine = false, position = ClusterPosition.Solo, inset = 4.dp),
        )
        assertEquals(
            RoundedCornerShape(20.dp),
            quoteCardShape(isMine = true, position = ClusterPosition.Solo, inset = 4.dp),
        )
    }

    @Test
    fun quoteCardDoesNotMirrorATightClusterCornerToItsBottom() {
        assertEquals(
            RoundedCornerShape(2.dp, 20.dp, 20.dp, 20.dp),
            quoteCardShape(isMine = false, position = ClusterPosition.Last, inset = 4.dp),
        )
    }

    @Test
    fun customizedRadiusAppliesToNestedCardsAndQuotes() {
        assertEquals(RoundedCornerShape(0.dp), nestedCardShape(false, ClusterPosition.Middle, true, true, radius = 0))
        assertEquals(RoundedCornerShape(28.dp, 28.dp, 2.dp, 28.dp),
            nestedCardShape(true, ClusterPosition.First, true, true, radius = 32))
        assertEquals(RoundedCornerShape(2.dp, 28.dp, 28.dp, 28.dp),
            quoteCardShape(false, ClusterPosition.Last, inset = 4.dp, radius = 32))
    }

    @Test
    fun voiceNotesTakeTheTightAttachmentInset() {
        val voice = MessageMedia(type = "audio", url = "https://example.com/a.m4a")

        assertTrue(
            hasTightAttachmentInset(
                media = emptyList(),
                shares = emptyList(),
                music = emptyList(),
                locations = emptyList(),
                viewOnce = emptyList(),
                voiceNotes = listOf(voice),
                localMedia = null,
                locationEnded = false,
                unavailable = false,
            ),
        )
        assertFalse(
            hasTightAttachmentInset(
                media = emptyList(),
                shares = emptyList(),
                music = emptyList(),
                locations = emptyList(),
                viewOnce = emptyList(),
                voiceNotes = emptyList(),
                localMedia = null,
                locationEnded = false,
                unavailable = false,
            ),
        )
    }
}
