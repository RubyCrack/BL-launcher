package com.ruben.launcherruby.ui.settings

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
    private const val ANIMATED_BACKGROUND_MODE_OFF = 0

    fun resolve(preferredNativeRadioPackage: String?): SettingsRadioModePreset =
        SettingsRadioModePreset(
            radioRealMode = true,
            thermalWatchdogOn = true,
            animatedBackgroundMode = ANIMATED_BACKGROUND_MODE_OFF,
            waveMode = "simulated",
            musicProgressStyle = "line",
            musicPackage = preferredNativeRadioPackage,
            neonGlowOn = false,
            metalGlowOn = false,
            thermalGlowOn = false
        )
}
