package com.ruben.launcherruby.ui.settings

import android.view.WindowManager
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.*
import android.graphics.Color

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

    companion object {
        private const val TIME_FORMAT = "%02d:00"
    }

    fun bindDarkMode(binding: TabDisplayDarkmodeBinding) {
        themeMotionController.bind(binding)
    }

    fun bindBrightness(binding: TabDisplayBrightnessBinding) {
        brightnessController.bind(binding)
    }

    fun applyStoredBrightness() {
        brightnessController.applyStoredBrightness()
    }

    // FIX-DEADCODE: bindUnit() y bindGps() eliminados — nunca se llamaban.
    // SettingsActivity hace su propio cableado (configurarShowUnit / setupGpsSwitches),
    // y la copia muerta de bindGps era una versión vieja y divergente: sin grey-out
    // del master, sin hook a MapManager.setRadaresActivos, sin validación de
    // coordenadas, sin la tarjeta de fusión GPS+CAN y con un botón "Obteniendo..."
    // falso. Mantenerla era una trampa de regresión si alguien la recableaba.

    fun bindNoche(binding: TabDisplayNocheBinding) {
        // Modos: auto = horas configuradas; gps = amanecer/anochecer reales (cae a las horas sin
        // fix GPS); on/off = forzado. Las horas solo aplican (y se muestran) en "auto".
        val btns = mapOf(
            "auto" to binding.btnNocheAuto,
            "gps"  to binding.btnNocheGps,
            "on"   to binding.btnNocheOn,
            "off"  to binding.btnNocheOff
        )

        fun sel(m: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.MODO_NOCHE, m)
            btns.forEach { (k, b) -> actualizarEstadoBoton(b, k == m) }
            binding.layoutHorasNoche.visibility = if (m == "auto") View.VISIBLE else View.GONE
        }

        val hI = profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21)
        val hF = profilePrefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7)
        binding.seekNocheInicio.progress = hI
        binding.txtNocheInicioValor.text = TIME_FORMAT.format(hI)
        binding.seekNocheFin.progress = hF
        binding.txtNocheFinValor.text = TIME_FORMAT.format(hF)
        
        binding.seekNocheInicio.setOnSeekBarChangeListener(
            crearSeekBarListener(binding.txtNocheInicioValor, Prefs.Key.NOCHE_HORA_INI)
        )
        binding.seekNocheFin.setOnSeekBarChangeListener(
            crearSeekBarListener(binding.txtNocheFinValor, Prefs.Key.NOCHE_HORA_FIN)
        )
        
        sel(profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE), false)
        btns.forEach { (k, b) -> b.setOnClickListener { sel(k, true) } }
    }

    private fun crearSeekBarListener(txt: TextView, key: String) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { txt.text = TIME_FORMAT.format(p) }
        override fun onStartTrackingTouch(sb: SeekBar?) { /* No-op */ }
        override fun onStopTrackingTouch(sb: SeekBar?) { profilePrefs.putInt(key, sb?.progress ?: 0) }
    }

    fun bindLed(binding: TabDisplayLedBinding) {
        setupLedMode(binding)
        setupLedColorControls(binding)
    }

    private fun setupLedMode(binding: TabDisplayLedBinding) {
        fun sel(m: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.LED_MODE, m)
            val d = m == "dynamic"
            actualizarEstadoBoton(binding.btnLedDynamic, d)
            actualizarEstadoBoton(binding.btnLedStatic, !d)
            binding.layoutLedStaticControls.visibility = if (d) View.GONE else View.VISIBLE
        }
        sel(profilePrefs.getString(Prefs.Key.LED_MODE, "dynamic"), false)
        binding.btnLedDynamic.setOnClickListener { sel("dynamic", true) }
        binding.btnLedStatic.setOnClickListener { sel("static", true) }
    }

    private fun setupLedColorControls(binding: TabDisplayLedBinding) {
        fun actualizarPreview() {
            val c = Color.rgb(binding.seekLedR.progress, binding.seekLedG.progress, binding.seekLedB.progress)
            (binding.viewLedColorPreview.background as? android.graphics.drawable.GradientDrawable)?.setColor(c)
            binding.txtLedColorHex.text = "#%02X%02X%02X".format(Color.red(c), Color.green(c), Color.blue(c))
        }

        fun guardarYEnviar() {
            val c = Color.rgb(binding.seekLedR.progress, binding.seekLedG.progress, binding.seekLedB.progress)
            profilePrefs.putInt(Prefs.Key.LED_STATIC_COLOR, c)
            com.ruben.launcherruby.core.theme.ThemeManager.updatePhysicalButtonsColor(activity, c)
        }

        val listen = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) actualizarPreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { /* No-op */ }
            override fun onStopTrackingTouch(sb: SeekBar?) { guardarYEnviar() }
        }
        listOf(binding.seekLedR, binding.seekLedG, binding.seekLedB).forEach { it.setOnSeekBarChangeListener(listen) }

        val cP = profilePrefs.getInt(Prefs.Key.LED_STATIC_COLOR, Color.RED)
        binding.seekLedR.progress = Color.red(cP)
        binding.seekLedG.progress = Color.green(cP)
        binding.seekLedB.progress = Color.blue(cP)
        actualizarPreview()

        configurarPresetsLed(
            binding.layoutLedPresets,
            binding.seekLedR,
            binding.seekLedG,
            binding.seekLedB
        ) { guardarYEnviar() }
    }

    private fun configurarPresetsLed(l: android.widget.LinearLayout, sR: SeekBar, sG: SeekBar, sB: SeekBar, onSync: () -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        val size = dp(40); val margin = dp(8)
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.WHITE).forEach { c ->
            val v = View(activity).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c) }
                layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
                    setMargins(margin, margin, margin, margin)
                }
                setOnClickListener {
                    sR.progress = Color.red(c)
                    sG.progress = Color.green(c)
                    sB.progress = Color.blue(c)
                    onSync()
                }
            }
            l.addView(v)
        }
    }
}
