package com.ruben.launcherruby.ui.settings

internal enum class SettingsUsageAccessRoute {
    USAGE_ACCESS,
    APP_DETAILS,
    SYSTEM_SETTINGS
}

internal object SettingsUsageAccessRoutePolicy {
    fun select(
        usageAccessAvailable: Boolean,
        appDetailsAvailable: Boolean
    ): SettingsUsageAccessRoute = when {
        usageAccessAvailable -> SettingsUsageAccessRoute.USAGE_ACCESS
        appDetailsAvailable -> SettingsUsageAccessRoute.APP_DETAILS
        else -> SettingsUsageAccessRoute.SYSTEM_SETTINGS
    }

    fun <T> launch(
        routes: List<T>,
        start: (T) -> Unit
    ): T? {
        routes.forEach { route ->
            if (runCatching { start(route) }.isSuccess) return route
        }
        return null
    }
}
