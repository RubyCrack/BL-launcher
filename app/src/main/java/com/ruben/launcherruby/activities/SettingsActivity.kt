package com.ruben.launcherruby.activities

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.utils.Prefs
import java.io.File
import java.io.FileOutputStream

// @Suppress solo para systemUiVisibility — API 28 no tiene WindowInsetsController
@Suppress("DEPRECATION")
class SettingsActivity : AppCompatActivity() {

    // ── Estado de instancia (NO companion — el companion sobrevive a la app entera
    //    y puede desfasarse del Bundle en recreaciones por presión de memoria) ──────
    private var ultimaSeccion = "theme"
    private var ultimoTab     = "dashboard"

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }

    // Vistas infladas una sola vez y reutilizadas
    private val viewCache = mutableMapOf<String, View>()

    // Hilo WiFi — lazy: solo arranca si el usuario entra en Connections
    private val hiloWifi: HandlerThread by lazy {
        HandlerThread("hilo-wifi").also { it.start() }
    }
    private val handlerWifi: Handler by lazy { Handler(hiloWifi.looper) }
    private val handlerUI = Handler(Looper.getMainLooper())

    // BroadcastReceiver para scan WiFi — evita el race condition del postDelayed fijo
    private var wifiScanReceiver: BroadcastReceiver? = null

    // Colores cacheados — parseColor es costoso en Cortex-A53 si se llama en cada tap
    private val colorSidebarInactivo = Color.parseColor("#BBFFFFFF")
    private val colorSidebarActivo   = Color.WHITE

    // Fondo del botón activo creado una sola vez
    private val fondoSidebarActivo = GradientDrawable().apply {
        setColor(Color.parseColor("#33FFFFFF"))
        cornerRadius = 16f
    }

    // ── Selectores de imagen ─────────────────────────────────────────────────

    private val pickWallpaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val path = guardarImagenLocal(it, "wallpaper_custom.jpg") ?: return@let
            prefs.edit().putString(Prefs.Key.WALLPAPER_PATH, path).apply()
            try {
                val bmp = android.graphics.BitmapFactory.decodeFile(path)
                if (bmp != null) WallpaperManager.getInstance(this).setBitmap(bmp)
            } catch (_: Exception) {}
            viewCache.remove("theme_wall")
            Toast.makeText(this, "Fondo guardado ✓", Toast.LENGTH_SHORT).show()
            mostrarSeccionTheme("wallpaper")
        }
    }

    private val pickSplash = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val path = guardarImagenLocal(it, "splash_custom.jpg") ?: return@let
            prefs.edit().putString(Prefs.Key.SPLASH_PATH, path).apply()
            viewCache.remove("theme_spl")
            Toast.makeText(this, "Splash guardado ✓", Toast.LENGTH_SHORT).show()
            mostrarSeccionTheme("splash")
        }
    }

    // ── Ciclo de vida ────────────────────────────────────────────────────────

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("seccion", ultimaSeccion)
        outState.putString("tab",     ultimoTab)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ocultarBarrasSistema()
        configurarSidebar()

        val seccion = savedInstanceState?.getString("seccion") ?: ultimaSeccion
        val tab     = savedInstanceState?.getString("tab")     ?: ultimoTab

        when (seccion) {
            "display"     -> mostrarSeccionDisplay(tab)
            "general"     -> mostrarSeccionGeneral(tab)
            "connections" -> mostrarSeccionConnections()
            "theme"       -> mostrarSeccionTheme(tab)
            else          -> mostrarSeccionTheme("dashboard")
        }
    }

    override fun onResume() {
        super.onResume()
        ocultarBarrasSistema()
        aplicarBrilloGuardado()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Cancela callbacks pendientes del hilo UI antes de nada
        handlerUI.removeCallbacksAndMessages(null)

        // Desregistra el receiver WiFi si quedó activo
        desregistrarWifiReceiver()

        // Solo paramos el HandlerThread si el lazy fue evaluado (i.e., si el hilo existe)
        // Comprobamos isAlive en lugar de usar ::hiloWifi.isInitialized, porque
        // los lazy de clase no exponen isInitialized sin reflection
        try {
            if (hiloWifi.isAlive) {
                handlerWifi.removeCallbacksAndMessages(null)
                hiloWifi.quitSafely()
            }
        } catch (_: Exception) {}

        viewCache.clear()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ocultarBarrasSistema()
    }

    private fun ocultarBarrasSistema() {
        // systemUiVisibility deprecated en API 30+, pero estamos en API 28
        window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
    }

    // ── Sidebar ──────────────────────────────────────────────────────────────

    private fun configurarSidebar() {
        binding.btnMenuFeatures.setOnClickListener    { mostrarSeccionFeatures("general") }
        binding.btnMenuTheme.setOnClickListener       { mostrarSeccionTheme("dashboard") }
        binding.btnMenuDisplay.setOnClickListener     { mostrarSeccionDisplay("darkmode") }
        binding.btnMenuGeneral.setOnClickListener     { mostrarSeccionGeneral("about") }
        binding.btnMenuUser.setOnClickListener        { mostrarSeccionReservada("User", binding.btnMenuUser) }
        binding.btnMenuConnections.setOnClickListener { mostrarSeccionConnections() }
        binding.btnVolverSettings.setOnClickListener  { finish() }
    }

    private fun marcarSidebarActivo(botonActivo: TextView) {
        listOf(
            binding.btnMenuFeatures, binding.btnMenuTheme, binding.btnMenuDisplay,
            binding.btnMenuGeneral, binding.btnMenuUser, binding.btnMenuConnections
        ).forEach { boton ->
            if (boton == botonActivo) {
                boton.background = fondoSidebarActivo
                boton.setTextColor(colorSidebarActivo)
                boton.alpha = 1.0f
            } else {
                boton.background = null
                boton.setTextColor(colorSidebarInactivo)
                boton.alpha = 0.6f
            }
        }
    }

    /**
     * Muestra una pestaña en un contenedor usando caché para no inflar el mismo layout
     * dos veces. Gestiona correctamente el parent para evitar vistas huérfanas o duplicadas.
     */
    private fun mostrarTab(contenedor: FrameLayout, cacheKey: String, layoutRes: Int, init: (View) -> Unit) {
        val vista = viewCache.getOrPut(cacheKey) {
            layoutInflater.inflate(layoutRes, contenedor, false).also { init(it) }
        }
        if (vista.parent === contenedor) return
        (vista.parent as? ViewGroup)?.removeView(vista)
        contenedor.removeAllViews()
        contenedor.addView(vista)
    }

    // ════════════════════════════════════════════════════════════════════════
    // THEME — Dashboard, Wallpaper, Splash
    // ════════════════════════════════════════════════════════════════════════

    private fun mostrarSeccionTheme(tabInicial: String) {
        ultimaSeccion = "theme"
        marcarSidebarActivo(binding.btnMenuTheme)
        binding.contenidoSettings.removeAllViews()

        val vista     = layoutInflater.inflate(R.layout.section_features, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.featuresContenido)
        val tabDash   = vista.findViewById<TextView>(R.id.tabDashboard)
        val tabWall   = vista.findViewById<TextView>(R.id.tabWallpaper)
        val tabSpl    = vista.findViewById<TextView>(R.id.tabSplash)

        fun marcarTab(activo: TextView) =
            listOf(tabDash, tabWall, tabSpl).forEach { it.alpha = if (it == activo) 1f else 0.5f }

        val showDashboard = {
            ultimoTab = "dashboard"
            marcarTab(tabDash)
            mostrarTab(contenido, "theme_dash", R.layout.tab_features_dashboard) { v ->
                val dotClassic = v.findViewById<View>(R.id.dotClassic)
                val dotCard    = v.findViewById<View>(R.id.dotCard)

                val imgPreview = v.findViewById<ImageView>(R.id.imgClassicDashboardPreview)
                val file = File(filesDir, "dashboard_preview.jpg")
                if (file.exists()) {
                    val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                    imgPreview?.setImageBitmap(bitmap)
                }

                fun actualizar(tipo: String) {
                    dotClassic.visibility = if (tipo == "classic") View.VISIBLE else View.GONE
                    dotCard.visibility    = if (tipo == "card")    View.VISIBLE else View.GONE
                }

                actualizar(prefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO) ?: Prefs.Default.DASHBOARD_TIPO)

                v.findViewById<androidx.cardview.widget.CardView>(R.id.cardClassicDashboard).setOnClickListener {
                    prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "classic").apply()
                    actualizar("classic")
                    Toast.makeText(this, "Dashboard Clásico seleccionado", Toast.LENGTH_SHORT).show()
                }
                v.findViewById<androidx.cardview.widget.CardView>(R.id.cardCardDashboard).setOnClickListener {
                    prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "card").apply()
                    actualizar("card")
                    Toast.makeText(this, "Card Dashboard — próximamente", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val showWallpaper = {
            ultimoTab = "wallpaper"
            marcarTab(tabWall)
            mostrarTab(contenido, "theme_wall", R.layout.tab_features_wallpaper) { v ->
                val imgPreview = v.findViewById<ImageView>(R.id.imgWallpaperPreview)
                val dotDefault = v.findViewById<View>(R.id.dotWallpaperDefault)
                val dotCustom  = v.findViewById<View>(R.id.dotWallpaperCustom)

                fun actualizarPuntos() {
                    val hasCustom = prefs.getString(Prefs.Key.WALLPAPER_PATH, null) != null
                    dotDefault?.visibility = if (hasCustom) View.GONE else View.VISIBLE
                    dotCustom?.visibility  = if (hasCustom) View.VISIBLE else View.GONE
                }

                prefs.getString(Prefs.Key.WALLPAPER_PATH, null)?.let { path ->
                    val f = File(path)
                    if (f.exists()) imgPreview?.setImageURI(Uri.fromFile(f))
                }
                actualizarPuntos()

                // Botón Predeterminado
                v.findViewById<View>(R.id.cardWallpaperDefault)?.setOnClickListener {
                    prefs.edit().remove(Prefs.Key.WALLPAPER_PATH).apply()
                    imgPreview?.setImageDrawable(null)
                    actualizarPuntos()
                    Toast.makeText(this, "Fondo predeterminado", Toast.LENGTH_SHORT).show()
                }

                // Botón Personalizado
                v.findViewById<View>(R.id.btnBrowseWallpaper)?.setOnClickListener {
                    pickWallpaper.launch(arrayOf("image/*"))
                }
            }
        }

        val showSplash = {
            ultimoTab = "splash"
            marcarTab(tabSpl)
            mostrarTab(contenido, "theme_spl", R.layout.tab_features_splash) { v ->
                val imgPreview = v.findViewById<ImageView>(R.id.imgSplashPreview)
                prefs.getString(Prefs.Key.SPLASH_PATH, null)?.let { path ->
                    val f = File(path)
                    if (f.exists()) imgPreview.setImageURI(Uri.fromFile(f))
                }
                v.findViewById<View>(R.id.btnBrowseSplash).setOnClickListener {
                    pickSplash.launch(arrayOf("image/*"))
                }
            }
        }

        tabDash.setOnClickListener { showDashboard() }
        tabWall.setOnClickListener { showWallpaper() }
        tabSpl.setOnClickListener  { showSplash() }

        when (tabInicial) {
            "wallpaper" -> showWallpaper()
            "splash"    -> showSplash()
            else        -> showDashboard()
        }
        binding.contenidoSettings.addView(vista)
    }

    // ════════════════════════════════════════════════════════════════════════
    // DISPLAY — DarkMode, Brillo, Unidades, GPS, Modo Noche
    // ════════════════════════════════════════════════════════════════════════

    private fun mostrarSeccionDisplay(tabInicial: String) {
        ultimaSeccion = "display"
        marcarSidebarActivo(binding.btnMenuDisplay)
        binding.contenidoSettings.removeAllViews()

        val vista     = layoutInflater.inflate(R.layout.section_display, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.displayContenido)
        val tabDark   = vista.findViewById<TextView>(R.id.tabDarkMode)
        val tabBright = vista.findViewById<TextView>(R.id.tabBrightness)
        val tabUnit   = vista.findViewById<TextView>(R.id.tabUnit)
        val tabGps    = vista.findViewById<TextView>(R.id.tabGps)
        val tabNoche  = vista.findViewById<TextView>(R.id.tabNoche)

        fun marcarTab(activo: TextView) =
            listOf(tabDark, tabBright, tabUnit, tabGps, tabNoche).forEach { it.alpha = if (it == activo) 1f else 0.5f }

        // ── Dark Mode ────────────────────────────────────────────────────────

        val showDarkMode = {
            ultimoTab = "darkmode"
            marcarTab(tabDark)
            mostrarTab(contenido, "disp_dark", R.layout.tab_display_darkmode) { v ->
                val btnLight = v.findViewById<TextView>(R.id.btnLight)
                val btnDark  = v.findViewById<TextView>(R.id.btnDark)
                val btnAuto  = v.findViewById<TextView>(R.id.btnAuto)
                val btnOff   = v.findViewById<TextView>(R.id.btnScreenOff)
                val btnOn    = v.findViewById<TextView>(R.id.btnScreenOn)

                fun seleccionarModo(modo: String) {
                    prefs.edit().putString(Prefs.Key.MODO_OSCURO, modo).apply()
                    listOf(btnLight, btnDark, btnAuto).forEach {
                        it?.isSelected = false; it?.alpha = 0.5f; it?.setTextColor(Color.WHITE)
                    }
                    when (modo) {
                        "light" -> { btnLight?.isSelected = true; btnLight?.alpha = 1f; btnLight?.setTextColor(Color.BLACK) }
                        "dark"  -> { btnDark?.isSelected  = true; btnDark?.alpha  = 1f; btnDark?.setTextColor(Color.BLACK) }
                        "auto"  -> { btnAuto?.isSelected  = true; btnAuto?.alpha  = 1f; btnAuto?.setTextColor(Color.BLACK) }
                    }
                    AppCompatDelegate.setDefaultNightMode(when (modo) {
                        "light" -> AppCompatDelegate.MODE_NIGHT_NO
                        "dark"  -> AppCompatDelegate.MODE_NIGHT_YES
                        else    -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    })
                }

                seleccionarModo(prefs.getString(Prefs.Key.MODO_OSCURO, Prefs.Default.MODO_OSCURO) ?: Prefs.Default.MODO_OSCURO)
                btnLight?.setOnClickListener { seleccionarModo("light") }
                btnDark?.setOnClickListener  { seleccionarModo("dark") }
                btnAuto?.setOnClickListener  { seleccionarModo("auto") }

                fun seleccionarPantalla(on: Boolean) {
                    prefs.edit().putBoolean(Prefs.Key.PANTALLA_ON, on).apply()
                    btnOff?.isSelected = !on; btnOff?.alpha = if (!on) 1f else 0.5f
                    btnOff?.setTextColor(if (!on) Color.BLACK else Color.WHITE)
                    btnOn?.isSelected  =  on; btnOn?.alpha  = if (on)  1f else 0.5f
                    btnOn?.setTextColor(if (on) Color.BLACK else Color.WHITE)
                    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                seleccionarPantalla(prefs.getBoolean(Prefs.Key.PANTALLA_ON, true))
                btnOff?.setOnClickListener { seleccionarPantalla(false) }
                btnOn?.setOnClickListener  { seleccionarPantalla(true) }
            }
        }

        // ── Brillo ───────────────────────────────────────────────────────────

        val showBrightness = {
            ultimoTab = "brightness"
            marcarTab(tabBright)
            mostrarTab(contenido, "disp_bright", R.layout.tab_display_brightness) { v ->
                val btnManual  = v.findViewById<TextView>(R.id.btnBrilloManual)
                val btnAutoB   = v.findViewById<TextView>(R.id.btnBrilloAuto)
                val layoutSeek = v.findViewById<View>(R.id.layoutSeekBrillo)
                val seekBrillo = v.findViewById<SeekBar>(R.id.seekBrillo)
                val txtValor   = v.findViewById<TextView>(R.id.txtBrilloValor)

                fun seleccionarModoBrillo(manual: Boolean) {
                    prefs.edit().putString(Prefs.Key.BRILLO_MODO, if (manual) "manual" else "auto").apply()
                    btnManual?.isSelected = manual
                    btnManual?.alpha = if (manual) 1f else 0.5f
                    btnManual?.setTextColor(if (manual) Color.BLACK else Color.WHITE)
                    btnAutoB?.isSelected = !manual
                    btnAutoB?.alpha = if (!manual) 1f else 0.5f
                    btnAutoB?.setTextColor(if (!manual) Color.BLACK else Color.WHITE)
                    layoutSeek?.visibility = if (manual) View.VISIBLE else View.GONE
                    if (!manual) {
                        val p = window.attributes
                        p.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        window.attributes = p
                    }
                }

                val brilloActual = prefs.getInt(Prefs.Key.BRILLO_VALOR, Prefs.Default.BRILLO_VALOR)
                seekBrillo?.max      = 90
                seekBrillo?.progress = (brilloActual - 10).coerceAtLeast(0)
                txtValor?.text       = "$brilloActual%"

                seekBrillo?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val v2 = (p + 10).coerceIn(10, 100)
                        txtValor?.text = "$v2%"
                        aplicarBrillo(v2 / 100f)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        prefs.edit().putInt(Prefs.Key.BRILLO_VALOR, ((sb?.progress ?: 60) + 10).coerceIn(10, 100)).apply()
                    }
                })

                seleccionarModoBrillo(
                    (prefs.getString(Prefs.Key.BRILLO_MODO, Prefs.Default.BRILLO_MODO) ?: Prefs.Default.BRILLO_MODO) == "manual"
                )
                btnManual?.setOnClickListener { seleccionarModoBrillo(true) }
                btnAutoB?.setOnClickListener  { seleccionarModoBrillo(false) }
            }
        }

        // ── Unidades ─────────────────────────────────────────────────────────

        val showUnit = {
            ultimoTab = "unit"
            marcarTab(tabUnit)
            mostrarTab(contenido, "disp_unit", R.layout.tab_display_unit) { v ->
                fun <T : TextView> selector(btn1: T?, btn2: T?, key: String, v1: String, v2: String, default: String) {
                    fun sel(s: String) {
                        prefs.edit().putString(key, s).apply()
                        btn1?.isSelected = (s == v1); btn1?.alpha = if (s == v1) 1f else 0.5f
                        btn1?.setTextColor(if (s == v1) Color.BLACK else Color.WHITE)
                        btn2?.isSelected = (s == v2); btn2?.alpha = if (s == v2) 1f else 0.5f
                        btn2?.setTextColor(if (s == v2) Color.BLACK else Color.WHITE)
                    }
                    sel(prefs.getString(key, default) ?: default)
                    btn1?.setOnClickListener { sel(v1) }
                    btn2?.setOnClickListener { sel(v2) }
                }
                selector(v.findViewById(R.id.btn12h),      v.findViewById(R.id.btn24h),        Prefs.Key.FORMATO_HORA, "12", "24", Prefs.Default.FORMATO_HORA)
                selector(v.findViewById(R.id.btnKm),       v.findViewById(R.id.btnMile),       Prefs.Key.UNIDAD_VEL,   "km", "mi", Prefs.Default.UNIDAD_VEL)
                selector(v.findViewById(R.id.btnCelsius),  v.findViewById(R.id.btnFahrenheit), Prefs.Key.UNIDAD_TEMP,  "C",  "F",  Prefs.Default.UNIDAD_TEMP)
            }
        }

        // ── GPS ──────────────────────────────────────────────────────────────

        val showGps = {
            ultimoTab = "gps"
            marcarTab(tabGps)
            mostrarTab(contenido, "disp_gps", R.layout.tab_display_gps) { v ->
                val switchMaster  = v.findViewById<Switch>(R.id.switchGpsMaster)
                val switchVelo    = v.findViewById<Switch>(R.id.switchVelocimetro)
                val seekIntervalo = v.findViewById<SeekBar>(R.id.seekGpsIntervalo)
                val txtIntervalo  = v.findViewById<TextView>(R.id.txtGpsIntervaloValor)
                val etLat         = v.findViewById<EditText>(R.id.etLatDefault)
                val etLon         = v.findViewById<EditText>(R.id.etLonDefault)
                val tarjetaVelo   = v.findViewById<View>(R.id.tarjetaVelocimetro)
                val tarjetaInter  = v.findViewById<View>(R.id.tarjetaIntervalo)

                fun actualizarEstadoGps(on: Boolean) {
                    switchVelo?.isEnabled    = on
                    seekIntervalo?.isEnabled = on
                    tarjetaVelo?.alpha       = if (on) 1f else 0.4f
                    tarjetaInter?.alpha      = if (on) 1f else 0.4f
                }

                val gpsActivado = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
                switchMaster?.isChecked = gpsActivado
                actualizarEstadoGps(gpsActivado)
                switchMaster?.setOnCheckedChangeListener { _, on ->
                    prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, on).apply()
                    actualizarEstadoGps(on)
                }

                switchVelo?.isChecked = prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
                switchVelo?.setOnCheckedChangeListener { _, on ->
                    prefs.edit().putBoolean(Prefs.Key.VELOCIMETRO_ON, on).apply()
                }

                val msActual = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
                seekIntervalo?.max      = 9
                seekIntervalo?.progress = ((msActual / 1000) - 1).toInt().coerceIn(0, 9)
                txtIntervalo?.text      = "${msActual / 1000}s"
                seekIntervalo?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { txtIntervalo?.text = "${p + 1}s" }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        prefs.edit().putLong(Prefs.Key.GPS_INTERVALO_MS, ((sb?.progress ?: 1) + 1) * 1000L).apply()
                    }
                })

                etLat?.setText(prefs.getFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT).toString())
                etLon?.setText(prefs.getFloat(Prefs.Key.LON_DEFAULT, Prefs.Default.LON_DEFAULT).toString())

                v.findViewById<View>(R.id.btnObtenerActuales)?.setOnClickListener {
                    val lm = getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
                    try {
                        val loc = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                            ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
                        if (loc != null) {
                            etLat?.setText(loc.latitude.toString())
                            etLon?.setText(loc.longitude.toString())
                            Toast.makeText(this@SettingsActivity, "Ubicación actualizada ✓", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@SettingsActivity, "Sin señal GPS", Toast.LENGTH_LONG).show()
                        }
                    } catch (_: SecurityException) {
                        Toast.makeText(this@SettingsActivity, "Permiso de ubicación denegado", Toast.LENGTH_SHORT).show()
                    }
                }

                v.findViewById<View>(R.id.btnGuardarCoordenadas)?.setOnClickListener {
                    val lat = etLat?.text.toString().toFloatOrNull()
                    val lon = etLon?.text.toString().toFloatOrNull()
                    if (lat != null && lon != null) {
                        prefs.edit().putFloat(Prefs.Key.LAT_DEFAULT, lat).putFloat(Prefs.Key.LON_DEFAULT, lon).apply()
                        Toast.makeText(this@SettingsActivity, "Guardado ✓", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@SettingsActivity, "Coordenadas inválidas", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // ── Modo Noche ───────────────────────────────────────────────────────

        val showNoche = {
            ultimoTab = "noche"
            marcarTab(tabNoche)
            mostrarTab(contenido, "disp_noche", R.layout.tab_display_noche) { v ->
                val btnAuto     = v.findViewById<TextView>(R.id.btnNocheAuto)
                val btnOn       = v.findViewById<TextView>(R.id.btnNocheOn)
                val btnOff      = v.findViewById<TextView>(R.id.btnNocheOff)
                val layoutHoras = v.findViewById<View>(R.id.layoutHorasNoche)
                val seekIni     = v.findViewById<SeekBar>(R.id.seekNocheInicio)
                val seekFin     = v.findViewById<SeekBar>(R.id.seekNocheFin)
                val txtIni      = v.findViewById<TextView>(R.id.txtNocheInicioValor)
                val txtFin      = v.findViewById<TextView>(R.id.txtNocheFinValor)

                fun seleccionarModoNoche(modo: String) {
                    prefs.edit().putString(Prefs.Key.MODO_NOCHE, modo).apply()
                    listOf(btnAuto, btnOn, btnOff).forEach {
                        it?.isSelected = false; it?.alpha = 0.5f; it?.setTextColor(Color.WHITE)
                    }
                    when (modo) {
                        "auto" -> { btnAuto?.isSelected = true; btnAuto?.alpha = 1f; btnAuto?.setTextColor(Color.BLACK); layoutHoras?.visibility = View.VISIBLE }
                        "on"   -> { btnOn?.isSelected   = true; btnOn?.alpha   = 1f; btnOn?.setTextColor(Color.BLACK);   layoutHoras?.visibility = View.GONE }
                        "off"  -> { btnOff?.isSelected  = true; btnOff?.alpha  = 1f; btnOff?.setTextColor(Color.BLACK);  layoutHoras?.visibility = View.GONE }
                    }
                }

                val horaIni = prefs.getInt(Prefs.Key.NOCHE_HORA_INI, Prefs.Default.NOCHE_HORA_INI)
                val horaFin = prefs.getInt(Prefs.Key.NOCHE_HORA_FIN, Prefs.Default.NOCHE_HORA_FIN)

                seekIni?.max = 23; seekIni?.progress = horaIni; txtIni?.text = "%02d:00".format(horaIni)
                seekFin?.max = 23; seekFin?.progress = horaFin; txtFin?.text = "%02d:00".format(horaFin)

                seekIni?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { txtIni?.text = "%02d:00".format(p) }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { prefs.edit().putInt(Prefs.Key.NOCHE_HORA_INI, sb?.progress ?: Prefs.Default.NOCHE_HORA_INI).apply() }
                })
                seekFin?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { txtFin?.text = "%02d:00".format(p) }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { prefs.edit().putInt(Prefs.Key.NOCHE_HORA_FIN, sb?.progress ?: Prefs.Default.NOCHE_HORA_FIN).apply() }
                })

                seleccionarModoNoche(prefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE) ?: Prefs.Default.MODO_NOCHE)
                btnAuto?.setOnClickListener { seleccionarModoNoche("auto") }
                btnOn?.setOnClickListener   { seleccionarModoNoche("on") }
                btnOff?.setOnClickListener  { seleccionarModoNoche("off") }
            }
        }

        tabDark.setOnClickListener   { showDarkMode() }
        tabBright.setOnClickListener { showBrightness() }
        tabUnit.setOnClickListener   { showUnit() }
        tabGps?.setOnClickListener   { showGps() }
        tabNoche?.setOnClickListener { showNoche() }

        when (tabInicial) {
            "brightness" -> showBrightness()
            "unit"       -> showUnit()
            "gps"        -> showGps()
            "noche"      -> showNoche()
            else         -> showDarkMode()
        }
        binding.contenidoSettings.addView(vista)
    }

    // ════════════════════════════════════════════════════════════════════════
    // GENERAL — About, Update, Exit
    // ════════════════════════════════════════════════════════════════════════

    private fun mostrarSeccionGeneral(tabInicial: String) {
        ultimaSeccion = "general"
        marcarSidebarActivo(binding.btnMenuGeneral)
        binding.contenidoSettings.removeAllViews()

        val vista     = layoutInflater.inflate(R.layout.section_general, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.generalContenido)
        val tabAbout  = vista.findViewById<TextView>(R.id.tabAbout)
        val tabUpdate = vista.findViewById<TextView>(R.id.tabUpdate)
        val tabExit   = vista.findViewById<TextView>(R.id.tabExit)

        fun marcarTab(a: TextView) =
            listOf(tabAbout, tabUpdate, tabExit).forEach { it.alpha = if (it == a) 1f else 0.5f }

        val showAbout = {
            ultimoTab = "about"
            marcarTab(tabAbout)
            mostrarTab(contenido, "gen_about", R.layout.tab_general_about) { v ->
                v.findViewById<TextView>(R.id.rowDeviceNameValue).text = Build.MODEL
                v.findViewById<TextView>(R.id.rowModelValue).text      = "${Build.MANUFACTURER} ${Build.MODEL}"
                v.findViewById<TextView>(R.id.rowFirmwareValue).text   = Build.DISPLAY
                v.findViewById<TextView>(R.id.rowAndroidValue).text    = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                v.findViewById<TextView>(R.id.rowSoftwareValue).text   =
                    try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (_: Exception) { "1.0" }
            }
        }

        val showUpdate = {
            ultimoTab = "update"
            marcarTab(tabUpdate)
            mostrarTab(contenido, "gen_update", R.layout.tab_general_update) { v ->
                val versionActual = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "—" } catch (_: Exception) { "—" }
                v.findViewById<TextView>(R.id.txtVersionInstalada)?.text = "Versión instalada: $versionActual"
                v.findViewById<TextView>(R.id.btnCheckUpdate)?.setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RubyCrack/BL-launcher/releases")))
                    } catch (_: Exception) {
                        Toast.makeText(this, "No hay navegador disponible", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val showExit = {
            ultimoTab = "exit"
            marcarTab(tabExit)
            mostrarTab(contenido, "gen_exit", R.layout.tab_general_exit) { v ->
                v.findViewById<TextView>(R.id.btnExit)?.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("Salir de BlackBird").setMessage("¿Cerrar el launcher?")
                        .setPositiveButton("Salir") { _, _ -> finishAffinity() }
                        .setNegativeButton("Cancelar", null).show()
                }
                v.findViewById<TextView>(R.id.btnReboot)?.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("Reiniciar sistema").setMessage("¿Reiniciar el dispositivo?")
                        .setPositiveButton("Reiniciar") { _, _ -> ejecutarReboot() }
                        .setNegativeButton("Cancelar", null).show()
                }
                v.findViewById<TextView>(R.id.btnReset)?.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("Restablecer configuración")
                        .setMessage("Borrará todos los ajustes de BlackBird. El sistema no se verá afectado.")
                        .setPositiveButton("Restablecer") { _, _ -> restablecerConfig() }
                        .setNegativeButton("Cancelar", null).show()
                }
            }
        }

        tabAbout.setOnClickListener  { showAbout() }
        tabUpdate.setOnClickListener { showUpdate() }
        tabExit.setOnClickListener   { showExit() }
        when (tabInicial) { "update" -> showUpdate(); "exit" -> showExit(); else -> showAbout() }
        binding.contenidoSettings.addView(vista)
    }

    // ════════════════════════════════════════════════════════════════════════
    // CONNECTIONS — WiFi, Celular
    // ════════════════════════════════════════════════════════════════════════

    @SuppressLint("MissingPermission")
    private fun mostrarSeccionConnections() {
        ultimaSeccion = "connections"
        marcarSidebarActivo(binding.btnMenuConnections)
        binding.contenidoSettings.removeAllViews()

        val vista      = layoutInflater.inflate(R.layout.section_connections, binding.contenidoSettings, false)
        val contenido  = vista.findViewById<FrameLayout>(R.id.connectionsContenido)
        val tabWifi    = vista.findViewById<TextView>(R.id.tabWifi)
        val tabCelular = vista.findViewById<TextView>(R.id.tabCelular)

        fun marcarTab(a: TextView) =
            listOf(tabWifi, tabCelular).forEach { it?.alpha = if (it == a) 1f else 0.5f }

        // showWifi usa mostrarTab (igual que el resto) — corrige el bug original donde
        // cada entrada inflaba el layout de nuevo sin usar viewCache
        val showWifi = {
            marcarTab(tabWifi)
            mostrarTab(contenido, "conn_wifi", R.layout.tab_connections_wifi) { v ->
                val btnOff      = v.findViewById<TextView>(R.id.btnWifiOff)
                val btnOn       = v.findViewById<TextView>(R.id.btnWifiOn)
                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

                // RecyclerView en lugar de LinearLayout + ScrollView para no cargar
                // todas las vistas a la vez en la GPU PowerVR GE8300
                val recycler    = v.findViewById<RecyclerView>(R.id.listaRedes)
                val txtSinRedes = v.findViewById<TextView>(R.id.txtSinRedes)

                recycler?.layoutManager = LinearLayoutManager(this)

                fun actualizarBotonVisual(isOn: Boolean) {
                    btnOff?.isSelected = !isOn
                    btnOff?.alpha = if (!isOn) 1f else 0.5f
                    btnOff?.setTextColor(if (!isOn) Color.BLACK else Color.WHITE)
                    btnOn?.isSelected = isOn
                    btnOn?.alpha = if (isOn) 1f else 0.5f
                    btnOn?.setTextColor(if (isOn) Color.BLACK else Color.WHITE)
                }

                // Actualiza la lista desde los resultados ya disponibles (llamado desde
                // el BroadcastReceiver o directamente si ya hay resultados cacheados)
                fun actualizarListaRedes() {
                    handlerWifi.removeCallbacksAndMessages(null)
                    handlerWifi.post {
                        try {
                            val redes     = wifiManager.scanResults ?: emptyList()
                            val conectado = try { wifiManager.connectionInfo?.ssid?.replace("\"", "") ?: "" } catch (_: Exception) { "" }
                            val ordenadas = redes.sortedByDescending { it.level }

                            handlerUI.post {
                                try {
                                    if (ordenadas.isEmpty()) {
                                        txtSinRedes?.visibility = View.VISIBLE
                                        recycler?.visibility    = View.GONE
                                        return@post
                                    }
                                    txtSinRedes?.visibility = View.GONE
                                    recycler?.visibility    = View.VISIBLE
                                    recycler?.adapter = WifiAdapter(ordenadas, conectado) {
                                        startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                                    }
                                } catch (e: Exception) { e.printStackTrace() }
                            }
                        } catch (_: SecurityException) {
                            handlerUI.post {
                                Toast.makeText(this@SettingsActivity, "Falta permiso de ubicación para ver redes", Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) { e.printStackTrace() }
                    }
                }

                // BroadcastReceiver — reemplaza el postDelayed fijo que fallaba en CPU lenta.
                // Android 9 (API 28) aplica throttling al scan (mínimo ~30s entre scans),
                // por lo que los resultados pueden tener hasta 30s de antigüedad.
                desregistrarWifiReceiver()
                wifiScanReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        val exito = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
                        if (exito) actualizarListaRedes()
                    }
                }
                registerReceiver(wifiScanReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))

                val estadoInicial = try { wifiManager.isWifiEnabled } catch (_: Exception) { false }
                actualizarBotonVisual(estadoInicial)

                // En Android 10+ no podemos activar/desactivar WiFi desde app tercera
                btnOff?.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        try { startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
                        catch (_: Exception) { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                    } else {
                        try { @Suppress("DEPRECATION") wifiManager.isWifiEnabled = false } catch (_: Exception) {}
                        actualizarBotonVisual(false)
                    }
                }

                btnOn?.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        try { startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
                        catch (_: Exception) { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                    } else {
                        try { @Suppress("DEPRECATION") wifiManager.isWifiEnabled = true } catch (_: Exception) {}
                        actualizarBotonVisual(true)
                        // Lanzamos el scan; el receiver recibe el resultado cuando esté listo
                        try { @Suppress("DEPRECATION") wifiManager.startScan() } catch (_: Exception) {}
                    }
                }

                if (estadoInicial) {
                    // Mostramos resultados cacheados del sistema inmediatamente mientras
                    // esperamos el callback del nuevo scan
                    actualizarListaRedes()
                    try { @Suppress("DEPRECATION") wifiManager.startScan() } catch (_: Exception) {}
                }
            }
        }

        val showCelular = {
            marcarTab(tabCelular)
            mostrarTab(contenido, "conn_celular", R.layout.section_reservada) { v ->
                v.findViewById<TextView>(R.id.txtReservadaNombre)?.text = "Cellular"
                v.findViewById<TextView>(R.id.txtReservadaInfo)?.text   = "Esta radio no tiene datos móviles."
            }
        }

        tabWifi?.setOnClickListener    { showWifi() }
        tabCelular?.setOnClickListener { showCelular() }
        showWifi()
        binding.contenidoSettings.addView(vista)
    }

    private fun desregistrarWifiReceiver() {
        wifiScanReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
            wifiScanReceiver = null
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // FEATURES — General, Music, Automation, Driver
    // ════════════════════════════════════════════════════════════════════════

    private fun mostrarSeccionFeatures(tabInicial: String) {
        ultimaSeccion = "features"
        marcarSidebarActivo(binding.btnMenuFeatures)
        binding.contenidoSettings.removeAllViews()

        val vista = layoutInflater.inflate(R.layout.section_features_real, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.featuresRealContenido)

        val tabGen = vista.findViewById<TextView>(R.id.tabFeatGeneral)
        val tabMus = vista.findViewById<TextView>(R.id.tabFeatMusic)
        val tabAut = vista.findViewById<TextView>(R.id.tabFeatAutomation)
        val tabDrv = vista.findViewById<TextView>(R.id.tabFeatDriver)

        fun marcarTab(a: TextView) = listOf(tabGen, tabMus, tabAut, tabDrv).forEach {
            it.alpha = if (it == a) 1f else 0.5f
        }

        val showGen = {
            marcarTab(tabGen)
            mostrarTab(contenido, "feat_gen", R.layout.tab_feautres_general) { v ->
                val btnWOff = v.findViewById<TextView>(R.id.btnWidgetOff)
                val btnWOn  = v.findViewById<TextView>(R.id.btnWidgetOn)
                fun setW(on: Boolean) {
                    prefs.edit().putBoolean("show_android_widget", on).apply()
                    btnWOff.background = if (!on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnWOff.setTextColor(if (!on) Color.BLACK else Color.WHITE)
                    btnWOn.background = if (on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnWOn.setTextColor(if (on) Color.BLACK else Color.WHITE)
                }
                setW(prefs.getBoolean("show_android_widget", true))
                btnWOff.setOnClickListener { setW(false) }
                btnWOn.setOnClickListener  { setW(true) }

                val btnRNever = v.findViewById<TextView>(R.id.btnReturnNever)
                val btnR30    = v.findViewById<TextView>(R.id.btnReturn30s)
                val btnR1m    = v.findViewById<TextView>(R.id.btnReturn1m)
                fun setR(time: String) {
                    prefs.edit().putString("auto_return", time).apply()
                    listOf(btnRNever, btnR30, btnR1m).forEach {
                        it.background = null
                        it.setTextColor(Color.WHITE)
                    }
                    when(time) {
                        "never" -> { btnRNever.background = getDrawable(R.drawable.bg_toggle_selected); btnRNever.setTextColor(Color.BLACK) }
                        "30s"   -> { btnR30.background = getDrawable(R.drawable.bg_toggle_selected); btnR30.setTextColor(Color.BLACK) }
                        "1m"    -> { btnR1m.background = getDrawable(R.drawable.bg_toggle_selected); btnR1m.setTextColor(Color.BLACK) }
                    }
                }
                setR(prefs.getString("auto_return", "never") ?: "never")
                btnRNever.setOnClickListener { setR("never") }
                btnR30.setOnClickListener    { setR("30s") }
                btnR1m.setOnClickListener    { setR("1m") }
            }
        }

        val showMus = {
            marcarTab(tabMus)
            mostrarTab(contenido, "feat_mus", R.layout.tab_features_music) { v ->
                val btnResOff = v.findViewById<TextView>(R.id.btnResumeOff)
                val btnResOn  = v.findViewById<TextView>(R.id.btnResumeOn)
                fun setRes(on: Boolean) {
                    prefs.edit().putBoolean("auto_resume", on).apply()
                    btnResOff.background = if (!on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnResOff.setTextColor(if (!on) Color.BLACK else Color.WHITE)
                    btnResOn.background = if (on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnResOn.setTextColor(if (on) Color.BLACK else Color.WHITE)
                }
                setRes(prefs.getBoolean("auto_resume", false))
                btnResOff.setOnClickListener { setRes(false) }
                btnResOn.setOnClickListener  { setRes(true) }

                val btnWidOff = v.findViewById<TextView>(R.id.btnMusicWidgetOff)
                val btnWidOn  = v.findViewById<TextView>(R.id.btnMusicWidgetOn)
                fun setWid(on: Boolean) {
                    prefs.edit().putBoolean("show_music_widget", on).apply()
                    btnWidOff.background = if (!on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnWidOff.setTextColor(if (!on) Color.BLACK else Color.WHITE)
                    btnWidOn.background = if (on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnWidOn.setTextColor(if (on) Color.BLACK else Color.WHITE)
                }
                setWid(prefs.getBoolean("show_music_widget", true))
                btnWidOff.setOnClickListener { setWid(false) }
                btnWidOn.setOnClickListener  { setWid(true) }
            }
        }

        val showAut = {
            marcarTab(tabAut)
            mostrarTab(contenido, "feat_aut", R.layout.tab_features_automation) { v ->
                val switchReturn = v.findViewById<Switch>(R.id.switchReturnHome)
                switchReturn?.isChecked = prefs.getBoolean("auto_launch_return", true)
                switchReturn?.setOnCheckedChangeListener { _, isChecked ->
                    prefs.edit().putBoolean("auto_launch_return", isChecked).apply()
                }
            }
        }

        val showDrv = {
            marcarTab(tabDrv)
            mostrarTab(contenido, "feat_drv", R.layout.tab_feautres_driver) { v ->
                val btnDOff = v.findViewById<TextView>(R.id.btnDriverOff)
                val btnDOn  = v.findViewById<TextView>(R.id.btnDriverOn)
                fun setD(on: Boolean) {
                    prefs.edit().putBoolean("driver_assist", on).apply()
                    btnDOff.background = if (!on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnDOff.setTextColor(if (!on) Color.BLACK else Color.WHITE)
                    btnDOn.background = if (on) getDrawable(R.drawable.bg_toggle_selected) else null
                    btnDOn.setTextColor(if (on) Color.BLACK else Color.WHITE)
                }
                setD(prefs.getBoolean("driver_assist", false))
                btnDOff.setOnClickListener { setD(false) }
                btnDOn.setOnClickListener  { setD(true) }
            }
        }

        tabGen.setOnClickListener { showGen() }
        tabMus.setOnClickListener { showMus() }
        tabAut.setOnClickListener { showAut() }
        tabDrv.setOnClickListener { showDrv() }

        when (tabInicial) {
            "music"      -> showMus()
            "automation" -> showAut()
            "driver"     -> showDrv()
            else         -> showGen()
        }
        binding.contenidoSettings.addView(vista)
    }

    // ════════════════════════════════════════════════════════════════════════
    // SECCIONES RESERVADAS (Features, User)
    // ════════════════════════════════════════════════════════════════════════

    private fun mostrarSeccionReservada(nombre: String, boton: TextView) {
        marcarSidebarActivo(boton)
        binding.contenidoSettings.removeAllViews()
        val v = layoutInflater.inflate(R.layout.section_reservada, binding.contenidoSettings, false)
        v.findViewById<TextView>(R.id.txtReservadaNombre)?.text = nombre
        v.findViewById<TextView>(R.id.txtReservadaInfo)?.text   = "Próximamente: ajustes de $nombre."
        binding.contenidoSettings.addView(v)
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun ejecutarReboot() {
        try {
            Runtime.getRuntime().exec(arrayOf("reboot"))
        } catch (_: SecurityException) {
            Toast.makeText(this, "Sin permiso para reiniciar. Usa los ajustes del sistema.", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
        } catch (e: java.io.IOException) {
            Toast.makeText(this, "Error al reiniciar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun restablecerConfig() {
        // commit() en lugar de apply() — la nueva Activity arranca inmediatamente
        // después y necesita leer las prefs ya limpias desde disco
        prefs.edit().clear().commit()
        listOf("foto_papa_perfil.jpg", "foto_ruben_perfil.jpg", "wallpaper_custom.jpg", "splash_custom.jpg")
            .forEach { try { File(filesDir, it).delete() } catch (_: Exception) {} }
        viewCache.clear()
        Toast.makeText(this, "Configuración restablecida ✓", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
    }

    private fun aplicarBrillo(valor: Float) {
        val p = window.attributes
        p.screenBrightness = valor.coerceIn(0.1f, 1.0f)
        window.attributes = p
    }

    private fun aplicarBrilloGuardado() {
        if ((prefs.getString(Prefs.Key.BRILLO_MODO, Prefs.Default.BRILLO_MODO) ?: Prefs.Default.BRILLO_MODO) == "manual") {
            aplicarBrillo(prefs.getInt(Prefs.Key.BRILLO_VALOR, Prefs.Default.BRILLO_VALOR) / 100f)
        }
    }

    private fun guardarImagenLocal(uri: Uri, fileName: String): String? = try {
        val inputStream = contentResolver.openInputStream(uri) ?: return null
        val file = File(filesDir, fileName)
        FileOutputStream(file).use { inputStream.copyTo(it) }
        inputStream.close()
        file.absolutePath
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }

    // ════════════════════════════════════════════════════════════════════════
    // RecyclerView adapter para la lista de redes WiFi
    // Sustituye al LinearLayout dinámico — la GPU PowerVR GE8300 recicla vistas
    // en lugar de tenerlas todas infladas en memoria
    // ════════════════════════════════════════════════════════════════════════

    private inner class WifiAdapter(
        private val redes: List<android.net.wifi.ScanResult>,
        private val conectado: String,
        private val onClick: () -> Unit
    ) : RecyclerView.Adapter<WifiAdapter.VH>() {

        inner class VH(val v: View) : RecyclerView.ViewHolder(v) {
            val txtNombre: TextView  = v.findViewById(R.id.txtWifiNombre)
            val txtEstado: TextView  = v.findViewById(R.id.txtWifiEstado)
            val txtSenal:  TextView  = v.findViewById(R.id.txtWifiSenal)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(layoutInflater.inflate(R.layout.item_wifi_red, parent, false))

        override fun getItemCount() = redes.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val red  = redes[position]
            val ssid = red.SSID.ifEmpty { "<Red oculta>" }

            holder.txtNombre.text = ssid

            val estaConectado = ssid == conectado
            holder.txtEstado.text       = if (estaConectado) "Conectado" else ""
            holder.txtEstado.visibility = if (estaConectado) View.VISIBLE else View.GONE

            val iconoRes = when (WifiManager.calculateSignalLevel(red.level, 5)) {
                4    -> R.drawable.ic_wifi_4_bar
                3    -> R.drawable.ic_wifi_3_bar
                2    -> R.drawable.ic_wifi_2_bar
                else -> R.drawable.ic_wifi_1_bar
            }
            holder.txtSenal.text = ""
            holder.txtSenal.setCompoundDrawablesWithIntrinsicBounds(iconoRes, 0, 0, 0)

            holder.v.setOnClickListener { onClick() }
        }
    }
}