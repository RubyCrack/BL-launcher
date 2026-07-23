package com.ruben.launcherruby.ui.home.startup

internal enum class HomeSecondaryReleaseReason(val reportName: String) {
    MAP_CONFIGURED("map_configured"),
    MAP_UNAVAILABLE("map_unavailable"),
    MAP_FAILED("map_failed"),
    TIMEOUT("timeout")
}

internal class HomeSecondaryStartupGate {
    private var essentialsReady = false
    private var pendingReason: HomeSecondaryReleaseReason? = null
    private var released = false

    @Synchronized
    fun onEssentialsReady(): HomeSecondaryReleaseReason? {
        essentialsReady = true
        return releaseIfReady()
    }

    @Synchronized
    fun onMapSignal(reason: HomeSecondaryReleaseReason): HomeSecondaryReleaseReason? {
        if (released) return null
        if (pendingReason == null) pendingReason = reason
        return releaseIfReady()
    }

    private fun releaseIfReady(): HomeSecondaryReleaseReason? {
        if (released || !essentialsReady) return null
        val reason = pendingReason ?: return null
        released = true
        return reason
    }
}
