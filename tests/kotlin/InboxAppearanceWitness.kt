import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.InboxAppearance
import io.github.mikeyphw.instadmx.appearance.InboxDensity
import io.github.mikeyphw.instadmx.appearance.hasTrailingMetadata
import io.github.mikeyphw.instadmx.appearance.inboxCursorAdvanced
import io.github.mikeyphw.instadmx.appearance.inboxHasOlderAction
import io.github.mikeyphw.instadmx.appearance.shouldAutoLoadInbox
import io.github.mikeyphw.instadmx.appearance.showPreview
import io.github.mikeyphw.instadmx.appearance.visibleInboxRows
import com.goldrift.instadm.data.*

fun main() {
    data class Row(val id: String, val count: Int, val marked: Boolean)
    val rows = listOf(Row("read", 0, false), Row("count", 2, false), Row("dot", 0, true), Row("both", 4, true))
    val snapshot = rows.toList()
    var cases = 0
    for (density in InboxDensity.entries) for (avatars in listOf(false, true))
        for (preview in listOf(false, true)) for (timestamps in listOf(false, true))
            for (filter in listOf(false, true)) {
                val appearance = InboxAppearance(density, avatars, preview, timestamps, filter)
                for (unreadOnly in listOf(false, true)) {
                    val result = visibleInboxRows(rows, filter, unreadOnly) { it.count > 0 || it.marked }
                    check(result.map { it.id } == if (filter && unreadOnly) listOf("count", "dot", "both") else listOf("read", "count", "dot", "both"))
                    check(rows == snapshot)
                    for (unread in listOf(false, true)) for (stamp in listOf("", "9:30 AM", " ")) {
                        check(appearance.hasTrailingMetadata(unread, stamp) == when {
                            unread -> true
                            !timestamps -> false
                            stamp == "9:30 AM" -> true
                            else -> false
                        })
                        check(appearance.showPreview(true))
                        check(appearance.showPreview(false) == preview)
                        cases++
                    }
                }
                val profile = AppearanceProfile(chat = ChatAppearance(inbox = appearance))
                check(AppearanceProfile.decode(profile.encode()) == profile)
            }
    var paging = 0
    for (filter in listOf(false, true)) for (more in listOf(false, true))
        for (loading in listOf(false, true)) for (failed in listOf(false, true)) for (refresh in listOf(false, true)) {
            check(inboxHasOlderAction(more, loading, failed) == !( !more && !loading && !failed))
            val expected = !filter && more && !loading && !failed && !refresh
            check(shouldAutoLoadInbox(filter, more, loading, failed, refresh, 7, 10) == expected)
            check(!shouldAutoLoadInbox(filter, more, loading, failed, refresh, 6, 10))
            check(!shouldAutoLoadInbox(filter, more, loading, failed, refresh, null, 10))
            check(!shouldAutoLoadInbox(filter, more, loading, failed, refresh, 0, 0))
            check(shouldAutoLoadInbox(filter, more, loading, failed, refresh, 0, 1) == expected)
            paging += 5
        }
    check(!inboxCursorAdvanced("cursor", "cursor"))
    check(!inboxCursorAdvanced("cursor", " cursor "))
    check(!inboxCursorAdvanced("cursor", ""))
    check(!inboxCursorAdvanced("cursor", "  "))
    check(inboxCursorAdvanced("cursor", "next"))
    println("PASS: $cases inbox metadata/filter/typing combinations, 48 profile round trips, $paging paging controls and 5 cursor checks")
}
