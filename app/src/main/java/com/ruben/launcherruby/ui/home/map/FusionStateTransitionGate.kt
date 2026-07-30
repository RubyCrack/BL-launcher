package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.location.FusionState

internal class FusionStateTransitionGate {
    private var lastState: FusionState? = null

    fun shouldReport(state: FusionState): Boolean {
        if (state == lastState) return false
        lastState = state
        return true
    }

    fun reset() {
        lastState = null
    }
}
