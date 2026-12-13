import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.BubblePadding
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.ChatWallpaper
import io.github.mikeyphw.instadmx.appearance.MessageDensity
import io.github.mikeyphw.instadmx.appearance.SwipeReplyDrag
import io.github.mikeyphw.instadmx.appearance.appearanceAttachmentCorner
import io.github.mikeyphw.instadmx.appearance.appearanceBubblePadding
import com.goldrift.instadm.data.*

fun main() {
    // Independent expected values preserve upstream padding and cover edit/attachment precedence.
    check(appearanceBubblePadding(false, false) == BubblePadding(14, 9, 9, 4))
    check(appearanceBubblePadding(false, true) == BubblePadding(14, 9, 14, 4))
    for (edited in listOf(false, true)) check(appearanceBubblePadding(true, edited) == BubblePadding(4, 4, 4, 4))
    for (radius in 0..32) {
        check(appearanceAttachmentCorner(radius) == if (radius < 4) 0 else radius - 4)
    }
    check(runCatching { appearanceAttachmentCorner(-1) }.isFailure)
    check(runCatching { appearanceAttachmentCorner(33) }.isFailure)
    var cases = 0
    for (density in listOf(0.75f, 1f, 2f, 3f, 4f)) {
        val threshold = 56f * density
        val max = 88f * density
        val idle = SwipeReplyDrag()
        check(idle.move(max, max) == idle && !idle.shouldReply(threshold, true))
        val start = idle.start()
        check(start.active && !start.armed(threshold))
        check(start.move(-max, max).offsetPx == 0f)
        check(start.move(Float.NaN, max) == start)
        for (step in -100..150) {
            val moved = start.move(step * density, max)
            check(moved.offsetPx == (step * density).coerceIn(0f, max))
            check(moved.shouldReply(threshold, true) == (step >= 56))
            check(!moved.shouldReply(threshold, false))
            check(!moved.reset().shouldReply(threshold, true))
            check(moved.start().offsetPx == 0f)
            cases++
        }
        for (step in -150..150) {
            val both = start.move(step * density, max, canReply = true, canEdit = true)
            check(both.offsetPx == (step * density).coerceIn(-max, max))
            check(both.shouldReply(threshold, true) == (step >= 56))
            check(both.shouldEdit(threshold, true) == (step <= -56))
            check(!both.shouldEdit(threshold, false) && !both.reset().shouldEdit(threshold, true))
            check(start.move(step * density, max, canReply = false, canEdit = true).offsetPx <= 0f)
            cases++
        }
        val armed = start.move(max, max)
        val unarmed = armed.move(-max, max)
        check(!unarmed.armed(threshold) && unarmed.move(threshold, max).armed(threshold))
    }
    for (wallpaper in ChatWallpaper.entries) for (density in MessageDensity.entries) for (swipe in listOf(false, true)) for (tap in listOf(false, true)) {
        val profile = AppearanceProfile(chat = ChatAppearance(wallpaper = wallpaper, density = density, swipeReply = swipe, doubleTapReaction = tap, bubbleRadius = 0, fontPercent = 150))
        check(AppearanceProfile.decode(profile.encode()) == profile)
    }
    println("PASS: 4 padding routes, 33 attachment radius cases, 2 invalid radii; quote geometry covered by AttachmentShapeTest, $cases gesture threshold/direction/cancellation/disabled cases at 5 densities, 48 wallpaper/density/gesture profile round trips")
}
