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

class SettingsDisplayController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val actualizarEstadoBoton: (TextView?, Boolean) -> Unit,
    private val aplicarModoMovimientoSettings: () -> Unit,
    private val aplicarBrillo: (Float) -> Unit,
    private val mostrarInfo: (titulo: String, mensaje: String) -> Unit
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
        val presetButtons = mapOf(
            MotionSettingsManager.MODE_OFF to binding.btnMotionOff,
            MotionSettingsManager.MODE_LOW to binding.btnMotionLow,
            MotionSettingsManager.MODE_MEDIUM to binding.btnMotionMedium,
            MotionSettingsManager.MODE_HIGH to binding.btnMotionHigh,
            MotionSettingsManager.MODE_CUSTOM to binding.btnMotionCustom
        )

        // true mientras pintamos los switches en código, para no disparar el
        // listener (que convertiría un render en un "tweak" → custom).
        var suppress = false

        fun renderSwitches(cfg: MotionSettingsManager.MotionConfig) {
            suppress = true
            binding.switchMotionTouch.isChecked = cfg.touch
            binding.switchMotionTransitions.isChecked = cfg.transitions
            binding.switchMotionAmbient.isChecked = cfg.ambient
            binding.switchMotionGlow.isChecked = cfg.glow
            binding.switchMotionFft.isChecked = cfg.fft
            binding.switchMotionCanvas.isChecked = cfg.canvas
            binding.switchMotionMap.isChecked = cfg.map
            suppress = false
        }

        fun highlight(mode: String) {
            presetButtons.forEach { (key, button) -> actualizarEstadoBoton(button, key == mode) }
        }

        fun selectMode(mode: String, persist: Boolean) {
            val normalized = MotionSettingsManager.normalize(mode)
            if (persist) profilePrefs.putString(Prefs.Key.MOTION_MODE, normalized)
            highlight(normalized)
            renderSwitches(MotionSettingsManager.config(profilePrefs))
            aplicarModoMovimientoSettings()
        }

        fun onSwitchToggled(key: String, checked: Boolean) {
            val current = MotionSettingsManager.normalize(
                profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)
            )
            if (current != MotionSettingsManager.MODE_CUSTOM) {
                // Sembrar los 7 switches con la config efectiva del preset actual,
                // para que cambiar uno no resetee los demás. Luego pasamos a custom.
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
            aplicarModoMovimientoSettings()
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
        ).forEach { (sw, key) ->
            sw.setOnCheckedChangeListener { _, isChecked -> if (!suppress) onSwitchToggled(key, isChecked) }
        }

        // Estado inicial sin persistir.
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

        wireMotionInfoButtons(binding)
    }

    /**
     * Cada botón "ⓘ" explica en lenguaje claro qué hace ese efecto y su coste, para que el
     * usuario decida con criterio en el modo Custom (importante en una radio de 1 GB de RAM).
     */
    private fun wireMotionInfoButtons(binding: TabDisplayDarkmodeBinding) {
        binding.infoMotionPresets.setOnClickListener {
            mostrarInfo(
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
            mostrarInfo(
                "Feedback táctil",
                "Pequeña animación de respuesta al pulsar botones e iconos (efecto de onda y " +
                    "escala). Hace que la interfaz se sienta más reactiva. Coste muy bajo."
            )
        }
        binding.infoMotionTransitions.setOnClickListener {
            mostrarInfo(
                "Transiciones de pantalla",
                "Animación al cambiar entre pantallas y secciones (deslizamientos y fundidos) " +
                    "en lugar de saltos secos. Coste bajo."
            )
        }
        binding.infoMotionAmbient.setOnClickListener {
            mostrarInfo(
                "Fondo animado",
                "El degradado del panel principal se mueve suavemente de forma continua, dando " +
                    "sensación de fondo \"vivo\". Coste medio: se dibuja sin parar mientras está visible."
            )
        }
        binding.infoMotionGlow.setOnClickListener {
            mostrarInfo(
                "Aura de carátula",
                "Un halo de luz alrededor de la carátula del álbum, con los colores dominantes de " +
                    "la propia portada. Efecto decorativo del reproductor. Coste medio."
            )
        }
        binding.infoMotionFft.setOnClickListener {
            mostrarInfo(
                "Espectro FFT",
                "Barras y ondas que reaccionan a la música en tiempo real, analizando el audio que " +
                    "suena. Es el efecto más pesado: úsalo solo si la radio va holgada de recursos."
            )
        }
        binding.infoMotionCanvas.setOnClickListener {
            mostrarInfo(
                "Canvas de carátula",
                "Movimiento tipo \"Canvas\": usa la carátula del álbum como fondo animado del " +
                    "reproductor. Requiere el fondo dinámico activo. Coste medio-alto."
            )
        }
        binding.infoMotionMap.setOnClickListener {
            mostrarInfo(
                "Animaciones de mapa",
                "Animaciones de la cámara del mapa (acercamientos y centrado suave) y de los " +
                    "marcadores. Si lo desactivas, el mapa se mueve de forma instantánea. Coste medio."
            )
        }
    }

    fun bindBrightness(binding: TabDisplayBrightnessBinding) {
        fun selB(manual: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.BRILLO_MODO, if (manual) "manual" else "auto")
            actualizarEstadoBoton(binding.btnBrilloManual, manual)
            actualizarEstadoBoton(binding.btnBrilloAuto, !manual)
            binding.layoutSeekBrillo.visibility = if (manual) View.VISIBLE else View.GONE
            if (manual) {
                // Aplicar de inmediato el brillo manual guardado. Antes solo se aplicaba al mover
                // el slider (o en el siguiente onResume), así que tocar "Manual" no cambiaba la
                // pantalla hasta tocar la barra.
                val valor = profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, 70).coerceIn(10, 100)
                aplicarBrillo(valor / 100f)
            } else {
                activity.window.attributes = activity.window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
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
