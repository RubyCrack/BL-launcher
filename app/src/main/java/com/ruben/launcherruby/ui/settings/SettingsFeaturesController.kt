package com.ruben.launcherruby.ui.settings

import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding
import com.ruben.launcherruby.databinding.TabFeautresDriverBinding
import com.ruben.launcherruby.databinding.TabFeautresGeneralBinding

class SettingsFeaturesController(
    private val profilePrefs: ProfilePrefsManager,
    private val settingsAppSelectorController: SettingsAppSelectorController,
    private val actualizarEstadoBoton: (TextView, Boolean) -> Unit,
    private val mostrarPopupThermal: (onAccept: () -> Unit, onCancel: () -> Unit) -> Unit
) {

    private fun configurarToggle(bO: TextView, bI: TextView, k: String, d: Boolean) {
        fun u(on: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putBoolean(k, on)
            actualizarEstadoBoton(bO, !on)
            actualizarEstadoBoton(bI, on)
        }
        u(profilePrefs.getBoolean(k, d), false)
        bO.setOnClickListener { u(false, true) }
        bI.setOnClickListener { u(true, true) }
    }

    fun bindFeaturesGen(binding: TabFeautresGeneralBinding) {
        configurarToggle(binding.btnWidgetOff, binding.btnWidgetOn, Prefs.Key.SHOW_ANDROID_WIDGET, true)
        settingsAppSelectorController.bindFeatureGeneralApps(binding)
    }

    fun bindAutomation(binding: TabFeaturesAutomationBinding) {
        val swLaunch  = binding.switchAutoLaunchApps
        val swThermal = binding.switchThermalWatchdog

        // 1. Smart App Start
        swLaunch.isChecked = profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)
        swLaunch.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, activo)
        }

        settingsAppSelectorController.bindAutomationApps(binding)

        val returnButtons = listOf(
            binding.btnReturnNever to AutoReturnSettingPolicy.NEVER,
            binding.btnReturn30s to AutoReturnSettingPolicy.THIRTY_SECONDS,
            binding.btnReturn1m to AutoReturnSettingPolicy.ONE_MINUTE
        )
        fun selectReturnMode(value: String, persist: Boolean) {
            val normalized = AutoReturnSettingPolicy.normalize(value)
            if (persist) profilePrefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, normalized)
            returnButtons.forEach { (button, mode) ->
                actualizarEstadoBoton(button, mode == normalized)
            }
        }
        selectReturnMode(profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s"), false)
        returnButtons.forEach { (button, mode) ->
            button.setOnClickListener { selectReturnMode(mode, true) }
        }

        // 3. Thermal Watchdog
        swThermal.isChecked = profilePrefs.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON)
        swThermal.setOnCheckedChangeListener { _, activo -> handleThermalWatchdogChange(swThermal, activo) }
    }

    private fun handleThermalWatchdogChange(swThermal: SwitchCompat, activo: Boolean) {
        if (!activo) {
            profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false)
            return
        }

        mostrarPopupThermal(
            { // onAccept
                profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, true)
                setSwitchCheckedSilently(swThermal, true)
            },
            { // onCancel
                profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false)
                setSwitchCheckedSilently(swThermal, false)
            }
        )
    }

    private fun setSwitchCheckedSilently(switch: SwitchCompat, checked: Boolean) {
        switch.setOnCheckedChangeListener(null)
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, activo -> handleThermalWatchdogChange(switch, activo) }
    }

    fun bindDriver(binding: TabFeautresDriverBinding) {
        configurarToggle(binding.btnDriverOff, binding.btnDriverOn, Prefs.Key.DRIVER_ASSIST, false)
        binding.switchSpeedHmi.isChecked = profilePrefs.getBoolean(
            Prefs.Key.SPEED_ADAPTIVE_HMI,
            Prefs.Default.SPEED_ADAPTIVE_HMI
        )
        binding.switchSpeedHmi.setOnCheckedChangeListener { _, enabled ->
            profilePrefs.putBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, enabled)
        }
    }
}
