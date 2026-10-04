package com.ruben.launcherruby.ui.home.map

internal object HomeMapSurfacePolicy {
    fun requiresMap(dashboardType: String?, cardMapEnabled: Boolean = true): Boolean =
        dashboardType == "card" && cardMapEnabled

    fun requiresRecreation(
        currentDashboard: String?, requestedDashboard: String?,
        appliedCardMapEnabled: Boolean, requestedCardMapEnabled: Boolean
    ): Boolean = currentDashboard != requestedDashboard ||
        requiresMap(currentDashboard, appliedCardMapEnabled) !=
        requiresMap(requestedDashboard, requestedCardMapEnabled)
}
