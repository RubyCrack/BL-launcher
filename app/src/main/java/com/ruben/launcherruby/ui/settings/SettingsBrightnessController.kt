package com.ruben.launcherruby.ui.settings

import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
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

        val storedLevel = SettingsBrightnessPolicy.normalizedLevel(
            profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, 70)
        )
        binding.seekBrillo.progress = SettingsBrightnessPolicy.seekProgress(storedLevel)
        binding.txtBrilloValor.text = "$storedLevel%"

        binding.seekBrillo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val level = SettingsBrightnessPolicy.levelFromSeek(progress)
                binding.txtBrilloValor.text = "$level%"
                if (fromUser) applyBrightness(SettingsBrightnessPolicy.windowBrightness(level))
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                profilePrefs.putInt(
                    Prefs.Key.BRILLO_VALOR,
                    SettingsBrightnessPolicy.levelFromSeek(seekBar?.progress ?: 60)
                )
            }
        })

        updateMode(profilePrefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual", false)
        binding.btnBrilloManual.setOnClickListener { updateMode(true, true) }
        binding.btnBrilloAuto.setOnClickListener { updateMode(false, true) }
    }

    fun applyStoredBrightness() {
        if (profilePrefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual") {
            val storedLevel = SettingsBrightnessPolicy.normalizedLevel(
                profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, 70)
            )
            applyBrightness(SettingsBrightnessPolicy.windowBrightness(storedLevel))
        } else {
            applyBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
}

internal object SettingsBrightnessPolicy {
    fun normalizedLevel(value: Int): Int = value.coerceIn(10, 100)

    fun seekProgress(level: Int): Int = normalizedLevel(level) - 10

    fun levelFromSeek(progress: Int): Int = (progress + 10).coerceIn(10, 100)

    fun windowBrightness(value: Int): Float = normalizedLevel(value) / 100f
}
