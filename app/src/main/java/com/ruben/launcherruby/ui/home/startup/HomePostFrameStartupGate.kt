package com.ruben.launcherruby.ui.home.startup

/** Keeps non-visual Home startup work out of the first dashboard frame. */
internal object HomePostFrameStartupGate {
    fun canRun(
        firstFrameReached: Boolean,
        lifecycleStarted: Boolean,
        alreadyRan: Boolean,
        finishing: Boolean,
        destroyed: Boolean
    ): Boolean = firstFrameReached && lifecycleStarted && !alreadyRan && !finishing && !destroyed
}
