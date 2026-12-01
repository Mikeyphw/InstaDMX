package com.goldrift.instadm.service

import com.goldrift.instadm.data.BackgroundSyncMode

data class BackgroundSyncPlan(
    val runForegroundService: Boolean,
    val runForegroundWatch: Boolean,
    val schedulePeriodicWork: Boolean,
)

fun resolveBackgroundSyncPlan(
    mode: BackgroundSyncMode,
    hasSession: Boolean,
    supportsBackgroundSync: Boolean,
    isForeground: Boolean,
): BackgroundSyncPlan {
    if (!supportsBackgroundSync || !hasSession) {
        return BackgroundSyncPlan(
            runForegroundService = false,
            runForegroundWatch = false,
            schedulePeriodicWork = false,
        )
    }
    return when (mode) {
        BackgroundSyncMode.Live -> BackgroundSyncPlan(
            runForegroundService = true,
            runForegroundWatch = false,
            schedulePeriodicWork = false,
        )

        BackgroundSyncMode.Periodic -> BackgroundSyncPlan(
            runForegroundService = false,
            runForegroundWatch = isForeground,
            schedulePeriodicWork = true,
        )
    }
}
