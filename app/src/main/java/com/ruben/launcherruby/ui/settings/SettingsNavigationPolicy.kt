package com.ruben.launcherruby.ui.settings

enum class SettingsSection(val key: String) {
    APPEARANCE("appearance"),
    FUNCTIONS("functions"),
    CONNECTIONS("connections"),
    USER("user"),
    SYSTEM("system"),
    ADVANCED("advanced");

    companion object {
        fun fromKey(key: String?): SettingsSection? = entries.firstOrNull { it.key == key }
    }
}

data class SettingsRoute(
    val section: SettingsSection,
    val tab: String
)

object SettingsNavigationPolicy {

    val DEFAULT = SettingsRoute(SettingsSection.APPEARANCE, "home")

    private val tabs = mapOf(
        SettingsSection.APPEARANCE to setOf("home", "theme", "display", "backgrounds", "effects", "lighting", "music"),
        SettingsSection.FUNCTIONS to setOf("music", "apps", "automation", "driving", "location"),
        SettingsSection.CONNECTIONS to setOf("wifi", "radio", "obd"),
        SettingsSection.USER to setOf("profile"),
        SettingsSection.SYSTEM to setOf("permissions", "update", "about", "actions"),
        SettingsSection.ADVANCED to setOf("status", "telemetry", "logs", "diagnostics", "tweaks")
    )

    private val defaults = mapOf(
        SettingsSection.APPEARANCE to "home",
        SettingsSection.FUNCTIONS to "apps",
        SettingsSection.CONNECTIONS to "wifi",
        SettingsSection.USER to "profile",
        SettingsSection.SYSTEM to "about",
        SettingsSection.ADVANCED to "status"
    )

    fun restore(section: String?, tab: String?): SettingsRoute {
        SettingsSection.fromKey(section)?.let { canonical ->
            return canonical(canonical, tab)
        }
        return when (section) {
            "theme" -> when (tab) {
                "wallpaper", "splash" -> route(SettingsSection.APPEARANCE, "backgrounds")
                else -> route(SettingsSection.APPEARANCE, "home")
            }
            "display" -> when (tab) {
                "gps" -> route(SettingsSection.FUNCTIONS, "location")
                "unit" -> route(SettingsSection.FUNCTIONS, "driving")
                "led" -> route(SettingsSection.APPEARANCE, "lighting")
                "brightness", "noche" -> route(SettingsSection.APPEARANCE, "display")
                else -> route(SettingsSection.APPEARANCE, "theme")
            }
            "features" -> when (tab) {
                "mus", "music" -> route(SettingsSection.FUNCTIONS, "music")
                "aut", "automation" -> route(SettingsSection.FUNCTIONS, "automation")
                "drv", "driver" -> route(SettingsSection.FUNCTIONS, "driving")
                else -> route(SettingsSection.FUNCTIONS, "apps")
            }
            "general" -> when (tab) {
                "health" -> route(SettingsSection.ADVANCED, "status")
                "radio" -> route(SettingsSection.CONNECTIONS, "radio")
                "permisos" -> route(SettingsSection.SYSTEM, "permissions")
                "update" -> route(SettingsSection.SYSTEM, "update")
                "exit" -> route(SettingsSection.SYSTEM, "actions")
                else -> route(SettingsSection.SYSTEM, "about")
            }
            "connections" -> route(SettingsSection.CONNECTIONS, if (tab == "radio") "radio" else "wifi")
            "user" -> route(SettingsSection.USER, "profile")
            else -> DEFAULT
        }
    }

    private fun canonical(section: SettingsSection, tab: String?): SettingsRoute {
        val resolved = tab?.takeIf { it in tabs.getValue(section) } ?: defaults.getValue(section)
        return route(section, resolved)
    }

    private fun route(section: SettingsSection, tab: String): SettingsRoute = SettingsRoute(section, tab)
}
