package com.ruben.launcherruby.ui.settings

import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding

internal class SettingsThemeMotionController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val applyMotionSettings: () -> Unit,
    private val showInfo: (String, String) -> Unit
) {
    fun bind(binding: TabDisplayDarkmodeBinding) {
        val buttons = mapOf(
            "light" to binding.btnLight,
            "dark" to binding.btnDark,
            "auto" to binding.btnAuto
        )
        fun select(mode: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.MODO_OSCURO, mode)
            buttons.forEach { (key, button) -> updateButtonState(button, key == mode) }
        }
        select(profilePrefs.getString(Prefs.Key.MODO_OSCURO, "dark"), false)
        buttons.forEach { (key, button) -> button.setOnClickListener { select(key, true) } }

        configureScreenOnButtons(binding)
        configureMotionButtons(binding)
    }

    private fun configureScreenOnButtons(binding: TabDisplayDarkmodeBinding) {
        val buttonOff = binding.btnScreenOff
        val buttonOn = binding.btnScreenOn
        fun select(on: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putBoolean(Prefs.Key.PANTALLA_ON, on)
            updateButtonState(buttonOff, !on)
            updateButtonState(buttonOn, on)
            if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        select(profilePrefs.getBoolean(Prefs.Key.PANTALLA_ON, true), false)
        buttonOff.setOnClickListener { select(false, true) }
        buttonOn.setOnClickListener { select(true, true) }
    }

    private fun configureMotionButtons(binding: TabDisplayDarkmodeBinding) {
        val presetButtons = mapOf(
            MotionSettingsManager.MODE_OFF to binding.btnMotionOff,
            MotionSettingsManager.MODE_LOW to binding.btnMotionLow,
            MotionSettingsManager.MODE_MEDIUM to binding.btnMotionMedium,
            MotionSettingsManager.MODE_HIGH to binding.btnMotionHigh,
            MotionSettingsManager.MODE_CUSTOM to binding.btnMotionCustom
        )

        var suppress = false

        fun renderSwitches(config: MotionSettingsManager.MotionConfig) {
            suppress = true
            binding.switchMotionTouch.isChecked = config.touch
            binding.switchMotionTransitions.isChecked = config.transitions
            binding.switchMotionAmbient.isChecked = config.ambient
            binding.switchMotionGlow.isChecked = config.glow
            binding.switchMotionFft.isChecked = config.fft
            binding.switchMotionCanvas.isChecked = config.canvas
            binding.switchMotionMap.isChecked = config.map
            suppress = false
        }

        fun highlight(mode: String) {
            presetButtons.forEach { (key, button) -> updateButtonState(button, key == mode) }
        }

        fun selectMode(mode: String, persist: Boolean) {
            val normalized = MotionSettingsManager.normalize(mode)
            if (persist) profilePrefs.putString(Prefs.Key.MOTION_MODE, normalized)
            highlight(normalized)
            renderSwitches(MotionSettingsManager.config(profilePrefs))
            applyMotionSettings()
        }

        fun onSwitchToggled(key: String, checked: Boolean) {
            val current = MotionSettingsManager.normalize(
                profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)
            )
            if (current != MotionSettingsManager.MODE_CUSTOM) {
                val seed = MotionSettingsManager.config(profilePrefs)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_TOUCH, seed.touch)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_TRANSITIONS, seed.transitions)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_AMBIENT, seed.ambient)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_GLOW, seed.glow)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_FFT, seed.fft)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_CANVAS, seed.canvas)
                profilePrefs.putBoolean(Prefs.Key.MOTION_CUSTOM_MAP, seed.map)
            }
            profilePrefs.putBoolean(key, checked)
            profilePrefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_CUSTOM)
            highlight(MotionSettingsManager.MODE_CUSTOM)
            applyMotionSettings()
        }

        binding.layoutMotionCustom.visibility = View.VISIBLE
        presetButtons.forEach { (mode, button) ->
            button.setOnClickListener { selectMode(mode, true) }
        }
        listOf(
            binding.switchMotionTouch to Prefs.Key.MOTION_CUSTOM_TOUCH,
            binding.switchMotionTransitions to Prefs.Key.MOTION_CUSTOM_TRANSITIONS,
            binding.switchMotionAmbient to Prefs.Key.MOTION_CUSTOM_AMBIENT,
            binding.switchMotionGlow to Prefs.Key.MOTION_CUSTOM_GLOW,
            binding.switchMotionFft to Prefs.Key.MOTION_CUSTOM_FFT,
            binding.switchMotionCanvas to Prefs.Key.MOTION_CUSTOM_CANVAS,
            binding.switchMotionMap to Prefs.Key.MOTION_CUSTOM_MAP
        ).forEach { (switch, key) ->
            switch.setOnCheckedChangeListener { _, isChecked ->
                if (!suppress) onSwitchToggled(key, isChecked)
            }
        }

        highlight(
            MotionSettingsManager.normalize(
                profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)
            )
        )
        renderSwitches(MotionSettingsManager.config(profilePrefs))

        binding.switchReduceMotionDriving.isChecked = profilePrefs.getBoolean(
            Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
            Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        )
        binding.switchReduceMotionDriving.setOnCheckedChangeListener { _, isChecked ->
            profilePrefs.putBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, isChecked)
        }

        configureMotionInfoButtons(binding)
    }

    private fun configureMotionInfoButtons(binding: TabDisplayDarkmodeBinding) {
        binding.infoMotionPresets.setOnClickListener {
            showInfo(
                "Niveles de movimiento",
                "Elige cuánta animación quieres en todo el launcher:\n\n" +
                    "• OFF — Sin animaciones. Máxima fluidez y mínimo consumo.\n" +
                    "• LOW — Solo lo esencial: feedback al tocar y transiciones de pantalla.\n" +
                    "• MED — Equilibrado: añade el fondo animado del panel. (Recomendado)\n" +
                    "• HIGH — Todos los efectos activos. El más vistoso, el que más CPU/GPU usa.\n" +
                    "• CUST — Tú eliges efecto por efecto en la lista de abajo."
            )
        }
        binding.infoMotionTouch.setOnClickListener {
            showInfo(
                "Feedback táctil",
                "Pequeña animación de respuesta al pulsar botones e iconos (efecto de onda y " +
                    "escala). Hace que la interfaz se sienta más reactiva. Coste muy bajo."
            )
        }
        binding.infoMotionTransitions.setOnClickListener {
            showInfo(
                "Transiciones de pantalla",
                "Animación al cambiar entre pantallas y secciones (deslizamientos y fundidos) " +
                    "en lugar de saltos secos. Coste bajo."
            )
        }
        binding.infoMotionAmbient.setOnClickListener {
            showInfo(
                "Fondo animado",
                "El degradado del panel principal se mueve suavemente de forma continua, dando " +
                    "sensación de fondo \"vivo\". Coste medio: se dibuja sin parar mientras está visible."
            )
        }
        binding.infoMotionGlow.setOnClickListener {
            showInfo(
                "Aura de carátula",
                "Un halo de luz alrededor de la carátula del álbum, con los colores dominantes de " +
                    "la propia portada. Efecto decorativo del reproductor. Coste medio."
            )
        }
        binding.infoMotionFft.setOnClickListener {
            showInfo(
                "Espectro FFT",
                "Barras y ondas que reaccionan a la música en tiempo real, analizando el audio que " +
                    "suena. Es el efecto más pesado: úsalo solo si la radio va holgada de recursos."
            )
        }
        binding.infoMotionCanvas.setOnClickListener {
            showInfo(
                "Canvas de carátula",
                "Movimiento tipo \"Canvas\": usa la carátula del álbum como fondo animado del " +
                    "reproductor. Requiere el fondo dinámico activo. Coste medio-alto."
            )
        }
        binding.infoMotionMap.setOnClickListener {
            showInfo(
                "Animaciones de mapa",
                "Animaciones de la cámara del mapa (acercamientos y centrado suave) y de los " +
                    "marcadores. Si lo desactivas, el mapa se mueve de forma instantánea. Coste medio."
            )
        }
    }
}
