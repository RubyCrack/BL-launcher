package com.ruben.launcherruby.ui.settings

import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabDisplayNocheBinding

internal class SettingsNightModeController(
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    fun bind(binding: TabDisplayNocheBinding) {
        val buttons = mapOf(
            "auto" to binding.btnNocheAuto,
            "gps" to binding.btnNocheGps,
            "on" to binding.btnNocheOn,
            "off" to binding.btnNocheOff
        )

        fun renderMode(mode: String?, persist: Boolean = false) {
            if (persist && mode != null) profilePrefs.putString(Prefs.Key.MODO_NOCHE, mode)
            buttons.forEach { (key, button) -> updateButtonState(button, key == mode) }
            binding.layoutHorasNoche.visibility = if (mode == "auto") View.VISIBLE else View.GONE
        }

        val startHour = profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21)
        val endHour = profilePrefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7)
        binding.seekNocheInicio.progress = startHour
        binding.txtNocheInicioValor.text = TIME_FORMAT.format(startHour)
        binding.seekNocheFin.progress = endHour
        binding.txtNocheFinValor.text = TIME_FORMAT.format(endHour)
        binding.seekNocheInicio.setOnSeekBarChangeListener(
            createSeekBarListener(binding.txtNocheInicioValor, Prefs.Key.NOCHE_HORA_INI)
        )
        binding.seekNocheFin.setOnSeekBarChangeListener(
            createSeekBarListener(binding.txtNocheFinValor, Prefs.Key.NOCHE_HORA_FIN)
        )

        renderMode(
            SettingsDisplayModePolicy.selectedNightMode(
                profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
            )
        )
        buttons.forEach { (mode, button) ->
            button.setOnClickListener { renderMode(mode, persist = true) }
        }
    }

    private fun createSeekBarListener(txt: TextView, key: String) =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                txt.text = TIME_FORMAT.format(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                profilePrefs.putInt(key, seekBar?.progress ?: 0)
            }
        }

    private companion object {
        const val TIME_FORMAT = "%02d:00"
    }
}

internal object SettingsDisplayModePolicy {
    fun selectedNightMode(value: String): String? = value.takeIf {
        it == "auto" || it == "gps" || it == "on" || it == "off"
    }

    fun isDynamicLedMode(value: String): Boolean = value == "dynamic"
}
