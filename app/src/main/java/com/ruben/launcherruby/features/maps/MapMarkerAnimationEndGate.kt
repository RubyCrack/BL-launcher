package com.ruben.launcherruby.features.maps

/** Distinguishes a natural animator end from Android's cancel-then-end callback sequence. */
internal class MapMarkerAnimationEndGate {
    private var cancelled = false

    fun onAnimationCancelled() {
        cancelled = true
    }

    fun shouldCommitTargetOnEnd(): Boolean {
        val shouldCommit = !cancelled
        cancelled = false
        return shouldCommit
    }
}
