package com.ruben.launcherruby.ui.home

internal object HomeMapStartupGate {
    fun canInitialize(
        firstFrameReached: Boolean,
        lifecycleStarted: Boolean,
        finishing: Boolean,
        destroyed: Boolean,
        alreadyInitialized: Boolean
    ): Boolean = firstFrameReached && lifecycleStarted && !finishing && !destroyed && !alreadyInitialized
}
