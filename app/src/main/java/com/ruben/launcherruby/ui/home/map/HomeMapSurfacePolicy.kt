package com.ruben.launcherruby.ui.home.map

internal object HomeMapSurfacePolicy {
    fun requiresMap(dashboardType: String?, cardMapEnabled: Boolean = true): Boolean =
        dashboardType == "card" && cardMapEnabled

    fun requiresRecreation(
        currentDashboard: String?, requestedDashboard: String?,
        appliedCardMapEnabled: Boolean, requestedCardMapEnabled: Boolean
    ): Boolean {
        val requestedLayout = when (requestedDashboard) {
            "card", "performance" -> requestedDashboard
            else -> "classic"
        }
        return currentDashboard != requestedLayout ||
            requiresMap(currentDashboard, appliedCardMapEnabled) !=
            requiresMap(requestedLayout, requestedCardMapEnabled)
    }
}
