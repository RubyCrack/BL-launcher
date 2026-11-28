package com.ruben.launcherruby.ui.home.map

internal object HomeMapSurfacePolicy {
    enum class CardMapMode(val wireValue: String) {
        INTEGRATED("integrated"),
        FREEFORM("freeform"),
        DISABLED("disabled"),
        NOT_APPLICABLE("none")
    }

    fun requiresMap(dashboardType: String?, cardMapEnabled: Boolean = true): Boolean =
        dashboardType == "card" && cardMapEnabled

    fun cardMapMode(
        dashboardType: String?,
        cardMapEnabled: Boolean,
        freeformEnabled: Boolean,
        freeformSupported: Boolean = true
    ): CardMapMode = when {
        dashboardType != "card" -> CardMapMode.NOT_APPLICABLE
        cardMapEnabled -> CardMapMode.INTEGRATED
        freeformEnabled && freeformSupported -> CardMapMode.FREEFORM
        else -> CardMapMode.DISABLED
    }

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
