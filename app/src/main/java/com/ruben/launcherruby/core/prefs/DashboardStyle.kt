package com.ruben.launcherruby.core.prefs

internal fun ProfilePrefsManager.dashboardStyle(dashboard: String): String {
    val minimal = when (dashboard) {
        "classic" -> getBoolean(Prefs.Key.CLASSIC_MINIMAL, Prefs.Default.CLASSIC_MINIMAL)
        "card" -> getBoolean(Prefs.Key.CARD_MINIMAL, Prefs.Default.CARD_MINIMAL)
        "performance" -> getBoolean(Prefs.Key.PERFORMANCE_MINIMAL, Prefs.Default.PERFORMANCE_MINIMAL)
        else -> false
    }
    return when {
        minimal -> "minimal"
        getString(Prefs.Key.GRAPHICS_QUALITY, Prefs.Default.GRAPHICS_QUALITY) == "enhanced" -> "enhanced"
        else -> "standard"
    }
}
