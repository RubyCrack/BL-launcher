package com.ruben.launcherruby.ui.settings

internal object SettingsNestedNavigationPolicy {
    private val nestedTabs = mapOf(
        SettingsSection.APPEARANCE to mapOf(
            "backgrounds" to setOf("wallpaper", "splash"),
            "display" to setOf("brightness", "night", "screen"),
            "theme" to setOf("visual", "mode"),
            "effects" to setOf("motion", "dashboard")
        ),
        SettingsSection.FUNCTIONS to mapOf(
            "driving" to setOf("assistant", "units")
        )
    )

    fun restore(section: SettingsSection, tab: String, nestedTab: String?): String? =
        nestedTab?.takeIf { it in nestedTabs[section]?.get(tab).orEmpty() }
}
