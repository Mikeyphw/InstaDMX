package io.github.mikeyphw.instadmx.sync

/** Uses elapsed time and actual policy decisions; no Android scheduler assumptions. */
object AdaptiveSyncCases {
    fun activityRenewsDeadline() {
        val window = AdaptiveSyncWindow()
        window.reset(0, visible = true)
        window.visibilityChanged(10_000, visible = false)
        check(window.remaining(10_000, 300_000) == 300_000L)
        check(window.recordMessage("m1", 180_000))
        check(window.remaining(180_000, 300_000) == 300_000L)
        check(!window.recordMessage("m1", 230_000))
        check(window.remaining(230_000, 300_000) == 250_000L)
        check(window.recordMessage("outgoing:1", 479_999))
        check(window.isActive(779_998, 300_000))
        check(!window.isActive(779_999, 300_000))
        window.expire(779_999, 300_000)
        check(window.remaining(780_000, 300_000) == 0L)
    }

    fun visibilityAndSessionChanges() {
        val window = AdaptiveSyncWindow()
        window.reset(5_000, visible = false)
        check(!window.isActive(5_000, 300_000))
        window.visibilityChanged(8_000, visible = true)
        check(window.isActive(1_000_000, 300_000))
        window.visibilityChanged(1_000_000, visible = false)
        window.visibilityChanged(1_100_000, visible = false)
        check(window.remaining(1_100_000, 300_000) == 200_000L)
        window.recordMessage("same-id", 1_101_000)
        window.reset(1_102_000, visible = false)
        check(!window.isActive(1_102_000, 300_000))
        check(window.recordMessage("same-id", 1_103_000))
        window.clearActivity()
        check(!window.isActive(1_103_001, 300_000))
        check(!window.recordMessage("", 1_103_002))
    }

    fun transportHandoff() {
        val gate = AdaptiveTransportGate()
        val first = checkNotNull(gate.beginWorker())
        check(gate.beginWorker() == null)
        check(gate.beginPass(first))
        check(!gate.reserveLive())
        check(!gate.beginPass(first))
        check(!gate.finishPass(first + 1))
        check(gate.finishPass(first))
        check(gate.reserveLive())
        check(!gate.beginPass(first))
        gate.finishWorker(first)
        check(gate.beginWorker() == null)
        gate.releaseLive()
        val second = checkNotNull(gate.beginWorker())
        check(second != first)
        check(!gate.beginPass(first))
        check(gate.beginPass(second))
        gate.finishWorker(first)
        check(!gate.reserveLive())
        gate.finishWorker(second)
        check(gate.reserveLive())
    }

    fun settingsBounds() {
        val defaults = AdaptiveSyncSettings()
        check(!defaults.enabled && defaults.standbyMinutes == 15 && defaults.quietMinutes == 5)
        check(defaults.quietMillis == 300_000L)
        check(AdaptiveSyncSettings.fromStored(true, 0, Int.MAX_VALUE) == defaults.copy(enabled = true))
        check(AdaptiveSyncSettings.fromStored(true, 60, 10).quietMillis == 600_000L)
    }

    fun backgroundFollowup() {
        val settings = AdaptiveSyncSettings(enabled = true)
        val window = AdaptiveSyncWindow()
        window.reset(0, visible = false)
        check(nextAdaptivePollDelay(settings, window, 0, false) == null)
        window.recordMessage("fresh", 1_000)
        check(nextAdaptivePollDelay(settings, window, 1_000, false) == 60_000L)
        check(nextAdaptivePollDelay(settings, window, 1_000, true) == null)
        check(nextAdaptivePollDelay(settings, window, 250_000, false) == null)
        check(nextAdaptivePollDelay(settings.copy(enabled = false), window, 2_000, false) == null)
        window.recordMessage("reply", 250_000)
        check(nextAdaptivePollDelay(settings, window, 250_000, false) == 60_000L)
        window.visibilityChanged(260_000, true)
        check(nextAdaptivePollDelay(settings, window, 260_000, false) == null)
    }
}
