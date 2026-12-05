import io.github.mikeyphw.instadmx.sync.AdaptiveSyncCases

fun main() {
    val cases = AdaptiveSyncCases
    cases.activityRenewsDeadline()
    cases.visibilityAndSessionChanges()
    cases.transportHandoff()
    cases.settingsBounds()
    cases.backgroundFollowup()
    println("PASS: five adaptive-sync policy cases (elapsed deadlines, duplicate messages, session reset, transport handoff, bounded settings and follow-up)")
}
