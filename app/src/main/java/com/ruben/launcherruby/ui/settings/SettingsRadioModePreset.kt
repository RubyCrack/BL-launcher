package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.prefs.Prefs

internal data class SettingsRadioModePreset(
    val radioRealMode: Boolean,
    val thermalWatchdogOn: Boolean,
    val animatedBackgroundMode: Int,
    val waveMode: String,
    val musicProgressStyle: String,
    val musicPackage: String?,
    val neonGlowOn: Boolean,
    val metalGlowOn: Boolean,
    val thermalGlowOn: Boolean
)

internal object SettingsRadioModePresetPolicy {
    fun resolve(preferredNativeRadioPackage: String?): SettingsRadioModePreset =
        SettingsRadioModePreset(
            radioRealMode = true,
            thermalWatchdogOn = true,
            animatedBackgroundMode = Prefs.BG_MODE_OFF,
            waveMode = "simulated",
            musicProgressStyle = "line",
            musicPackage = preferredNativeRadioPackage,
            neonGlowOn = false,
            metalGlowOn = false,
            thermalGlowOn = false
        )
}
