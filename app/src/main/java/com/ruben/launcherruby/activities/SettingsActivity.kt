package com.ruben.launcherruby.activities

import android.Manifest
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.children
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.utils.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference

// @Suppress solo para systemUiVisibility — API 28 no tiene WindowInsetsController
@Suppress("DEPRECATION")
class SettingsActivity : AppCompatActivity() {

    private var ultimaSeccion = "theme"
    private var ultimoTab     = "dashboard"

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }

    // FIX #1: Usamos WeakReference para no retener el Context (Activity) si se recrea
    private val viewCache = mutableMapOf<String, WeakReference<View>>()

    // FIX #2: Eliminamos 'lazy' para que no se instancie inútilmente en onDestroy
    private var hiloWifi: HandlerThread? = null
    private var handlerWifi: Handler? = null
    private val handlerUI = Handler(Looper.getMainLooper())

    private var wifiScanReceiver: BroadcastReceiver? = null

    private val colorSidebarInactivo = Color.parseColor("#BBFFFFFF")
    private val colorSidebarActivo   = Color.WHITE

    private val fondoSidebarActivo = GradientDrawable().apply {
        setColor(Color.parseColor("#33FFFFFF"))
        cornerRadius = 16f
    }

    private val pickWallpaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@SettingsActivity, it, "wallpaper_custom.jpg")
                if (path != null) {
                    prefs.edit().putString(Prefs.Key.WALLPAPER_PATH, path).apply()
                    try {
                        val bmp = android.graphics.BitmapFactory.decodeFile(path)
                        if (bmp != null) WallpaperManager.getInstance(this@SettingsActivity).setBitmap(bmp)
                    } catch (_: Exception) {}
                    viewCache.remove("theme_wall")
                    AlertUtils.show(this@SettingsActivity, "Fondo guardado ✓")
                    mostrarSeccionTheme("wallpaper")
                }
            }
        }
    }

    private val pickSplash = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@SettingsActivity, it, "splash_custom.jpg")
                if (path != null) {
                    prefs.edit().putString(Prefs.Key.SPLASH_PATH, path).apply()
                    viewCache.remove("theme_spl")
                    AlertUtils.show(this@SettingsActivity, "Splash guardado ✓")
                    mostrarSeccionTheme("splash")
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("seccion", ultimaSeccion)
        outState.putString("tab",     ultimoTab)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.ocultarBarrasSistema()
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
        window.ocultarBarrasSistema()
        aplicarBrilloGuardado()
        ThemeManager.applyTheme(prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), binding.animatedBackground)
    }

    override fun onDestroy() {
        super.onDestroy()
        handlerUI.removeCallbacksAndMessages(null)
        desregistrarWifiReceiver()

        // FIX #2: Ahora solo lo destruye si realmente se llegó a utilizar
        try {
            hiloWifi?.let {
                if (it.isAlive) {
                    handlerWifi?.removeCallbacksAndMessages(null)
                    it.quitSafely()
                }
            }
        } catch (_: Exception) {}
        viewCache.clear()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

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
                // OPT: mutate() clona el drawable para que cada botón
                // tenga su propio estado y no compartan pressed/selected
                boton.background = fondoSidebarActivo.mutate().constantState?.newDrawable()
                boton.setTextColor(colorSidebarActivo)
                boton.alpha = 1.0f
            } else {
                boton.background = null
                boton.setTextColor(colorSidebarInactivo)
                boton.alpha = 0.6f
            }
        }
    }

    // FIX #1: Adaptado para WeakReference
    private fun mostrarTab(contenedor: FrameLayout, cacheKey: String, layoutRes: Int, init: (View) -> Unit) {
        var vista = viewCache[cacheKey]?.get()
        if (vista == null) {
            vista = layoutInflater.inflate(layoutRes, contenedor, false).also { init(it) }
            viewCache[cacheKey] = WeakReference(vista)
        }
        if (vista.parent === contenedor) return
        (vista.parent as? ViewGroup)?.removeView(vista)
        contenedor.removeAllViews()
        contenedor.addView(vista)
    }

    // ... (El bloque mostrarSeccionTheme y mostrarSeccionDisplay sigue exactamente igual)
    private fun mostrarSeccionTheme(tabInicial: String) {
        ultimaSeccion = "theme"
        marcarSidebarActivo(binding.btnMenuTheme)
        binding.contenidoSettings.removeAllViews()

        val vista     = layoutInflater.inflate(R.layout.section_tabs, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.featuresContenido)
        val tabDash   = vista.findViewById<TextView>(R.id.tabDashboard)
        val tabWall   = vista.findViewById<TextView>(R.id.tabWallpaper)
        val tabSpl    = vista.findViewById<TextView>(R.id.tabSplash)

        fun marcarTab(activo: TextView) =
            listOf(tabDash, tabWall, tabSpl).forEach {
                it.alpha = if (it == activo) 1f else 0.5f
                it.paint.isFakeBoldText = (it == activo)
                it.invalidate()
            }

        lateinit var showDashboard: () -> Unit
        showDashboard = {
            ultimoTab = "dashboard"
            marcarTab(tabDash)
            mostrarTab(contenido, "theme_dash", R.layout.tab_features_dashboard) { v ->
                val dotClassic = v.findViewById<View>(R.id.dotClassic)
                val dotCard    = v.findViewById<View>(R.id.dotCard)
                val themeCont  = v.findViewById<LinearLayout>(R.id.themeContainer)

                val temas = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive")
                val temaActual = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

                themeCont.removeAllViews()
                temas.forEach { tema ->
                    val btn = TextView(this).apply {
                        text = tema
                        setTextColor(if (tema == temaActual) Color.WHITE else Color.parseColor("#BBFFFFFF"))
                        textSize = 14f
                        setPadding(32, 16, 32, 16)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            setMargins(0, 0, 24, 0)
                        }
                        background = GradientDrawable().apply {
                            if (tema == temaActual) {
                                setColor(Color.BLACK)
                                cornerRadius = 40f
                                setStroke(4, Color.WHITE)
                            } else {
                                setColor(Color.parseColor("#1AFFFFFF"))
                                cornerRadius = 40f
                            }
                        }
                        setOnClickListener {
                            prefs.edit().putString(Prefs.Key.UI_THEME, tema).apply()
                            AlertUtils.show(this@SettingsActivity, "Tema $tema aplicado")
                            ThemeManager.applyTheme(tema, binding.animatedBackground)
                            themeCont.children.forEach { child ->
                                if (child is TextView) {
                                    val esteEsElActual = child.text == tema
                                    child.setTextColor(if (esteEsElActual) Color.WHITE else Color.parseColor("#BBFFFFFF"))
                                    (child.background as? GradientDrawable)?.apply {
                                        if (esteEsElActual) { setColor(Color.BLACK); setStroke(4, Color.WHITE) }
                                        else { setColor(Color.parseColor("#1AFFFFFF")); setStroke(0, Color.TRANSPARENT) }
                                    }
                                }
                            }
                        }
                    }
                    themeCont.addView(btn)
                }

                val imgClassic = v.findViewById<ImageView>(R.id.imgClassicDashboardPreview)
                val imgCard    = v.findViewById<ImageView>(R.id.imgCardDashboardPreview)

                File(filesDir, "dashboard_classic.jpg").let { if (it.exists()) imgClassic?.setImageURI(Uri.fromFile(it)) }
                File(filesDir, "dashboard_card.jpg").let { if (it.exists()) imgCard?.setImageURI(Uri.fromFile(it)) }

                fun actualizar(tipo: String) {
                    dotClassic.visibility = if (tipo == "classic") View.VISIBLE else View.GONE
                    dotCard.visibility    = if (tipo == "card")    View.VISIBLE else View.GONE
                }

                actualizar(prefs.getString(Prefs.Key.DASHBOARD_TIPO, "classic") ?: "classic")

                v.findViewById<View>(R.id.cardClassicDashboard).setOnClickListener {
                    prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "classic").apply()
                    actualizar("classic")
                    AlertUtils.show(this, "Dashboard Clásico seleccionado")
                }
                v.findViewById<View>(R.id.cardCardDashboard).setOnClickListener {
                    prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "card").apply()
                    actualizar("card")
                    AlertUtils.show(this, "Card Dashboard seleccionado")
                }

                // ── Configuración de slots modulares ──────────────────────
                // Opciones: "shuffle_repeat" | "clima" | "vacio"
                val slotOpciones = mapOf(
                    R.id.optSlotA_siguiente to "shuffle_repeat",
                    R.id.optSlotA_clima     to "clima",
                    R.id.optSlotA_vacio     to "vacio",
                    R.id.optSlotB_siguiente to "shuffle_repeat",
                    R.id.optSlotB_clima     to "clima",
                    R.id.optSlotB_vacio     to "vacio"
                )

                fun actualizarVisualSlot(prefKey: String, container: LinearLayout, opcIdMap: Map<Int, String>) {
                    val actual = prefs.getString(prefKey, "") ?: ""
                    opcIdMap.forEach { (id, valor) ->
                        val tv = container.findViewById<TextView>(id) ?: return@forEach
                        val seleccionado = valor == actual
                        tv.setTextColor(if (seleccionado) Color.WHITE else Color.parseColor("#BBFFFFFF"))
                        (tv.background as? GradientDrawable)?.apply {
                            if (seleccionado) { setColor(Color.BLACK); setStroke(3, Color.WHITE) }
                            else { setColor(Color.parseColor("#2A2A3A")); setStroke(0, Color.TRANSPARENT) }
                        } ?: run {
                            tv.backgroundTintList = android.content.res.ColorStateList.valueOf(
                                if (seleccionado) Color.parseColor("#333344") else Color.parseColor("#2A2A3A")
                            )
                        }
                    }
                }

                val slotAContainer = v.findViewById<LinearLayout>(R.id.slotAContainer)
                val slotBContainer = v.findViewById<LinearLayout>(R.id.slotBContainer)

                val slotAOpcMap = mapOf(
                    R.id.optSlotA_siguiente to "shuffle_repeat",
                    R.id.optSlotA_clima to "clima",
                    R.id.optSlotA_vacio to "vacio"
                )
                val slotBOpcMap = mapOf(
                    R.id.optSlotB_siguiente to "shuffle_repeat",
                    R.id.optSlotB_clima to "clima",
                    R.id.optSlotB_vacio to "vacio"
                )

                actualizarVisualSlot(Prefs.Key.SLOT_CARD_A, slotAContainer, slotAOpcMap)
                actualizarVisualSlot(Prefs.Key.SLOT_CARD_B, slotBContainer, slotBOpcMap)

                slotAOpcMap.forEach { (id, valor) ->
                    v.findViewById<View>(id)?.setOnClickListener {
                        prefs.edit().putString(Prefs.Key.SLOT_CARD_A, valor).apply()
                        actualizarVisualSlot(Prefs.Key.SLOT_CARD_A, slotAContainer, slotAOpcMap)
                        AlertUtils.show(this, "Slot A: $valor")
                    }
                }
                slotBOpcMap.forEach { (id, valor) ->
                    v.findViewById<View>(id)?.setOnClickListener {
                        prefs.edit().putString(Prefs.Key.SLOT_CARD_B, valor).apply()
                        actualizarVisualSlot(Prefs.Key.SLOT_CARD_B, slotBContainer, slotBOpcMap)
                        AlertUtils.show(this, "Slot B: $valor")
                    }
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

                v.findViewById<View>(R.id.cardWallpaperDefault)?.setOnClickListener {
                    prefs.edit().remove(Prefs.Key.WALLPAPER_PATH).apply()
                    imgPreview?.setImageDrawable(null)
                    actualizarPuntos()
                    AlertUtils.show(this, "Fondo predeterminado")
                }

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
        val tabLed    = vista.findViewById<TextView>(R.id.tabLed)

        fun marcarTab(activo: TextView) =
            listOf(tabDark, tabBright, tabUnit, tabGps, tabNoche, tabLed).forEach {
                it.alpha = if (it == activo) 1f else 0.5f
                it.paint.isFakeBoldText = (it == activo)
                it.invalidate()
            }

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
                        "dark" -> { btnDark?.isSelected = true; btnDark?.alpha = 1f; btnDark?.setTextColor(Color.BLACK) }
                        "auto" -> { btnAuto?.isSelected = true; btnAuto?.alpha = 1f; btnAuto?.setTextColor(Color.BLACK) }
                    }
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

                val latStr = prefs.getSafeFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT).toString()
                val lonStr = prefs.getSafeFloat(Prefs.Key.LON_DEFAULT, Prefs.Default.LON_DEFAULT).toString()
                etLat?.setText(latStr)
                etLon?.setText(lonStr)

                v.findViewById<View>(R.id.btnObtenerActuales)?.setOnClickListener {
                    val lm = getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
                    try {
                        val loc = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                            ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
                        if (loc != null) {
                            etLat?.setText(loc.latitude.toString())
                            etLon?.setText(loc.longitude.toString())
                            AlertUtils.show(this@SettingsActivity, "Ubicación actualizada ✓")
                        } else {
                            AlertUtils.show(this@SettingsActivity, "Sin señal GPS")
                        }
                    } catch (_: SecurityException) {
                        AlertUtils.show(this@SettingsActivity, "Permiso de ubicación denegado")
                    }
                }

                v.findViewById<View>(R.id.btnGuardarCoordenadas)?.setOnClickListener {
                    val lat = etLat?.text.toString().trim()
                    val lon = etLon?.text.toString().trim()
                    val latF = lat.toFloatOrNull()
                    val lonF = lon.toFloatOrNull()
                    if (latF != null && lonF != null) {
                        prefs.edit()
                            .putFloat(Prefs.Key.LAT_DEFAULT, latF)
                            .putFloat(Prefs.Key.LON_DEFAULT, lonF)
                            .apply()
                        AlertUtils.show(this@SettingsActivity, "Guardado ✓")
                    } else {
                        AlertUtils.show(this@SettingsActivity, "Coordenadas inválidas")
                    }
                }
            }
        }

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

        val showLed = {
            ultimoTab = "led"
            marcarTab(tabLed)
            mostrarTab(contenido, "disp_led", R.layout.tab_display_led) { v ->

                val btnDynamic   = v.findViewById<TextView>(R.id.btnLedDynamic)
                val btnStatic    = v.findViewById<TextView>(R.id.btnLedStatic)
                val txtModeDesc  = v.findViewById<TextView>(R.id.txtLedModeDesc)
                val layoutStatic = v.findViewById<View>(R.id.layoutLedStaticControls)
                val viewPreview  = v.findViewById<View>(R.id.viewLedColorPreview)
                val txtHex       = v.findViewById<TextView>(R.id.txtLedColorHex)
                val seekR        = v.findViewById<SeekBar>(R.id.seekLedR)
                val seekG        = v.findViewById<SeekBar>(R.id.seekLedG)
                val seekB        = v.findViewById<SeekBar>(R.id.seekLedB)
                val txtR         = v.findViewById<TextView>(R.id.txtLedR)
                val txtG         = v.findViewById<TextView>(R.id.txtLedG)
                val txtB         = v.findViewById<TextView>(R.id.txtLedB)
                val layoutPresets = v.findViewById<LinearLayout>(R.id.layoutLedPresets)

                val modoPref  = prefs.getString(Prefs.Key.LED_MODE, Prefs.Default.LED_MODE) ?: Prefs.Default.LED_MODE
                val colorPref = prefs.getInt(Prefs.Key.LED_STATIC_COLOR, Prefs.Default.LED_STATIC_COLOR)

                fun actualizarPreview(color: Int) {
                    (viewPreview.background as? GradientDrawable)?.setColor(color)
                    txtHex.text = "#%02X%02X%02X".format(
                        Color.red(color), Color.green(color), Color.blue(color)
                    )
                }

                fun sincronizarColor(guardar: Boolean = false) {
                    val color = Color.rgb(seekR.progress, seekG.progress, seekB.progress)
                    actualizarPreview(color)
                    ThemeManager.updatePhysicalButtonsColor(this@SettingsActivity, color)
                    if (guardar) prefs.edit().putInt(Prefs.Key.LED_STATIC_COLOR, color).apply()
                }

                val seekListener = object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        when (sb?.id) {
                            R.id.seekLedR -> txtR.text = p.toString()
                            R.id.seekLedG -> txtG.text = p.toString()
                            R.id.seekLedB -> txtB.text = p.toString()
                        }
                        sincronizarColor(guardar = false)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) { sincronizarColor(guardar = true) }
                }

                seekR.setOnSeekBarChangeListener(seekListener)
                seekG.setOnSeekBarChangeListener(seekListener)
                seekB.setOnSeekBarChangeListener(seekListener)

                seekR.progress = Color.red(colorPref);   txtR.text = seekR.progress.toString()
                seekG.progress = Color.green(colorPref);  txtG.text = seekG.progress.toString()
                seekB.progress = Color.blue(colorPref);   txtB.text = seekB.progress.toString()
                actualizarPreview(colorPref)

                fun seleccionarModo(modo: String) {
                    prefs.edit().putString(Prefs.Key.LED_MODE, modo).apply()
                    val esDinamico = (modo == "dynamic")

                    btnDynamic.background = if (esDinamico) ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected) else null
                    btnDynamic.setTextColor(if (esDinamico) Color.BLACK else Color.WHITE)
                    btnStatic.background  = if (!esDinamico) ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected) else null
                    btnStatic.setTextColor(if (!esDinamico) Color.BLACK else Color.WHITE)

                    layoutStatic.visibility = if (esDinamico) View.GONE else View.VISIBLE
                    txtModeDesc.text = if (esDinamico)
                        "Color follows album art while music plays."
                    else
                        "Fixed manual color. Move the sliders to adjust."

                    if (!esDinamico) {
                        val color = Color.rgb(seekR.progress, seekG.progress, seekB.progress)
                        ThemeManager.updatePhysicalButtonsColor(this@SettingsActivity, color)
                    }
                }

                seleccionarModo(modoPref)
                btnDynamic.setOnClickListener { seleccionarModo("dynamic") }
                btnStatic.setOnClickListener  { seleccionarModo("static") }

                // Presets
                listOf(
                    0xFFFF5500.toInt(), 0xFFFFFFFF.toInt(), 0xFF2979FF.toInt(),
                    0xFF00E676.toInt(), 0xFFFF1744.toInt(), 0xFFD500F9.toInt(),
                    0xFFFFD600.toInt(), 0xFF00E5FF.toInt()
                ).forEach { color ->
                    val size   = (36 * resources.displayMetrics.density).toInt()
                    val margin = (10 * resources.displayMetrics.density).toInt()
                    val circle = View(this).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(color)
                            setStroke(2, 0x44FFFFFF)
                        }
                        layoutParams = LinearLayout.LayoutParams(size, size).apply {
                            setMargins(0, 0, margin, 0)
                        }
                        setOnClickListener {
                            seekR.progress = Color.red(color);   txtR.text = seekR.progress.toString()
                            seekG.progress = Color.green(color);  txtG.text = seekG.progress.toString()
                            seekB.progress = Color.blue(color);   txtB.text = seekB.progress.toString()
                            sincronizarColor(guardar = true)
                        }
                    }
                    layoutPresets.addView(circle)
                }
            }
        }

        tabDark.setOnClickListener   { showDarkMode() }
        tabBright.setOnClickListener { showBrightness() }
        tabUnit.setOnClickListener   { showUnit() }
        tabGps?.setOnClickListener   { showGps() }
        tabNoche?.setOnClickListener { showNoche() }
        tabLed.setOnClickListener    { showLed() }

        when (tabInicial) {
            "brightness" -> showBrightness()
            "unit"       -> showUnit()
            "gps"        -> showGps()
            "noche"      -> showNoche()
            "led"        -> showLed()
            else         -> showDarkMode()
        }
        binding.contenidoSettings.addView(vista)
    }

    private fun mostrarSeccionGeneral(tabInicial: String) {
        ultimaSeccion = "general"
        marcarSidebarActivo(binding.btnMenuGeneral)
        binding.contenidoSettings.removeAllViews()

        val vista       = layoutInflater.inflate(R.layout.section_general, binding.contenidoSettings, false)
        val contenido   = vista.findViewById<FrameLayout>(R.id.generalContenido)
        val tabAbout    = vista.findViewById<TextView>(R.id.tabAbout)
        val tabUpdate   = vista.findViewById<TextView>(R.id.tabUpdate)
        val tabExit     = vista.findViewById<TextView>(R.id.tabExit)
        val tabPermisos = vista.findViewById<TextView?>(R.id.tabPermisos)

        fun marcarTab(a: TextView) =
            listOfNotNull(tabAbout, tabUpdate, tabExit, tabPermisos).forEach {
                it.alpha = if (it == a) 1f else 0.5f
                it.paint.isFakeBoldText = (it == a)
                it.invalidate()
            }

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
                        AlertUtils.show(this, "No hay navegador disponible")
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

        val showPermisos = {
            ultimoTab = "permisos"
            marcarTab(tabPermisos!!)
            mostrarTab(contenido, "gen_permisos", R.layout.tab_general_permisos) { v ->

                fun actualizarFila(estadoView: TextView, btnView: TextView, concedido: Boolean) {
                    estadoView.setTextColor(if (concedido) Color.parseColor("#4CAF50") else Color.parseColor("#F44336"))
                    btnView.visibility = if (concedido) View.GONE else View.VISIBLE
                }

                val estadoUbi = v.findViewById<TextView>(R.id.estadoUbicacion)
                val btnUbi    = v.findViewById<TextView>(R.id.btnUbicacion)
                actualizarFila(estadoUbi, btnUbi,
                    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                            == PackageManager.PERMISSION_GRANTED)
                btnUbi.setOnClickListener {
                    requestPermissions(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION), 2001)
                }

                val estadoAud = v.findViewById<TextView>(R.id.estadoAudio)
                val btnAud    = v.findViewById<TextView>(R.id.btnAudio)
                actualizarFila(estadoAud, btnAud,
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED)
                btnAud.setOnClickListener {
                    if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2002)
                    } else {
                        AlertUtils.show(this, "Activa el micrófono manualmente en Ajustes del sistema")
                        try {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", packageName, null)
                            })
                        } catch (_: Exception) {}
                    }
                }

                val estadoNot = v.findViewById<TextView>(R.id.estadoNotificaciones)
                val btnNot    = v.findViewById<TextView>(R.id.btnNotificaciones)
                val tieneNoti = Settings.Secure.getString(
                    contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
                actualizarFila(estadoNot, btnNot, tieneNoti)
                btnNot.setOnClickListener {
                    try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
                    catch (_: Exception) {}
                }

                val estadoImg = v.findViewById<TextView>(R.id.estadoImagenes)
                val btnImg    = v.findViewById<TextView>(R.id.btnImagenes)
                val tieneImg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                } else {
                    ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                }
                actualizarFila(estadoImg, btnImg, tieneImg)
                btnImg.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES), 2003)
                    } else {
                        requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 2003)
                    }
                }

                val estadoBt = v.findViewById<TextView>(R.id.estadoBluetooth)
                val btnBt    = v.findViewById<TextView>(R.id.btnBluetooth)
                val tieneBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                } else {
                    ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
                }
                actualizarFila(estadoBt, btnBt, tieneBt)
                btnBt.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2004)
                    } else {
                        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH), 2004)
                    }
                }
            }
        }

        tabAbout.setOnClickListener    { showAbout() }
        tabUpdate.setOnClickListener   { showUpdate() }
        tabExit.setOnClickListener     { showExit() }
        tabPermisos?.setOnClickListener { showPermisos() }

        when (tabInicial) {
            "update"   -> showUpdate()
            "exit"     -> showExit()
            "permisos" -> showPermisos()
            else       -> showAbout()
        }
        binding.contenidoSettings.addView(vista)
    }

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
            listOfNotNull(tabWifi, tabCelular).forEach {
                it.alpha = if (it == a) 1f else 0.5f
                it.paint.isFakeBoldText = (it == a)
                it.invalidate()
            }

        val showWifi = {
            marcarTab(tabWifi)
            mostrarTab(contenido, "conn_wifi", R.layout.tab_connections_wifi) { v ->

                // FIX #2: Inicializar el hilo y handler de Wifi solo si se entra aquí
                if (hiloWifi == null) {
                    hiloWifi = HandlerThread("hilo-wifi").apply { start() }
                    handlerWifi = Handler(hiloWifi!!.looper)
                }

                val btnOff      = v.findViewById<TextView>(R.id.btnWifiOff)
                val btnOn       = v.findViewById<TextView>(R.id.btnWifiOn)
                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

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

                fun actualizarListaRedes() {
                    handlerWifi?.removeCallbacksAndMessages(null)
                    handlerWifi?.post {
                        try {
                            @Suppress("DEPRECATION")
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
                                        try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) {}
                                    }
                                } catch (e: Exception) { e.printStackTrace() }
                            }
                        } catch (_: SecurityException) {
                            handlerUI.post {
                                AlertUtils.show(this@SettingsActivity, "Falta permiso de ubicación para ver redes")
                            }
                        } catch (e: Exception) { e.printStackTrace() }
                    }
                }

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

                btnOff?.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        try { startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
                        catch (_: Exception) { try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) {} }
                    } else {
                        try {
                            @Suppress("DEPRECATION")
                            wifiManager.isWifiEnabled = false
                        } catch (_: Exception) {}
                        actualizarBotonVisual(false)
                    }
                }

                btnOn?.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        try { startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
                        catch (_: Exception) { try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) {} }
                    } else {
                        try {
                            @Suppress("DEPRECATION")
                            wifiManager.isWifiEnabled = true
                        } catch (_: Exception) {}
                        actualizarBotonVisual(true)
                        try {
                            @Suppress("DEPRECATION")
                            wifiManager.startScan()
                        } catch (_: Exception) {}
                    }
                }

                if (estadoInicial) {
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

        fun marcarTab(a: TextView) =
            listOf(tabGen, tabMus, tabAut, tabDrv).forEach {
                it.alpha = if (it == a) 1f else 0.5f
                it.paint.isFakeBoldText = (it == a)
                it.invalidate()
            }

        val showGen = {
            viewCache.remove("feat_gen")
            marcarTab(tabGen)
            mostrarTab(contenido, "feat_gen", R.layout.tab_feautres_general) { v ->
                val btnWOff = v.findViewById<TextView>(R.id.btnWidgetOff)
                val btnWOn  = v.findViewById<TextView>(R.id.btnWidgetOn)

                configurarToggle(btnWOff, btnWOn, Prefs.Key.SHOW_ANDROID_WIDGET, true)

                val btnRNever = v.findViewById<TextView>(R.id.btnReturnNever)
                val btnR30    = v.findViewById<TextView>(R.id.btnReturn30s)
                val btnR1m    = v.findViewById<TextView>(R.id.btnReturn1m)
                fun setR(time: String) {
                    prefs.edit().putString(Prefs.Key.AUTO_RETURN, time).apply()
                    listOf(btnRNever, btnR30, btnR1m).forEach {
                        it.background = null
                        it.setTextColor(Color.WHITE)
                    }
                    when(time) {
                        "never" -> { btnRNever.background = ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected); btnRNever.setTextColor(Color.BLACK) }
                        "30s"   -> { btnR30.background = ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected); btnR30.setTextColor(Color.BLACK) }
                        "1m"    -> { btnR1m.background = ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected); btnR1m.setTextColor(Color.BLACK) }
                    }
                }
                setR(prefs.getString(Prefs.Key.AUTO_RETURN, "never") ?: "never")
                btnRNever.setOnClickListener { setR("never") }
                btnR30.setOnClickListener    { setR("30s") }
                btnR1m.setOnClickListener    { setR("1m") }

                val txtNavApp = v.findViewById<TextView>(R.id.txtNavAppSeleccionada)
                val btnNavApp = v.findViewById<TextView>(R.id.btnSeleccionarNavApp)
                val imgNavApp = v.findViewById<ImageView>(R.id.imgNavApp)

                val txtPhoneApp = v.findViewById<TextView>(R.id.txtPhoneAppSeleccionada)
                val btnPhoneApp = v.findViewById<TextView>(R.id.btnSeleccionarPhoneApp)
                val imgPhoneApp = v.findViewById<ImageView>(R.id.imgPhoneApp)

                val txtSearchApp = v.findViewById<TextView>(R.id.txtSearchAppSeleccionada)
                val btnSearchApp = v.findViewById<TextView>(R.id.btnSeleccionarSearchApp)
                val imgSearchApp = v.findViewById<ImageView>(R.id.imgSearchApp)

                // FIX #3: Carga asíncrona para no bloquear la pantalla al entrar en General
                lifecycleScope.launch(Dispatchers.IO) {
                    // Apps Navegación
                    val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=test"))
                    val appsNavRaw = packageManager.queryIntentActivities(navIntent, 0)
                    val appsNav = appsNavRaw.map {
                        it.loadLabel(packageManager).toString() to it.activityInfo.packageName
                    }.distinctBy { it.second }

                    val navPref = prefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
                    val indiceNav = appsNav.indexOfFirst { it.second == navPref }.coerceAtLeast(0)
                    val navIcon = if (appsNav.isNotEmpty()) {
                        try { packageManager.getApplicationIcon(appsNav[indiceNav].second) } catch (_: Exception) { null }
                    } else null

                    // Apps Teléfono
                    val phoneIntent = Intent(Intent.ACTION_DIAL)
                    val appsPhoneRaw = packageManager.queryIntentActivities(phoneIntent, 0)
                    val appsPhone = appsPhoneRaw.map {
                        it.loadLabel(packageManager).toString() to it.activityInfo.packageName
                    }.distinctBy { it.second }

                    val phonePref = prefs.getString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE)
                    val indicePhone = appsPhone.indexOfFirst { it.second == phonePref }.coerceAtLeast(0)
                    val phoneIcon = if (appsPhone.isNotEmpty()) {
                        try { packageManager.getApplicationIcon(appsPhone[indicePhone].second) } catch (_: Exception) { null }
                    } else null

                    // Apps Búsqueda (navegadores + apps con ACTION_WEB_SEARCH)
                    val searchIntentBrowser = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
                    val searchIntentWeb     = Intent(Intent.ACTION_WEB_SEARCH).apply { putExtra(android.app.SearchManager.QUERY, "test") }
                    val appsSearchRaw = (
                            packageManager.queryIntentActivities(searchIntentBrowser, 0) +
                                    packageManager.queryIntentActivities(searchIntentWeb, 0)
                            )
                    val appsSearch = appsSearchRaw.map {
                        it.loadLabel(packageManager).toString() to it.activityInfo.packageName
                    }.distinctBy { it.second }.sortedBy { it.first }

                    val searchPref   = prefs.getString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
                    val indiceSearch = appsSearch.indexOfFirst { it.second == searchPref }.coerceAtLeast(0)
                    val searchIcon   = if (appsSearch.isNotEmpty()) {
                        try { packageManager.getApplicationIcon(appsSearch[indiceSearch].second) } catch (_: Exception) { null }
                    } else null

                    withContext(Dispatchers.Main) {
                        if (isFinishing || isDestroyed) return@withContext

                        txtNavApp?.text = if (appsNav.isNotEmpty()) appsNav[indiceNav].first else "No encontrada"
                        navIcon?.let { imgNavApp?.setImageDrawable(it) }

                        btnNavApp?.setOnClickListener {
                            if (appsNav.isNotEmpty()) {
                                mostrarMenuSeleccionApp("Selecciona App de Navegación", appsNav) { nombre, pkg ->
                                    txtNavApp?.text = nombre
                                    try { imgNavApp?.setImageDrawable(packageManager.getApplicationIcon(pkg)) } catch (_: Exception) {}
                                    prefs.edit().putString(Prefs.Key.PKG_NAV, pkg).apply()
                                }
                            }
                        }

                        txtPhoneApp?.text = if (appsPhone.isNotEmpty()) appsPhone[indicePhone].first else "No encontrada"
                        phoneIcon?.let { imgPhoneApp?.setImageDrawable(it) }

                        btnPhoneApp?.setOnClickListener {
                            if (appsPhone.isNotEmpty()) {
                                mostrarMenuSeleccionApp("Selecciona App de Teléfono", appsPhone) { nombre, pkg ->
                                    txtPhoneApp?.text = nombre
                                    try { imgPhoneApp?.setImageDrawable(packageManager.getApplicationIcon(pkg)) } catch (_: Exception) {}
                                    prefs.edit().putString(Prefs.Key.PKG_PHONE, pkg).apply()
                                }
                            }
                        }

                        txtSearchApp?.text = if (appsSearch.isNotEmpty()) appsSearch[indiceSearch].first else "No encontrada"
                        searchIcon?.let { imgSearchApp?.setImageDrawable(it) }

                        btnSearchApp?.setOnClickListener {
                            if (appsSearch.isNotEmpty()) {
                                mostrarMenuSeleccionApp("Selecciona App de Búsqueda", appsSearch) { nombre, pkg ->
                                    txtSearchApp?.text = nombre
                                    try { imgSearchApp?.setImageDrawable(packageManager.getApplicationIcon(pkg)) } catch (_: Exception) {}
                                    prefs.edit().putString(Prefs.Key.PKG_SEARCH, pkg).apply()
                                }
                            }
                        }
                    }
                }
            }
        }

        val showMus = {
            marcarTab(tabMus)
            mostrarTab(contenido, "feat_mus", R.layout.tab_features_music) { v ->

                // ── Auto resume ───────────────────────────────────────────────
                val btnResOff = v.findViewById<TextView>(R.id.btnResumeOff)
                val btnResOn  = v.findViewById<TextView>(R.id.btnResumeOn)
                configurarToggle(btnResOff, btnResOn, Prefs.Key.AUTO_RESUME, false)

                // ── Music widget ──────────────────────────────────────────────
                val btnWidOff = v.findViewById<TextView>(R.id.btnMusicWidgetOff)
                val btnWidOn  = v.findViewById<TextView>(R.id.btnMusicWidgetOn)
                configurarToggle(btnWidOff, btnWidOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)

                // ── Wave visualizer — selector de tres modos ──────────────────
                val btnWaveOff  = v.findViewById<TextView>(R.id.btnWaveOff)
                val btnWaveSim  = v.findViewById<TextView>(R.id.btnWaveSimulated)
                val btnWaveReac = v.findViewById<TextView>(R.id.btnWaveReactive)
                val txtDesc     = v.findViewById<TextView>(R.id.txtWaveModeDesc)
                val btnInfo     = v.findViewById<TextView>(R.id.btnWaveInfo)

                val bgSeleccionado by lazy {
                    ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected)
                }

                // ── Nombre real del procesador del dispositivo ────────────────
                // Build.HARDWARE devuelve el identificador del SoC (ej: "mt8257", "ac8257_demo").
                // Build.SUPPORTED_ABIS[0] añade la arquitectura (ej: "arm64-v8a", "armeabi-v7a").
                // Combinados dan una descripción útil sin hardcodear nada.
                val cpuInfo = run {
                    val hardware = Build.HARDWARE
                        .replace("_demo", "")
                        .replace("_", " ")
                        .uppercase()
                    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "ARM"
                    val arch = when {
                        abi.contains("arm64")   -> "ARM64 (64 bits)"
                        abi.contains("armeabi") -> "ARM (32 bits)"
                        abi.contains("x86_64")  -> "x86-64"
                        abi.contains("x86")     -> "x86"
                        else                    -> abi
                    }
                    "$hardware · $arch"
                }

                fun actualizarBotonesWave(modo: String) {
                    listOf(btnWaveOff, btnWaveSim, btnWaveReac).forEach {
                        it.background = null
                        it.setTextColor(Color.WHITE)
                    }
                    val activo = when (modo) {
                        "reactive"  -> btnWaveReac
                        "simulated" -> btnWaveSim
                        else        -> btnWaveOff
                    }
                    activo.background = bgSeleccionado
                    activo.setTextColor(Color.BLACK)

                    txtDesc.text = when (modo) {
                        "simulated" -> "Ondas animadas con un patrón suave. No se necesitan permisos extra."
                        "reactive"  -> "⚡ Las ondas reaccionan al audio que se está reproduciendo. Requiere permiso de micrófono."
                        else        -> "Visualizador de ondas desactivado."
                    }

                    // El botón ⓘ solo aparece cuando el modo es Reactive:
                    // en ese estado es la única forma que tiene el usuario de
                    // volver a leer la información sobre el permiso.
                    btnInfo.visibility = if (modo == "reactive") View.VISIBLE else View.GONE
                }

                // onConfirmar es null cuando el popup es solo informativo
                // (usuario ya está en modo reactive y pulsa ⓘ).
                fun mostrarPopupReactive(onConfirmar: (() -> Unit)?) {
                    val builder = AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("⚡ Modo Reactivo")
                        .setMessage(
                            "En Modo Reactivo, el visualizador lee la salida de audio del " +
                                    "dispositivo en tiempo real para que las barras reaccionen a la música.\n\n" +
                                    "Para ello, Android requiere el permiso RECORD_AUDIO. " +
                                    "Este permiso NO graba tu voz ni el micrófono — " +
                                    "solo lee el audio que ya se está reproduciendo por los altavoces.\n\n" +
                                    "⚠️  Nota de rendimiento:\n" +
                                    "Este dispositivo usa un procesador $cpuInfo. El Modo Reactivo añade " +
                                    "una pequeña tarea de captura de audio en segundo plano. En la mayoría " +
                                    "de apps de música funciona sin problemas, pero si notas alguna " +
                                    "ralentización puedes volver a Simulado o Desactivado en cualquier " +
                                    "momento sin necesidad de reiniciar."
                        )

                    if (onConfirmar != null) {
                        builder
                            .setPositiveButton("Entendido, activar") { _, _ -> onConfirmar() }
                            .setNegativeButton("Cancelar", null)
                    } else {
                        builder.setPositiveButton("Cerrar", null)
                    }

                    builder.create()
                        .also { dialog ->
                            dialog.window?.setBackgroundDrawable(
                                android.graphics.drawable.ColorDrawable(Color.parseColor("#CC1A1A2E"))
                            )
                        }
                        .show()
                }

                fun activarReactive() {
                    val tienePermiso = ContextCompat.checkSelfPermission(
                        this@SettingsActivity, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED

                    if (tienePermiso) {
                        prefs.edit().putString(Prefs.Key.WAVE_MODE, "reactive").apply()
                        actualizarBotonesWave("reactive")
                        viewCache.remove("feat_mus")
                    } else {
                        if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
                        } else {
                            AlertUtils.show(
                                this@SettingsActivity,
                                "Activa el permiso de Micrófono en Ajustes > Apps > LauncherRuby > Permisos"
                            )
                            try {
                                startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", packageName, null)
                                    }
                                )
                            } catch (_: Exception) {}
                        }
                    }
                }

                btnWaveOff.setOnClickListener {
                    prefs.edit().putString(Prefs.Key.WAVE_MODE, "off").apply()
                    actualizarBotonesWave("off")
                }

                btnWaveSim.setOnClickListener {
                    prefs.edit().putString(Prefs.Key.WAVE_MODE, "simulated").apply()
                    actualizarBotonesWave("simulated")
                }

                btnWaveReac.setOnClickListener {
                    val modoActual = prefs.getSafeString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)
                    if (modoActual == "reactive") return@setOnClickListener
                    mostrarPopupReactive { activarReactive() }
                }

                // ⓘ solo visible en modo reactive (ver actualizarBotonesWave).
                // Abre el popup en modo informativo: sin botón "Activar",
                // solo "Cerrar", porque el modo ya está activo.
                btnInfo.setOnClickListener {
                    mostrarPopupReactive(onConfirmar = null)
                }

                // ── Estado inicial con migración silenciosa desde RADIO_VISUALIZER ──
                val modoGuardado = run {
                    val guardado = prefs.getString(Prefs.Key.WAVE_MODE, null)
                    if (guardado != null) guardado
                    else {
                        val legacy = prefs.getBoolean(Prefs.Key.RADIO_VISUALIZER, false)
                        val inicial = if (legacy) "simulated" else "off"
                        prefs.edit().putString(Prefs.Key.WAVE_MODE, inicial).apply()
                        inicial
                    }
                }
                actualizarBotonesWave(modoGuardado)
            }
        }

        val showAut = {
            marcarTab(tabAut)
            mostrarTab(contenido, "feat_aut", R.layout.tab_features_automation) { v ->
                val switchReturn = v.findViewById<Switch>(R.id.switchReturnHome)
                switchReturn?.isChecked = prefs.getBoolean(Prefs.Key.AUTO_LAUNCH_RETURN, true)
                switchReturn?.setOnCheckedChangeListener { _, isChecked ->
                    prefs.edit().putBoolean(Prefs.Key.AUTO_LAUNCH_RETURN, isChecked).apply()
                }
            }
        }

        val showDrv = {
            marcarTab(tabDrv)
            mostrarTab(contenido, "feat_drv", R.layout.tab_feautres_driver) { v ->
                val btnDOff = v.findViewById<TextView>(R.id.btnDriverOff)
                val btnDOn  = v.findViewById<TextView>(R.id.btnDriverOn)
                configurarToggle(btnDOff, btnDOn, Prefs.Key.DRIVER_ASSIST, false)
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

    private fun mostrarSeccionReservada(nombre: String, boton: TextView) {
        marcarSidebarActivo(boton)
        binding.contenidoSettings.removeAllViews()
        val v = layoutInflater.inflate(R.layout.section_reservada, binding.contenidoSettings, false)
        v.findViewById<TextView>(R.id.txtReservadaNombre)?.text = nombre
        v.findViewById<TextView>(R.id.txtReservadaInfo)?.text   = "Próximamente: ajustes de $nombre."
        binding.contenidoSettings.addView(v)
    }

    private fun ejecutarReboot() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.reboot(null)
        } catch (e: SecurityException) {
            AlertUtils.show(this, "Sin permiso para reiniciar. Usa los ajustes del sistema.")
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
        } catch (e: Exception) {
            AlertUtils.show(this, "Error al reiniciar: ${e.message}")
        }
    }

    private fun restablecerConfig() {
        prefs.edit().clear().commit()
        listOf("foto_papa_perfil.jpg", "foto_ruben_perfil.jpg", "wallpaper_custom.jpg", "splash_custom.jpg", "dashboard_classic.jpg", "dashboard_card.jpg")
            .forEach { try { File(filesDir, it).delete() } catch (_: Exception) {} }
        viewCache.clear()
        AlertUtils.show(this, "Configuración restablecida ✓")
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

    private fun configurarToggle(btnOff: TextView, btnOn: TextView, prefKey: String, valorInicial: Boolean, onChange: ((Boolean) -> Unit)? = null) {
        // OPT: drawable cacheado una sola vez por llamada, no en cada toggle
        val bgSeleccionado by lazy { ContextCompat.getDrawable(this, R.drawable.bg_toggle_selected) }
        fun actualizar(on: Boolean) {
            prefs.edit().putBoolean(prefKey, on).apply()
            btnOff.background = if (!on) bgSeleccionado else null
            btnOff.setTextColor(if (!on) Color.BLACK else Color.WHITE)
            btnOn.background  = if (on)  bgSeleccionado else null
            btnOn.setTextColor(if (on)  Color.BLACK else Color.WHITE)
            onChange?.invoke(on)
        }
        actualizar(prefs.getBoolean(prefKey, valorInicial))
        btnOff.setOnClickListener { actualizar(false) }
        btnOn.setOnClickListener  { actualizar(true) }
    }

    private fun mostrarMenuSeleccionApp(titulo: String, apps: List<Pair<String, String>>, onSeleccion: (String, String) -> Unit) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_app_selection, null)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        dialogView.findViewById<TextView>(R.id.txtDialogTitle).text = titulo
        val animatedBg = dialogView.findViewById<com.ruben.launcherruby.views.AnimatedGradientView>(R.id.dialogAnimatedBackground)
        ThemeManager.applyTheme(prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), animatedBg)

        val rv = dialogView.findViewById<RecyclerView>(R.id.rvAppList)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            inner class VH(v: View) : RecyclerView.ViewHolder(v) {
                val icon = v.findViewById<ImageView>(R.id.imgAppIcon)
                val name = v.findViewById<TextView>(R.id.txtAppName)
            }
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                VH(layoutInflater.inflate(R.layout.item_dialog_app, parent, false))
            override fun getItemCount() = apps.size
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val (nombre, pkg) = apps[position]
                (holder as VH).name.text = nombre
                try { holder.icon.setImageDrawable(packageManager.getApplicationIcon(pkg)) } catch (_: Exception) {}
                holder.itemView.setOnClickListener {
                    onSeleccion(nombre, pkg)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    // FIX #4: Eliminada 'inner class' para evitar fuga de memoria de la Activity
    private class WifiAdapter(
        private val redes: List<android.net.wifi.ScanResult>,
        private val conectado: String,
        private val onClick: () -> Unit
    ) : RecyclerView.Adapter<WifiAdapter.VH>() {

        class VH(val v: View) : RecyclerView.ViewHolder(v) {
            val txtNombre: TextView  = v.findViewById(R.id.txtWifiNombre)
            val txtEstado: TextView  = v.findViewById(R.id.txtWifiEstado)
            val txtSenal:  TextView  = v.findViewById(R.id.txtWifiSenal)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_wifi_red, parent, false))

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

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == 1001) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                // Permiso concedido → guardar modo Reactive y refrescar el tab
                prefs.edit().putString(Prefs.Key.WAVE_MODE, "reactive").apply()
                AlertUtils.show(this, "Modo Reactivo activado ✓")
            } else {
                // Denegado → volver a Simulated para no dejar el usuario sin ondas
                prefs.edit().putString(Prefs.Key.WAVE_MODE, "simulated").apply()
                AlertUtils.show(this, "Permiso denegado. Se usará el modo Simulado.")
            }
            // Refrescar la vista para que los botones reflejen el estado real
            viewCache.remove("feat_mus")
            mostrarSeccionFeatures("music")
        }

        if (requestCode in listOf(2001, 2002, 2003, 2004)) {
            viewCache.remove("gen_permisos")
            mostrarSeccionGeneral("permisos")
        }
    }
}