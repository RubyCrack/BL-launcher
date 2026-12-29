package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.theme.ScreenBrightnessPolicy
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabDisplayBrightnessBinding

internal class SettingsBrightnessController(
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val applyBrightness: (Float) -> Unit
) {
    fun bind(binding: TabDisplayBrightnessBinding) {
        fun updateMode(manual: Boolean, persist: Boolean) {
            if (persist) {
                profilePrefs.putString(Prefs.Key.BRILLO_MODO, if (manual) "manual" else "auto")
            }
            updateButtonState(binding.btnBrilloManual, manual)
            updateButtonState(binding.btnBrilloAuto, !manual)
            binding.layoutSeekBrillo.visibility = if (manual) View.VISIBLE else View.GONE
            if (manual) {
                applyStoredBrightness()
            } else {
                applyBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            }
        }

        val storedLevel = ScreenBrightnessPolicy.normalizedLevel(
            profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, Prefs.Default.BRILLO_VALOR)
        )
        binding.seekBrillo.progress = ScreenBrightnessPolicy.seekProgress(storedLevel)
        binding.txtBrilloValor.text = "$storedLevel%"

        binding.seekBrillo.setOnSeekBarChangeListener(
            SettingsSliderListener(
                preview = { progress, fromUser ->
                    val level = ScreenBrightnessPolicy.levelFromSeek(progress)
                    binding.txtBrilloValor.text = "$level%"
                    if (fromUser) applyBrightness(ScreenBrightnessPolicy.windowBrightness(level))
                },
                save = { progress ->
                    profilePrefs.putInt(Prefs.Key.BRILLO_VALOR, ScreenBrightnessPolicy.levelFromSeek(progress))
                }
            )
        )

        updateMode(profilePrefs.getString(Prefs.Key.BRILLO_MODO, Prefs.Default.BRILLO_MODO) == "manual", false)
        binding.btnBrilloManual.setOnClickListener { updateMode(true, true) }
        binding.btnBrilloAuto.setOnClickListener { updateMode(false, true) }
    }

    fun applyStoredBrightness() {
        applyBrightness(ScreenBrightnessPolicy.storedBrightness(profilePrefs))
    }
}
