package com.ruben.launcherruby.ui.home.map

internal object HomeMapStartupGate {
    fun canInitialize(
        firstFrameReached: Boolean,
        lifecycleStarted: Boolean,
        finishing: Boolean,
        destroyed: Boolean,
        alreadyInitialized: Boolean
    ): Boolean = firstFrameReached && lifecycleStarted && !finishing && !destroyed && !alreadyInitialized
}
