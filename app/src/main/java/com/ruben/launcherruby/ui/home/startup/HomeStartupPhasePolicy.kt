package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase

internal object HomeStartupPhasePolicy {
    fun releaseReason(phase: StartupMapPhase): HomeSecondaryReleaseReason? = when (phase) {
        StartupMapPhase.MAP_READY_CONFIGURED -> HomeSecondaryReleaseReason.MAP_CONFIGURED
        StartupMapPhase.UNAVAILABLE -> HomeSecondaryReleaseReason.MAP_UNAVAILABLE
        StartupMapPhase.FAILED -> HomeSecondaryReleaseReason.MAP_FAILED
        else -> null
    }
}
