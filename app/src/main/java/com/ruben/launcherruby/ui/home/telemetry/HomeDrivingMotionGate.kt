package com.ruben.launcherruby.ui.home.telemetry

/** Emits one cancellation for an initial/changed disallowed motion policy. */
internal class HomeDrivingMotionGate {
    private var wasAllowed: Boolean? = null

    fun shouldCancel(allowed: Boolean): Boolean {
        val cancel = !allowed && wasAllowed != false
        wasAllowed = allowed
        return cancel
    }

    fun forceCancel() {
        wasAllowed = false
    }
}
