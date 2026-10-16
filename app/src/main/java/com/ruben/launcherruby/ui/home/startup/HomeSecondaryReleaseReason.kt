package com.ruben.launcherruby.ui.home.startup

internal enum class HomeSecondaryReleaseReason(val reportName: String) {
    MAP_CONFIGURED("map_configured"),
    MAP_UNAVAILABLE("map_unavailable"),
    MAP_FAILED("map_failed"),
    TIMEOUT("timeout")
}

