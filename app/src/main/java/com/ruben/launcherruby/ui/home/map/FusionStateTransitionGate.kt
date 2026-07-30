package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.location.FusionState

internal class FusionStateTransitionGate {
    private var lastReportedState: FusionState? = null
    private var pendingState: FusionState? = null
    private var pendingSinceMs = 0L

    fun shouldReport(state: FusionState, nowMs: Long): Boolean {
        if (state == lastReportedState) {
            clearPending()
            return false
        }
        if (state == FusionState.GPS_RELIABLE || state == FusionState.GPS_WEAK) {
            lastReportedState = state
            clearPending()
            return true
        }
        if (pendingState != state || nowMs < pendingSinceMs) {
            pendingState = state
            pendingSinceMs = nowMs
            return false
        }
        if (nowMs - pendingSinceMs < TRANSIENT_MIN_DURATION_MS) return false

        lastReportedState = state
        clearPending()
        return true
    }

    fun reset() {
        lastReportedState = null
        clearPending()
    }

    private fun clearPending() {
        pendingState = null
        pendingSinceMs = 0L
    }

    private companion object {
        const val TRANSIENT_MIN_DURATION_MS = 1_500L
    }
}
