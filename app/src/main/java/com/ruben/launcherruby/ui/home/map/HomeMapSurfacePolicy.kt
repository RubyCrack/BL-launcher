package com.ruben.launcherruby.ui.home.map

internal object HomeMapSurfacePolicy {
    fun requiresMap(dashboardType: String?): Boolean = dashboardType != "performance"
}
