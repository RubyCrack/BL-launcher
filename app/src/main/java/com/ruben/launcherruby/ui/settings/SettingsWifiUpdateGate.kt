package com.ruben.launcherruby.ui.settings

/** Keeps delayed Wi-Fi results scoped to the currently visible tab binding. */
internal class SettingsWifiUpdateGate {
    private var nextGeneration = 0L
    @Volatile private var activeGeneration: Long? = null

    fun activate(): Long = (++nextGeneration).also { activeGeneration = it }

    fun clear() {
        activeGeneration = null
    }

    fun isActive(generation: Long): Boolean = generation == activeGeneration
}
