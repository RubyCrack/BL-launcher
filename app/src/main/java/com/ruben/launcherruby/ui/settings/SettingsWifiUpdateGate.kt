package com.ruben.launcherruby.ui.settings

/** Keeps delayed Wi-Fi results scoped to the currently visible tab binding. */
internal class SettingsWifiUpdateGate {
    private var activeGeneration = 0L

    fun activate(): Long = ++activeGeneration

    fun clear() {
        ++activeGeneration
    }

    fun isActive(generation: Long): Boolean = generation == activeGeneration
}
