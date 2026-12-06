package io.github.mikeyphw.instadmx.sync

import org.junit.Test

class AdaptiveSyncTest {
    @Test fun activityRenewsDeadline() = AdaptiveSyncCases.activityRenewsDeadline()
    @Test fun visibilityAndSessionChanges() = AdaptiveSyncCases.visibilityAndSessionChanges()
    @Test fun transportHandoff() = AdaptiveSyncCases.transportHandoff()
    @Test fun settingsBounds() = AdaptiveSyncCases.settingsBounds()
    @Test fun backgroundFollowup() = AdaptiveSyncCases.backgroundFollowup()
}
