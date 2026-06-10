package com.ruben.launcherruby.ui.settings

import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.databinding.*
import android.graphics.Color
import com.ruben.launcherruby.core.common.AlertUtils
import androidx.core.widget.addTextChangedListener

class SettingsDisplayController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val actualizarEstadoBoton: (TextView?, Boolean) -> Unit,
    private val aplicarModoMovimientoSettings: () -> Unit,
    private val aplicarBrillo: (Float) -> Unit
) {

    companion object {
        private const val TIME_FORMAT = "%02d:00"
    }

    fun bindDarkMode(binding: TabDisplayDarkmodeBinding) {
        val btns = mapOf(
            "light" to binding.btnLight,
            "dark"  to binding.btnDark,
            "auto"  to binding.btnAuto
        )
        fun sel(m: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.MODO_OSCURO, m)
            btns.forEach { (k, b) -> actualizarEstadoBoton(b, k == m) }
        }
        sel(profilePrefs.getString(Prefs.Key.MODO_OSCURO, "dark"), false)
        btns.forEach { (k, b) -> b.setOnClickListener { sel(k, true) } }

        setupScreenOnButtons(binding)
        setupMotionButtons(binding)
    }

    private fun setupScreenOnButtons(binding: TabDisplayDarkmodeBinding) {
        val btnOff = binding.btnScreenOff
        val btnOn  = binding.btnScreenOn
        fun selP(on: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putBoolean(Prefs.Key.PANTALLA_ON, on)
            actualizarEstadoBoton(btnOff, !on)
            actualizarEstadoBoton(btnOn, on)
            if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else    activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        selP(profilePrefs.getBoolean(Prefs.Key.PANTALLA_ON, true), false)
        btnOff.setOnClickListener { selP(false, true) }
        btnOn.setOnClickListener  { selP(true, true) }
    }

    private fun setupMotionButtons(binding: TabDisplayDarkmodeBinding) {
        val btns = mapOf(
            MotionSettingsManager.MODE_NORMAL to binding.btnMotionNormal,
            MotionSettingsManager.MODE_REDUCED to binding.btnMotionReduced,
            MotionSettingsManager.MODE_OFF to binding.btnMotionOff
        )

        fun select(mode: String, persist: Boolean) {
            val normalized = MotionSettingsManager.normalize(mode)
            if (persist) profilePrefs.putString(Prefs.Key.MOTION_MODE, normalized)
            btns.forEach { (key, button) -> actualizarEstadoBoton(button, key == normalized) }
            aplicarModoMovimientoSettings()
        }

        select(profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE), false)
        btns.forEach { (mode, button) ->
            button.setOnClickListener { select(mode, true) }
        }

        binding.switchReduceMotionDriving.isChecked = profilePrefs.getBoolean(
            Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
            Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        )
        binding.switchReduceMotionDriving.setOnCheckedChangeListener { _, isChecked ->
            profilePrefs.putBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, isChecked)
        }
    }

    fun bindBrightness(binding: TabDisplayBrightnessBinding) {
        fun selB(manual: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.BRILLO_MODO, if (manual) "manual" else "auto")
            actualizarEstadoBoton(binding.btnBrilloManual, manual)
            actualizarEstadoBoton(binding.btnBrilloAuto, !manual)
            binding.layoutSeekBrillo.visibility = if (manual) View.VISIBLE else View.GONE
            if (!manual) activity.window.attributes = activity.window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }

        val bA = profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, 70)
        binding.seekBrillo.progress = (bA - 10).coerceAtLeast(0)
        binding.txtBrilloValor.text = "$bA%"

        binding.seekBrillo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) {
                val v2 = (p + 10).coerceIn(10, 100)
                binding.txtBrilloValor.text = "$v2%"
                aplicarBrillo(v2 / 100f)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { /* No-op */ }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                profilePrefs.putInt(Prefs.Key.BRILLO_VALOR, (sb?.progress ?: 60) + 10)
            }
        })

        selB(profilePrefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual", false)
        binding.btnBrilloManual.setOnClickListener { selB(true, true) }
        binding.btnBrilloAuto.setOnClickListener { selB(false, true) }
    }

    fun bindUnit(binding: TabDisplayUnitBinding) {
        fun sH(fmt: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.FORMATO_HORA, fmt)
            actualizarEstadoBoton(binding.btn12h, fmt == "12")
            actualizarEstadoBoton(binding.btn24h, fmt == "24")
        }
        sH(profilePrefs.getString(Prefs.Key.FORMATO_HORA, "24"), false)
        binding.btn12h.setOnClickListener { sH("12", true) }
        binding.btn24h.setOnClickListener { sH("24", true) }

        fun sD(uni: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.UNIDAD_VEL, uni)
            actualizarEstadoBoton(binding.btnKm, uni == "km")
            actualizarEstadoBoton(binding.btnMile, uni == "mi")
        }
        sD(profilePrefs.getString(Prefs.Key.UNIDAD_VEL, "km"), false)
        binding.btnKm.setOnClickListener { sD("km", true) }
        binding.btnMile.setOnClickListener { sD("mi", true) }

        fun sT(uni: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.UNIDAD_TEMP, uni)
            actualizarEstadoBoton(binding.btnCelsius, uni == "C")
            actualizarEstadoBoton(binding.btnFahrenheit, uni == "F")
        }
        sT(profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, "C"), false)
        binding.btnCelsius.setOnClickListener { sT("C", true) }
        binding.btnFahrenheit.setOnClickListener { sT("F", true) }
    }

    fun bindGps(binding: TabDisplayGpsBinding) {
        binding.switchGpsMaster.isChecked = profilePrefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        binding.switchGpsMaster.setOnCheckedChangeListener { _, c -> profilePrefs.putBoolean(Prefs.Key.GPS_ACTIVADO, c) }

        fun selMapStyle(m: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.MAP_STYLE_MODE, m)
            actualizarEstadoBoton(binding.btnMapStyleAuto, m == "auto")
            actualizarEstadoBoton(binding.btnMapStyleLight, m == "light")
            actualizarEstadoBoton(binding.btnMapStyleDark, m == "dark")
            actualizarEstadoBoton(binding.btnMapStyleTheme, m == "theme")
        }
        selMapStyle(profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, "auto"), false)
        binding.btnMapStyleAuto.setOnClickListener { selMapStyle("auto", true) }
        binding.btnMapStyleLight.setOnClickListener { selMapStyle("light", true) }
        binding.btnMapStyleDark.setOnClickListener { selMapStyle("dark", true) }
        binding.btnMapStyleTheme.setOnClickListener { selMapStyle("theme", true) }

        binding.switchRadares.isChecked = profilePrefs.getBoolean(Prefs.Key.RADAR_ON, true)
        binding.switchRadares.setOnCheckedChangeListener { _, c -> profilePrefs.putBoolean(Prefs.Key.RADAR_ON, c) }

        binding.switchVelocimetro.isChecked = profilePrefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        binding.switchVelocimetro.setOnCheckedChangeListener { _, c -> profilePrefs.putBoolean(Prefs.Key.VELOCIMETRO_ON, c) }

        val initInt = (profilePrefs.getLong(Prefs.Key.GPS_INTERVALO_MS, 2000L) / 1000L).toInt()
        binding.seekGpsIntervalo.max = 10
        binding.seekGpsIntervalo.progress = initInt
        binding.txtGpsIntervaloValor.text = "${initInt}s"
        binding.seekGpsIntervalo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { binding.txtGpsIntervaloValor.text = "${p}s" }
            override fun onStartTrackingTouch(sb: SeekBar?) { /* No-op */ }
            override fun onStopTrackingTouch(sb: SeekBar?) { profilePrefs.putLong(Prefs.Key.GPS_INTERVALO_MS, (sb?.progress ?: 2) * 1000L) }
        })

        binding.etLatDefault.setText(profilePrefs.getString(Prefs.Key.LAT_DEFAULT_STR, "40.4168"))
        binding.etLonDefault.setText(profilePrefs.getString(Prefs.Key.LON_DEFAULT_STR, "-3.7038"))
        binding.btnGuardarCoordenadas.setOnClickListener {
            profilePrefs.putString(Prefs.Key.LAT_DEFAULT_STR, binding.etLatDefault.text.toString())
            profilePrefs.putString(Prefs.Key.LON_DEFAULT_STR, binding.etLonDefault.text.toString())
            AlertUtils.show(activity, "Coordenadas guardadas")
        }
        binding.btnObtenerActuales.setOnClickListener {
            AlertUtils.show(activity, "Obteniendo...")
        }
    }

    fun bindNoche(binding: TabDisplayNocheBinding) {
        val btns = mapOf(
            "auto" to binding.btnNocheAuto,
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
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.WHITE).forEach { c ->
            val v = View(activity).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c) }
                layoutParams = android.widget.LinearLayout.LayoutParams(40, 40).apply {
                    setMargins(8, 8, 8, 8)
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
