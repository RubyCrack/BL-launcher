package com.ruben.launcherruby.ui.settings

import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.*

class SettingsDisplayController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val actualizarEstadoBoton: (TextView?, Boolean) -> Unit,
    private val aplicarModoMovimientoSettings: () -> Unit,
    private val aplicarBrillo: (Float) -> Unit,
    private val mostrarInfo: (titulo: String, mensaje: String) -> Unit
) {

    private val themeMotionController = SettingsThemeMotionController(
        activity,
        profilePrefs,
        actualizarEstadoBoton,
        aplicarModoMovimientoSettings,
        mostrarInfo
    )
    private val brightnessController = SettingsBrightnessController(
        profilePrefs,
        actualizarEstadoBoton
    ) { brightness ->
        if (brightness == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            activity.window.attributes = activity.window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        } else {
            aplicarBrillo(brightness)
        }
    }
    private val nightModeController = SettingsNightModeController(profilePrefs, actualizarEstadoBoton)
    private val ledController = SettingsLedController(activity, profilePrefs, actualizarEstadoBoton)

    fun bindDarkMode(binding: TabDisplayDarkmodeBinding) {
        themeMotionController.bind(binding)
    }

    fun bindScreenOn(binding: TabDisplayScreenBinding) {
        themeMotionController.bindScreenOn(binding)
    }

    fun bindMotion(binding: TabAppearanceMotionBinding) {
        themeMotionController.bindMotion(binding)
    }

    fun bindBrightness(binding: TabDisplayBrightnessBinding) {
        brightnessController.bind(binding)
    }

    fun applyStoredBrightness() {
        brightnessController.applyStoredBrightness()
    }

    fun bindNoche(binding: TabDisplayNocheBinding) {
        nightModeController.bind(binding)
    }

    fun bindLed(binding: TabDisplayLedBinding) {
        ledController.bind(binding)
    }
}
