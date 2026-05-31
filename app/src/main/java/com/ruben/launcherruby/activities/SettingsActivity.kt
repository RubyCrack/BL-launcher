package com.ruben.launcherruby.activities

import android.Manifest
import android.app.WallpaperManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.children
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.utils.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference

/**
 * SettingsActivity — v4.5 Efficiency Master Edition.
 *
 * FIX #6 v4.5:
 * - cargarImagenAsync(): añadido inSampleSize + RGB_565. La versión anterior
 *   decodificaba el bitmap de wallpaper a resolución completa. En una radio con
 *   pantalla de 1024×600 decodificar una imagen de 3-4000px desperdicia 15-40 MB
 *   de RAM y bloquea el IO dispatcher más tiempo del necesario en el eMMC lento.
 *   Mismo patrón que ya existe en AdminActivity.cargarFotoOptimizado().
 *
 * - aplicarWallpaper(): idem — BitmapFactory.decodeFile sin sampling.
 *   WallpaperManager.setBitmap() también puede manejar un bitmap reducido
 *   (la resolución objetivo del wallpaper no supera la pantalla física).
 */
class SettingsActivity : AppCompatActivity() {

    private var ultimaSeccion = "theme"
    private var ultimoTab     = "dashboard"

    // Caché de estados para Dirty Checking (v4.4)
    private var cacheBotonSidebarActivo: View? = null

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.io

    private val viewCache = mutableMapOf<String, WeakReference<View>>()

    private var hiloWifi: HandlerThread? = null
    private var handlerWifi: Handler? = null
    private val handlerUI = Handler(Looper.getMainLooper())

    private var wifiScanReceiver: BroadcastReceiver? = null

    // FIX B: adapter de WiFi guardado para reusar en cada scan.
    private var wifiAdapter: WifiAdapter? = null

    companion object {
        private val COLOR_INACTIVO = "#BBFFFFFF".toColorInt()
        private const val TIME_FORMAT    = "%02d:00"
        private const val STR_NOT_FOUND  = "No encontrada"

        private const val GPS_INTERVALO_MIN_S   = 2
        private const val GPS_INTERVALO_MAX_S   = 10
        private const val GPS_UBICACION_MAX_AGE = 5 * 60 * 1000L

        // FIX #6: Dimensión máxima para decode de imágenes de UI (wallpaper/splash).
        // No tiene sentido decodificar a más de la resolución de pantalla típica
        // de una radio (1024px). Reduce RAM y tiempo de IO en eMMC lento.
        private const val BITMAP_MAX_DIM = 1024
    }

    private val colorSidebarInactivo = COLOR_INACTIVO
    private val colorSidebarActivo   = Color.WHITE

    /**
     * Helper unificado para actualizar botones de selección (Segmented Controls).
     * Garantiza el contraste (Texto Negro sobre Fondo Blanco) y la opacidad.
     */
    private fun actualizarEstadoBoton(btn: TextView?, seleccionado: Boolean) {
        btn?.let {
            it.isSelected = seleccionado
            it.setTextColor(if (seleccionado) Color.BLACK else Color.WHITE)
            it.alpha = if (seleccionado) 1.0f else 0.5f
        }
    }

    // ── Activity Results ──────────────────────────────────────────────────

    private val pickWallpaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { procesarImagenSeleccionada(it, "wallpaper_custom.jpg", Prefs.Key.WALLPAPER_PATH, true) }
    }

    private val pickSplash = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { procesarImagenSeleccionada(it, "splash_custom.jpg", Prefs.Key.SPLASH_PATH, false) }
    }

    private fun procesarImagenSeleccionada(uri: Uri, nombre: String, prefKey: String, esWallpaper: Boolean) {
        lifecycleScope.launch {
            val path = FileUtils.guardarImagenLocal(this@SettingsActivity, uri, nombre)
            if (path != null) {
                prefs.edit().putString(prefKey, path).apply()
                if (esWallpaper) aplicarWallpaper(path)
                AlertUtils.show(this@SettingsActivity, "Imagen guardada ✓")
                if (esWallpaper) mostrarSeccionTheme("wallpaper") else mostrarSeccionTheme("splash")
            }
        }
    }

    /**
     * FIX #6 + FIX A: decodificación movida a IO dispatcher + inSampleSize + RGB_565.
     *
     * La versión anterior decodificaba BitmapFactory.decodeFile() sin sampling,
     * lo que podía producir un bitmap de 3-4 MP (10-15 MB) para una pantalla
     * de 1024×600. El wallpaper físico del sistema no necesita más resolución
     * que la pantalla — se usa BITMAP_MAX_DIM (1024px) como límite máximo.
     * RGB_565 reduce el consumo de memoria a la mitad respecto a ARGB_8888
     * cuando el canal alpha no es necesario (fondos opacos).
     */
    private fun aplicarWallpaper(path: String) {
        lifecycleScope.launch {
            val bmp: Bitmap? = withContext(ioDispatcher) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        BitmapFactory.decodeFile(path, this)
                        inSampleSize = maxOf(1, maxOf(outWidth, outHeight) / BITMAP_MAX_DIM)
                        inJustDecodeBounds = false
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(path, opts)
                } catch (e: Exception) {
                    android.util.Log.e("Settings", "Error decodificando wallpaper: ${e.message}")
                    null
                }
            }
            if (bmp != null && !isDestroyed) {
                try {
                    WallpaperManager.getInstance(this@SettingsActivity).setBitmap(bmp)
                } catch (e: Exception) {
                    android.util.Log.e("Settings", "Error aplicando wallpaper: ${e.message}")
                } finally {
                    bmp.recycle()
                }
            }
        }
        viewCache.remove("theme_wall")
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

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

        cuandoSeccion(seccion, tab)
    }

    private fun cuandoSeccion(seccion: String, tab: String) {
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
        limpiarHiloWifi()
        viewCache.clear()
        wifiAdapter = null
    }

    private fun limpiarHiloWifi() {
        try {
            hiloWifi?.let {
                if (it.isAlive) {
                    handlerWifi?.removeCallbacksAndMessages(null)
                    it.quitSafely()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("Settings", "Error destroy thread: ${e.message}")
        }
        hiloWifi    = null
        handlerWifi = null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    // ── Sidebar ───────────────────────────────────────────────────────────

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
        if (cacheBotonSidebarActivo == botonActivo) return
        cacheBotonSidebarActivo = botonActivo

        val botones = listOf(
            binding.btnMenuFeatures, binding.btnMenuTheme, binding.btnMenuDisplay,
            binding.btnMenuGeneral, binding.btnMenuUser, binding.btnMenuConnections
        )

        binding.sidebar.post {
            val targetY = botonActivo.y
            binding.sidebarSelectionPill.animate().cancel()

            if (binding.sidebarSelectionPill.alpha == 0f) {
                binding.sidebarSelectionPill.translationY = targetY
                binding.sidebarSelectionPill.animate().alpha(1f).setDuration(200).start()
            } else {
                binding.sidebarSelectionPill.animate()
                    .translationY(targetY)
                    .setDuration(300)
                    .setInterpolator(android.view.animation.OvershootInterpolator(0.7f))
                    .start()
            }
        }

        botones.forEach { boton ->
            val esActivo = (boton == botonActivo)
            boton.setTextColor(if (esActivo) colorSidebarActivo else colorSidebarInactivo)
            boton.alpha = if (esActivo) 1.0f else 0.6f
        }
    }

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

    // ── SECCIÓN: THEME ────────────────────────────────────────────────────

    private fun mostrarSeccionTheme(tabInicial: String) {
        ultimaSeccion = "theme"
        marcarSidebarActivo(binding.btnMenuTheme)
        binding.contenidoSettings.removeAllViews()

        val vista     = layoutInflater.inflate(R.layout.section_tabs, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.featuresContenido)
        val tabs = mapOf(
            "dashboard" to vista.findViewById<TextView>(R.id.tabDashboard),
            "wallpaper" to vista.findViewById<TextView>(R.id.tabWallpaper),
            "splash"    to vista.findViewById<TextView>(R.id.tabSplash)
        )

        fun marcarTab(key: String) = tabs.forEach { (k, v) ->
            val esActiva = (k == key)
            v.alpha = if (esActiva) 1f else 0.5f
            v.paint.isFakeBoldText = esActiva
            v.invalidate()
        }

        tabs["dashboard"]?.setOnClickListener { marcarTab("dashboard"); configurarShowDashboard(contenido) }
        tabs["wallpaper"]?.setOnClickListener { marcarTab("wallpaper"); configurarShowWallpaper(contenido) }
        tabs["splash"]?.setOnClickListener    { marcarTab("splash");    configurarShowSplash(contenido) }

        marcarTab(tabInicial)
        when (tabInicial) {
            "wallpaper" -> configurarShowWallpaper(contenido)
            "splash"    -> configurarShowSplash(contenido)
            else        -> configurarShowDashboard(contenido)
        }
        binding.contenidoSettings.addView(vista)
    }

    private fun configurarShowDashboard(contenido: FrameLayout) {
        ultimoTab = "dashboard"
        mostrarTab(contenido, "theme_dash", R.layout.tab_features_dashboard) { v ->
            configurarThemesList(v.findViewById(R.id.themeContainer))
            configurarDashboardCards(v)
            configurarModularSlots(v)
        }
    }

    private fun configurarThemesList(container: android.widget.LinearLayout) {
        val temas = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive")
        val temaActual = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

        container.removeAllViews()
        temas.forEach { tema ->
            val btn = TextView(this).apply {
                text = tema
                setTextColor(if (tema == temaActual) Color.WHITE else colorSidebarInactivo)
                textSize = 14f
                setPadding(32, 16, 32, 16)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 24, 0) }
                background = crearFondoTema(tema == temaActual)
                setOnClickListener { aplicarCambioTema(tema, container) }
            }
            container.addView(btn)
        }
    }

    private fun crearFondoTema(activo: Boolean) = GradientDrawable().apply {
        setColor(if (activo) Color.BLACK else Color.parseColor("#1AFFFFFF"))
        cornerRadius = 40f
        if (activo) setStroke(4, Color.WHITE)
    }

    private fun aplicarCambioTema(tema: String, container: android.widget.LinearLayout) {
        prefs.edit { putString(Prefs.Key.UI_THEME, tema) }
        AlertUtils.show(this, "Tema $tema aplicado")
        ThemeManager.applyTheme(tema, binding.animatedBackground)
        container.children.forEach { child ->
            if (child is TextView) {
                val esActual = child.text == tema
                child.setTextColor(if (esActual) Color.WHITE else colorSidebarInactivo)
                (child.background as? GradientDrawable)?.apply {
                    if (esActual) { setColor(Color.BLACK); setStroke(4, Color.WHITE) }
                    else { setColor("#1AFFFFFF".toColorInt()); setStroke(0, Color.TRANSPARENT) }
                }
            }
        }
    }

    private fun configurarDashboardCards(v: View) {
        val dotClassic = v.findViewById<View>(R.id.dotClassic)
        val dotCard    = v.findViewById<View>(R.id.dotCard)
        val dotPerf    = v.findViewById<View>(R.id.dotPerformance)

        cargarThumbnail(v.findViewById(R.id.imgClassicDashboardPreview), "dashboard_classic.jpg")
        cargarThumbnail(v.findViewById(R.id.imgCardDashboardPreview), "dashboard_card.jpg")
        cargarThumbnail(v.findViewById(R.id.imgPerformanceDashboardPreview), "dashboard_performance.jpg")

        fun actualizarDots(tipo: String) {
            dotClassic?.visibility = if (tipo == "classic") View.VISIBLE else View.GONE
            dotCard?.visibility    = if (tipo == "card")    View.VISIBLE else View.GONE
            dotPerf?.visibility    = if (tipo == "performance") View.VISIBLE else View.GONE
        }

        actualizarDots(prefs.getSafeString(Prefs.Key.DASHBOARD_TIPO, "classic"))

        v.findViewById<View>(R.id.cardClassicDashboard)?.setOnClickListener {
            prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "classic").apply()
            actualizarDots("classic")
        }
        v.findViewById<View>(R.id.cardCardDashboard)?.setOnClickListener {
            prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "card").apply()
            actualizarDots("card")
        }
        v.findViewById<View>(R.id.cardPerformanceDashboard)?.setOnClickListener {
            prefs.edit().putString(Prefs.Key.DASHBOARD_TIPO, "performance").apply()
            actualizarDots("performance")
        }
    }

    private fun cargarThumbnail(img: ImageView?, nombre: String) {
        val f = File(filesDir, nombre)
        if (f.exists()) img?.setImageURI(Uri.fromFile(f))
    }

    private fun configurarModularSlots(v: View) {
        val slotA = v.findViewById<android.widget.LinearLayout>(R.id.slotAContainer)
        val slotB = v.findViewById<android.widget.LinearLayout>(R.id.slotBContainer)
        val mapA = mapOf(R.id.optSlotA_siguiente to "shuffle_repeat", R.id.optSlotA_clima to "clima", R.id.optSlotA_vacio to "vacio")
        val mapB = mapOf(R.id.optSlotB_siguiente to "shuffle_repeat", R.id.optSlotB_clima to "clima", R.id.optSlotB_vacio to "vacio")

        actualizarVisualSlot(Prefs.Key.SLOT_CARD_A, slotA, mapA)
        actualizarVisualSlot(Prefs.Key.SLOT_CARD_B, slotB, mapB)

        mapA.forEach { (id, valor) -> v.findViewById<View>(id)?.setOnClickListener { guardarSlot(Prefs.Key.SLOT_CARD_A, valor, slotA, mapA) } }
        mapB.forEach { (id, valor) -> v.findViewById<View>(id)?.setOnClickListener { guardarSlot(Prefs.Key.SLOT_CARD_B, valor, slotB, mapB) } }
    }

    private fun guardarSlot(key: String, valor: String, container: android.widget.LinearLayout, map: Map<Int, String>) {
        prefs.edit { putString(key, valor) }
        actualizarVisualSlot(key, container, map)
        AlertUtils.show(this, "Slot: $valor")
    }

    private fun actualizarVisualSlot(prefKey: String, container: android.widget.LinearLayout, opcIdMap: Map<Int, String>) {
        val actual = prefs.getString(prefKey, "") ?: ""
        opcIdMap.forEach { (id, valor) ->
            val tv = container.findViewById<TextView>(id) ?: return@forEach
            val sel = valor == actual
            tv.setTextColor(if (sel) Color.WHITE else colorSidebarInactivo)
            (tv.background as? GradientDrawable)?.apply {
                if (sel) { setColor(Color.BLACK); setStroke(3, Color.WHITE) }
                else { setColor("#2A2A3A".toColorInt()); setStroke(0, Color.TRANSPARENT) }
            }
        }
    }

    private fun configurarShowWallpaper(contenido: FrameLayout) {
        ultimoTab = "wallpaper"
        mostrarTab(contenido, "theme_wall", R.layout.tab_features_wallpaper) { v ->
            val img = v.findViewById<ImageView>(R.id.imgWallpaperPreview)
            prefs.getString(Prefs.Key.WALLPAPER_PATH, null)?.let { if (File(it).exists()) cargarImagenAsync(it, img) }
            actualizarPuntosWallpaper(v)
            v.findViewById<View>(R.id.cardWallpaperDefault)?.setOnClickListener {
                prefs.edit().remove(Prefs.Key.WALLPAPER_PATH).apply()
                img?.setImageDrawable(null)
                actualizarPuntosWallpaper(v)
            }
            v.findViewById<View>(R.id.btnBrowseWallpaper)?.setOnClickListener { pickWallpaper.launch(arrayOf("image/*")) }
        }
    }

    private fun actualizarPuntosWallpaper(v: View) {
        val hasCustom = prefs.getString(Prefs.Key.WALLPAPER_PATH, null) != null
        v.findViewById<View>(R.id.dotWallpaperDefault)?.visibility = if (hasCustom) View.GONE else View.VISIBLE
        v.findViewById<View>(R.id.dotWallpaperCustom)?.visibility  = if (hasCustom) View.VISIBLE else View.GONE
    }

    private fun configurarShowSplash(contenido: FrameLayout) {
        ultimoTab = "splash"
        mostrarTab(contenido, "theme_spl", R.layout.tab_features_splash) { v ->
            val img = v.findViewById<ImageView>(R.id.imgSplashPreview)
            prefs.getString(Prefs.Key.SPLASH_PATH, null)?.let { if (File(it).exists()) cargarImagenAsync(it, img) }
            v.findViewById<View>(R.id.btnBrowseSplash).setOnClickListener { pickSplash.launch(arrayOf("image/*")) }
        }
    }

    // ── SECCIÓN: DISPLAY ──────────────────────────────────────────────────

    private fun mostrarSeccionDisplay(tabInicial: String) {
        ultimaSeccion = "display"
        marcarSidebarActivo(binding.btnMenuDisplay)
        binding.contenidoSettings.removeAllViews()

        val vista     = layoutInflater.inflate(R.layout.section_display, binding.contenidoSettings, false)
        val contenido = vista.findViewById<FrameLayout>(R.id.displayContenido)
        val tabs = mapOf(
            "darkmode"   to vista.findViewById<TextView>(R.id.tabDarkMode),
            "brightness" to vista.findViewById<TextView>(R.id.tabBrightness),
            "unit"       to vista.findViewById<TextView>(R.id.tabUnit),
            "gps"        to vista.findViewById<TextView>(R.id.tabGps),
            "noche"      to vista.findViewById<TextView>(R.id.tabNoche),
            "led"        to vista.findViewById<TextView>(R.id.tabLed)
        )

        fun marcarTab(key: String) = tabs.forEach { (k, v) ->
            v?.let {
                it.alpha = if (k == key) 1f else 0.5f
                it.paint.isFakeBoldText = k == key
                it.invalidate()
            }
        }
        tabs.forEach { (key, view) -> view?.setOnClickListener { marcarTab(key); configurarTabDisplay(key, contenido) } }

        marcarTab(tabInicial)
        configurarTabDisplay(tabInicial, contenido)
        binding.contenidoSettings.addView(vista)
    }

    private fun configurarTabDisplay(key: String, contenido: FrameLayout) {
        ultimoTab = key
        when (key) {
            "brightness" -> configurarShowBrightness(contenido)
            "unit"       -> configurarShowUnit(contenido)
            "gps"        -> configurarShowGps(contenido)
            "noche"      -> configurarShowNoche(contenido)
            "led"        -> configurarShowLed(contenido)
            else         -> configurarShowDarkMode(contenido)
        }
    }

    private fun configurarShowDarkMode(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_dark", R.layout.tab_display_darkmode) { v ->
            setupDarkModeButtons(v)
            setupScreenOnButtons(v)
        }
    }

    private fun setupDarkModeButtons(v: View) {
        val btns = mapOf(
            "light" to v.findViewById<TextView>(R.id.btnLight),
            "dark"  to v.findViewById<TextView>(R.id.btnDark),
            "auto"  to v.findViewById<TextView>(R.id.btnAuto)
        )
        fun sel(m: String) {
            prefs.edit { putString(Prefs.Key.MODO_OSCURO, m) }
            btns.forEach { (k, b) -> actualizarEstadoBoton(b, k == m) }
        }
        sel(prefs.getString(Prefs.Key.MODO_OSCURO, "dark") ?: "dark")
        btns.forEach { (k, b) -> b?.setOnClickListener { sel(k) } }
    }

    private fun setupScreenOnButtons(v: View) {
        val btnOff = v.findViewById<TextView>(R.id.btnScreenOff)
        val btnOn  = v.findViewById<TextView>(R.id.btnScreenOn)
        fun selP(on: Boolean) {
            prefs.edit { putBoolean(Prefs.Key.PANTALLA_ON, on) }
            actualizarEstadoBoton(btnOff, !on)
            actualizarEstadoBoton(btnOn, on)
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        selP(prefs.getBoolean(Prefs.Key.PANTALLA_ON, true))
        btnOff.setOnClickListener { selP(false) }
        btnOn.setOnClickListener  { selP(true) }
    }

    private fun configurarShowBrightness(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_bright", R.layout.tab_display_brightness) { v ->
            val btnM  = v.findViewById<TextView>(R.id.btnBrilloManual)
            val btnA  = v.findViewById<TextView>(R.id.btnBrilloAuto)
            val lSeek = v.findViewById<View>(R.id.layoutSeekBrillo)
            val seek  = v.findViewById<SeekBar>(R.id.seekBrillo)
            val txt   = v.findViewById<TextView>(R.id.txtBrilloValor)

            fun selB(manual: Boolean) {
                prefs.edit { putString(Prefs.Key.BRILLO_MODO, if (manual) "manual" else "auto") }
                actualizarEstadoBoton(btnM, manual)
                actualizarEstadoBoton(btnA, !manual)
                lSeek.visibility = if (manual) View.VISIBLE else View.GONE
                if (!manual) window.attributes = window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }

            val bA = prefs.getInt(Prefs.Key.BRILLO_VALOR, 70)
            seek.progress = (bA - 10).coerceAtLeast(0)
            txt.text = "$bA%"

            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) {
                    val v2 = (p + 10).coerceIn(10, 100)
                    txt.text = "$v2%"
                    aplicarBrillo(v2 / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    prefs.edit { putInt(Prefs.Key.BRILLO_VALOR, (sb?.progress ?: 60) + 10) }
                }
            })

            selB(prefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual")
            btnM.setOnClickListener { selB(true) }
            btnA.setOnClickListener { selB(false) }
        }
    }

    private fun configurarShowUnit(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_unit", R.layout.tab_display_unit) { v ->
            configurarBotonPar(v, R.id.btn12h, R.id.btn24h, Prefs.Key.FORMATO_HORA, "12", "24")
            configurarBotonPar(v, R.id.btnKm, R.id.btnMile, Prefs.Key.UNIDAD_VEL, "km", "mi")
            configurarBotonPar(v, R.id.btnCelsius, R.id.btnFahrenheit, Prefs.Key.UNIDAD_TEMP, "C", "F")
        }
    }

    private fun configurarBotonPar(v: View, id1: Int, id2: Int, key: String, v1: String, v2: String) {
        val b1 = v.findViewById<TextView>(id1)
        val b2 = v.findViewById<TextView>(id2)
        fun sel(s: String) {
            prefs.edit { putString(key, s) }
            actualizarEstadoBoton(b1, s == v1)
            actualizarEstadoBoton(b2, s == v2)
        }
        sel(prefs.getString(key, v1) ?: v1)
        b1.setOnClickListener { sel(v1) }
        b2.setOnClickListener { sel(v2) }
    }

    private fun configurarShowGps(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_gps", R.layout.tab_display_gps) { v ->
            setupGpsSwitches(v)
            setupMapStyleSelector(v)
            setupGpsIntervalSeek(v)
            setupGpsCoordinatesEditor(v)
        }
    }

    private fun setupMapStyleSelector(v: View) {
        val btnAuto  = v.findViewById<TextView>(R.id.btnMapStyleAuto)
        val btnLight = v.findViewById<TextView>(R.id.btnMapStyleLight)
        val btnDark  = v.findViewById<TextView>(R.id.btnMapStyleDark)

        val btns = mapOf("auto" to btnAuto, "light" to btnLight, "dark" to btnDark)

        fun upd(m: String) {
            prefs.edit { putString(Prefs.Key.MAP_STYLE_MODE, m) }
            btns.forEach { (key, btn) -> actualizarEstadoBoton(btn, key == m) }
            MapManager.getInstancia()?.setPreferenciaEstilo(m)
        }

        upd(prefs.getSafeString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE))
        btnAuto?.setOnClickListener  { upd("auto") }
        btnLight?.setOnClickListener { upd("light") }
        btnDark?.setOnClickListener  { upd("dark") }
    }

    private fun setupGpsSwitches(v: View) {
        val switchMaster = v.findViewById<Switch>(R.id.switchGpsMaster)
        val switchVel    = v.findViewById<Switch>(R.id.switchVelocimetro)
        val switchRadar  = v.findViewById<Switch>(R.id.switchRadares)

        val idsTarjetasDependientes = intArrayOf(
            R.id.tarjetaVelocimetro, R.id.tarjetaIntervalo,
            R.id.tarjetaCoordenadas, R.id.tarjetaModoMapa, R.id.tarjetaRadares
        )

        fun aplicarEstadoMaster(activo: Boolean) {
            val alpha = if (activo) 1f else 0.4f
            idsTarjetasDependientes.forEach { id ->
                v.findViewById<View>(id)?.let { tarjeta ->
                    tarjeta.isEnabled = activo
                    tarjeta.alpha     = alpha
                    (tarjeta as? ViewGroup)?.let { vg ->
                        for (i in 0 until vg.childCount) vg.getChildAt(i).isEnabled = activo
                    }
                }
            }
            v.findViewById<View>(R.id.tarjetaModoMapa)?.let { t ->
                t.isEnabled = activo
                t.alpha = alpha
                (t as? ViewGroup)?.let { vg ->
                    for (i in 0 until vg.childCount) vg.getChildAt(i).isEnabled = activo
                }
            }
        }

        switchMaster.isChecked = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        aplicarEstadoMaster(switchMaster.isChecked)
        switchMaster.setOnCheckedChangeListener { _, activo ->
            prefs.edit { putBoolean(Prefs.Key.GPS_ACTIVADO, activo) }
            aplicarEstadoMaster(activo)
        }

        switchVel.isChecked = prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        switchVel.setOnCheckedChangeListener { _, activo ->
            prefs.edit { putBoolean(Prefs.Key.VELOCIMETRO_ON, activo) }
        }

        switchRadar.isChecked = prefs.getBoolean(Prefs.Key.RADAR_ON, true)
        switchRadar.setOnCheckedChangeListener { _, activo ->
            prefs.edit { putBoolean(Prefs.Key.RADAR_ON, activo) }
            MapManager.getInstancia()?.setRadaresActivos(activo)
        }
    }

    private fun setupGpsIntervalSeek(v: View) {
        val seek = v.findViewById<SeekBar>(R.id.seekGpsIntervalo)
        val txt  = v.findViewById<TextView>(R.id.txtGpsIntervaloValor)

        val msGuardado  = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
        val segundos    = (msGuardado / 1000L).toInt().coerceIn(GPS_INTERVALO_MIN_S, GPS_INTERVALO_MAX_S)
        val pasoInicial = segundos - GPS_INTERVALO_MIN_S

        seek.max      = GPS_INTERVALO_MAX_S - GPS_INTERVALO_MIN_S
        seek.progress = pasoInicial
        txt.text      = "${segundos}s"

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                txt.text = "${p + GPS_INTERVALO_MIN_S}s"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val seg = ((sb?.progress ?: pasoInicial) + GPS_INTERVALO_MIN_S)
                    .coerceIn(GPS_INTERVALO_MIN_S, GPS_INTERVALO_MAX_S)
                prefs.edit { putLong(Prefs.Key.GPS_INTERVALO_MS, seg * 1000L) }
            }
        })
    }

    private fun setupGpsCoordinatesEditor(v: View) {
        val etLat = v.findViewById<EditText>(R.id.etLatDefault)
        val etLon = v.findViewById<EditText>(R.id.etLonDefault)

        val latStr = prefs.getString(Prefs.Key.LAT_DEFAULT_STR, null)
            ?: prefs.getSafeFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT).toDouble().toString()

        val lonStr = prefs.getString(Prefs.Key.LON_DEFAULT_STR, null)
            ?: prefs.getSafeFloat(Prefs.Key.LON_DEFAULT, Prefs.Default.LON_DEFAULT).toDouble().toString()

        etLat.setText(latStr)
        etLon.setText(lonStr)

        v.findViewById<View>(R.id.btnObtenerActuales).setOnClickListener { obtenerUbiActual(etLat, etLon) }
        v.findViewById<View>(R.id.btnGuardarCoordenadas).setOnClickListener { guardarCoords(etLat, etLon) }
    }

    private fun obtenerUbiActual(etLat: EditText, etLon: EditText) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            AlertUtils.show(this, "Permiso de ubicación no concedido")
            return
        }

        val lm = getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager

        try {
            @Suppress("MissingPermission")
            val loc = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)

            if (loc == null) {
                AlertUtils.show(this, "Sin ubicación disponible. Activa el GPS y conduce un momento.")
                return
            }

            val edadMs = System.currentTimeMillis() - loc.time
            if (edadMs > GPS_UBICACION_MAX_AGE) {
                val minutosAtras = (edadMs / 60_000L).toInt()
                AlertUtils.show(this, "Ubicación de hace ${minutosAtras}min — puede ser inexacta")
            } else {
                AlertUtils.show(this, "Actualizado ✓")
            }

            etLat.setText(loc.latitude.toString())
            etLon.setText(loc.longitude.toString())

        } catch (e: SecurityException) {
            android.util.Log.e("Settings", "GPS permiso denegado en tiempo de ejecución: ${e.message}")
            AlertUtils.show(this, "Sin acceso al GPS")
        }
    }

    private fun guardarCoords(etLat: EditText, etLon: EditText) {
        val lat = etLat.text.toString().toDoubleOrNull()
        val lon = etLon.text.toString().toDoubleOrNull()

        when {
            lat == null || lon == null ->
                AlertUtils.show(this, "Formato incorrecto. Usa números decimales (ej: 40.416)")
            lat !in -90.0..90.0 ->
                AlertUtils.show(this, "Latitud inválida. Debe estar entre -90 y 90")
            lon !in -180.0..180.0 ->
                AlertUtils.show(this, "Longitud inválida. Debe estar entre -180 y 180")
            else -> {
                prefs.edit {
                    putString(Prefs.Key.LAT_DEFAULT_STR, lat.toString())
                    putString(Prefs.Key.LON_DEFAULT_STR, lon.toString())
                }
                AlertUtils.show(this, "Guardado ✓")
            }
        }
    }

    private fun configurarShowNoche(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_noche", R.layout.tab_display_noche) { v ->
            val lH   = v.findViewById<View>(R.id.layoutHorasNoche)
            val sI   = v.findViewById<SeekBar>(R.id.seekNocheInicio)
            val sF   = v.findViewById<SeekBar>(R.id.seekNocheFin)
            val tI   = v.findViewById<TextView>(R.id.txtNocheInicioValor)
            val tF   = v.findViewById<TextView>(R.id.txtNocheFinValor)
            val btns = mapOf(
                "auto" to v.findViewById<TextView>(R.id.btnNocheAuto),
                "on"   to v.findViewById<TextView>(R.id.btnNocheOn),
                "off"  to v.findViewById<TextView>(R.id.btnNocheOff)
            )

            fun sel(m: String) {
                prefs.edit { putString(Prefs.Key.MODO_NOCHE, m) }
                btns.forEach { (k, b) -> actualizarEstadoBoton(b, k == m) }
                lH.visibility = if (m == "auto") View.VISIBLE else View.GONE
            }

            val hI = prefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21)
            val hF = prefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7)
            sI.progress = hI; tI.text = TIME_FORMAT.format(hI)
            sF.progress = hF; tF.text = TIME_FORMAT.format(hF)
            sI.setOnSeekBarChangeListener(crearSeekBarListener(tI, Prefs.Key.NOCHE_HORA_INI))
            sF.setOnSeekBarChangeListener(crearSeekBarListener(tF, Prefs.Key.NOCHE_HORA_FIN))
            sel(prefs.getString(Prefs.Key.MODO_NOCHE, "auto") ?: "auto")
            btns.forEach { (k, b) -> b?.setOnClickListener { sel(k) } }
        }
    }

    private fun crearSeekBarListener(txt: TextView, key: String) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { txt.text = TIME_FORMAT.format(p) }
        override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
        override fun onStopTrackingTouch(sb: SeekBar?) { prefs.edit { putInt(key, sb?.progress ?: 0) } }
    }

    private fun configurarShowLed(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_led", R.layout.tab_display_led) { v ->
            setupLedMode(v)
            setupLedColorControls(v)
        }
    }

    private fun setupLedMode(v: View) {
        val bD = v.findViewById<TextView>(R.id.btnLedDynamic)
        val bS = v.findViewById<TextView>(R.id.btnLedStatic)
        val lS = v.findViewById<View>(R.id.layoutLedStaticControls)
        fun sel(m: String) {
            prefs.edit { putString(Prefs.Key.LED_MODE, m) }
            val d = m == "dynamic"
            actualizarEstadoBoton(bD, d)
            actualizarEstadoBoton(bS, !d)
            lS.visibility = if (d) View.GONE else View.VISIBLE
        }
        sel(prefs.getString(Prefs.Key.LED_MODE, "dynamic") ?: "dynamic")
        bD.setOnClickListener { sel("dynamic") }
        bS.setOnClickListener { sel("static") }
    }

    private fun setupLedColorControls(v: View) {
        val sR = v.findViewById<SeekBar>(R.id.seekLedR)
        val sG = v.findViewById<SeekBar>(R.id.seekLedG)
        val sB = v.findViewById<SeekBar>(R.id.seekLedB)
        val tH = v.findViewById<TextView>(R.id.txtLedColorHex)
        val vP = v.findViewById<View>(R.id.viewLedColorPreview)

        fun actualizarPreview() {
            val c = Color.rgb(sR.progress, sG.progress, sB.progress)
            (vP.background as? GradientDrawable)?.setColor(c)
            tH.text = "#%02X%02X%02X".format(Color.red(c), Color.green(c), Color.blue(c))
        }

        fun guardarYEnviar() {
            val c = Color.rgb(sR.progress, sG.progress, sB.progress)
            prefs.edit { putInt(Prefs.Key.LED_STATIC_COLOR, c) }
            ThemeManager.updatePhysicalButtonsColor(this, c)
        }

        val listen = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) actualizarPreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
            override fun onStopTrackingTouch(sb: SeekBar?) { guardarYEnviar() }
        }
        listOf(sR, sG, sB).forEach { it.setOnSeekBarChangeListener(listen) }

        val cP = prefs.getInt(Prefs.Key.LED_STATIC_COLOR, Color.RED)
        sR.progress = Color.red(cP)
        sG.progress = Color.green(cP)
        sB.progress = Color.blue(cP)
        actualizarPreview()

        configurarPresetsLed(v.findViewById(R.id.layoutLedPresets), sR, sG, sB) { guardarYEnviar() }
    }

    private fun configurarPresetsLed(l: android.widget.LinearLayout, sR: SeekBar, sG: SeekBar, sB: SeekBar, onSync: () -> Unit) {
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.WHITE).forEach { c ->
            val v = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
                layoutParams = android.widget.LinearLayout.LayoutParams(40, 40).apply { setMargins(8, 8, 8, 8) }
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

    // ── SECCIÓN: GENERAL ──────────────────────────────────────────────────

    private fun mostrarSeccionGeneral(tabInicial: String) {
        ultimaSeccion = "general"
        marcarSidebarActivo(binding.btnMenuGeneral)
        binding.contenidoSettings.removeAllViews()

        val v = layoutInflater.inflate(R.layout.section_general, binding.contenidoSettings, false)
        val c = v.findViewById<FrameLayout>(R.id.generalContenido)
        val tabs = mapOf(
            "about"    to v.findViewById<TextView>(R.id.tabAbout),
            "update"   to v.findViewById<TextView>(R.id.tabUpdate),
            "exit"     to v.findViewById<TextView>(R.id.tabExit),
            "permisos" to v.findViewById<TextView>(R.id.tabPermisos)
        )

        fun marcar(key: String) = tabs.forEach { (k, view) ->
            view?.let {
                it.alpha = if (k == key) 1f else 0.5f
                it.paint.isFakeBoldText = k == key
                it.invalidate()
            }
        }

        tabs.forEach { (k, view) -> view?.setOnClickListener { marcar(k); configurarTabGeneral(k, c) } }
        marcar(tabInicial)
        configurarTabGeneral(tabInicial, c)
        binding.contenidoSettings.addView(v)
    }

    private fun configurarTabGeneral(key: String, c: FrameLayout) {
        ultimoTab = key
        when (key) {
            "update"   -> configurarShowUpdate(c)
            "exit"     -> configurarShowExit(c)
            "permisos" -> configurarShowPermisos(c)
            else       -> configurarShowAbout(c)
        }
    }

    private fun configurarShowAbout(c: FrameLayout) {
        mostrarTab(c, "gen_about", R.layout.tab_general_about) { v ->
            v.findViewById<TextView>(R.id.rowDeviceNameValue).text = Build.MODEL
            v.findViewById<TextView>(R.id.rowAndroidValue).text    = "Android ${Build.VERSION.RELEASE}"
            v.findViewById<TextView>(R.id.rowSoftwareValue).text   = obtenerVersion()
        }
    }

    private fun obtenerVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" }
        catch (e: Exception) { "1.0" }

    private fun configurarShowUpdate(c: FrameLayout) {
        mostrarTab(c, "gen_update", R.layout.tab_general_update) { v ->
            v.findViewById<TextView>(R.id.txtVersionInstalada).text = "V: ${obtenerVersion()}"
            v.findViewById<View>(R.id.btnCheckUpdate).setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RubyCrack/BL-launcher/releases")))
                } catch (e: Exception) {
                    android.util.Log.e("Settings", "Update fail: ${e.message}")
                }
            }
        }
    }

    private fun configurarShowExit(c: FrameLayout) {
        mostrarTab(c, "gen_exit", R.layout.tab_general_exit) { v ->
            v.findViewById<View>(R.id.btnExit).setOnClickListener   { finishAffinity() }
            v.findViewById<View>(R.id.btnReboot).setOnClickListener  { ejecutarReboot() }
            v.findViewById<View>(R.id.btnReset).setOnClickListener   { restablecerConfig() }
        }
    }

    private fun configurarShowPermisos(c: FrameLayout) {
        mostrarTab(c, "gen_permisos", R.layout.tab_general_permisos) { v ->
            configurarFilaPermiso(v, R.id.estadoUbicacion, R.id.btnUbicacion, Manifest.permission.ACCESS_FINE_LOCATION, 2001)
            configurarFilaPermiso(v, R.id.estadoAudio,     R.id.btnAudio,     Manifest.permission.RECORD_AUDIO,         2002)
        }
    }

    private fun configurarFilaPermiso(v: View, stId: Int, btnId: Int, p: String, rc: Int) {
        val st  = v.findViewById<TextView>(stId)
        val btn = v.findViewById<View>(btnId)
        val ok  = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        st.setTextColor(if (ok) Color.GREEN else Color.RED)
        btn.visibility = if (ok) View.GONE else View.VISIBLE
        btn.setOnClickListener { requestPermissions(arrayOf(p), rc) }
    }

    // ── SECCIÓN: CONNECTIONS ──────────────────────────────────────────────

    private fun mostrarSeccionConnections() {
        ultimaSeccion = "connections"
        marcarSidebarActivo(binding.btnMenuConnections)
        binding.contenidoSettings.removeAllViews()

        val v    = layoutInflater.inflate(R.layout.section_connections, binding.contenidoSettings, false)
        val c    = v.findViewById<FrameLayout>(R.id.connectionsContenido)
        val tabW = v.findViewById<TextView>(R.id.tabWifi)
        val tabC = v.findViewById<TextView>(R.id.tabCelular)

        fun marcar(k: String) {
            tabW.alpha = if (k == "wifi") 1f else 0.5f
            tabC.alpha = if (k == "cell") 1f else 0.5f
            if (k == "wifi") configurarShowWifi(c) else configurarShowCelular(c)
        }

        tabW.setOnClickListener { marcar("wifi") }
        tabC.setOnClickListener { marcar("cell") }
        marcar("wifi")
        binding.contenidoSettings.addView(v)
    }

    @Suppress("DEPRECATION")
    private fun configurarShowWifi(c: FrameLayout) {
        mostrarTab(c, "conn_wifi", R.layout.tab_connections_wifi) { v ->
            if (hiloWifi == null) {
                hiloWifi    = HandlerThread("wifi-th").apply { start() }
                handlerWifi = Handler(hiloWifi!!.looper)
            }

            val wm  = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val rv  = v.findViewById<RecyclerView>(R.id.listaRedes)
            val sin = v.findViewById<View>(R.id.txtSinRedes)
            rv.layoutManager = LinearLayoutManager(this)

            val bOn  = v.findViewById<TextView>(R.id.btnWifiOn)
            val bOff = v.findViewById<TextView>(R.id.btnWifiOff)

            fun upd(on: Boolean) {
                actualizarEstadoBoton(bOn, on)
                actualizarEstadoBoton(bOff, !on)
            }

            upd(wm.isWifiEnabled)
            bOn.setOnClickListener  { wm.isWifiEnabled = true;  upd(true);  wm.startScan() }
            bOff.setOnClickListener { wm.isWifiEnabled = false; upd(false) }

            desregistrarWifiReceiver()
            wifiScanReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, i: Intent?) {
                    if (i?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) == true) {
                        actualizarRedes(wm, rv, sin)
                    }
                }
            }
            ContextCompat.registerReceiver(
                this, wifiScanReceiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )

            if (wm.isWifiEnabled) { actualizarRedes(wm, rv, sin); wm.startScan() }
        }
    }

    @Suppress("DEPRECATION")
    private fun actualizarRedes(wm: WifiManager, rv: RecyclerView, sin: View) {
        handlerWifi?.post {
            val redes = try { wm.scanResults?.toList() ?: emptyList() } catch (e: SecurityException) { emptyList() }
            val conn  = wm.connectionInfo?.ssid?.replace("\"", "") ?: ""

            handlerUI.post {
                if (isDestroyed) return@post
                if (redes.isEmpty()) {
                    rv.visibility  = View.GONE
                    sin.visibility = View.VISIBLE
                    return@post
                }
                rv.visibility  = View.VISIBLE
                sin.visibility = View.GONE

                val adapter = wifiAdapter
                if (adapter == null || rv.adapter !== adapter) {
                    wifiAdapter = WifiAdapter(redes.toMutableList(), conn) {
                        startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                    }
                    rv.adapter = wifiAdapter
                } else {
                    adapter.actualizar(redes, conn)
                }
            }
        }
    }

    private fun configurarShowCelular(c: FrameLayout) {
        mostrarTab(c, "conn_cell", R.layout.section_reservada) { v ->
            v.findViewById<TextView>(R.id.txtReservadaNombre).text = "Cellular"
            v.findViewById<TextView>(R.id.txtReservadaInfo).text   = "No SIM support."
        }
    }

    private fun desregistrarWifiReceiver() {
        wifiScanReceiver?.let {
            try { unregisterReceiver(it) } catch (e: Exception) {
                android.util.Log.e("Settings", "Receiver fail: ${e.message}")
            }
        }
        wifiScanReceiver = null
    }

    // ── SECCIÓN: FEATURES ─────────────────────────────────────────────────

    private fun mostrarSeccionFeatures(tabInicial: String) {
        ultimaSeccion = "features"
        marcarSidebarActivo(binding.btnMenuFeatures)
        binding.contenidoSettings.removeAllViews()

        val v = layoutInflater.inflate(R.layout.section_features_real, binding.contenidoSettings, false)
        val c = v.findViewById<FrameLayout>(R.id.featuresRealContenido)
        val tabs = mapOf(
            "gen" to v.findViewById<TextView>(R.id.tabFeatGeneral),
            "mus" to v.findViewById<TextView>(R.id.tabFeatMusic),
            "aut" to v.findViewById<TextView>(R.id.tabFeatAutomation),
            "drv" to v.findViewById<TextView>(R.id.tabFeatDriver)
        )

        fun marcar(k: String) {
            tabs.forEach { (key, view) ->
                view?.let {
                    it.alpha = if (key == k) 1f else 0.5f
                    it.paint.isFakeBoldText = key == k
                    it.invalidate()
                }
            }
            configurarTabFeatures(k, c)
        }

        tabs.forEach { (k, view) -> view?.setOnClickListener { marcar(k) } }
        marcar(tabInicial.take(3))
        binding.contenidoSettings.addView(v)
    }

    private fun configurarTabFeatures(k: String, c: FrameLayout) {
        ultimoTab = k
        when (k) {
            "mus" -> configurarShowMusic(c)
            "aut" -> configurarShowAutomation(c)
            "drv" -> configurarShowDriver(c)
            else  -> configurarShowFeaturesGen(c)
        }
    }

    private fun configurarShowFeaturesGen(c: FrameLayout) {
        mostrarTab(c, "feat_gen", R.layout.tab_feautres_general) { v ->
            configurarToggle(v.findViewById(R.id.btnWidgetOff), v.findViewById(R.id.btnWidgetOn), Prefs.Key.SHOW_ANDROID_WIDGET, true)

            val btnNever = v.findViewById<TextView>(R.id.btnReturnNever)
            val btn30s   = v.findViewById<TextView>(R.id.btnReturn30s)
            val btn1m    = v.findViewById<TextView>(R.id.btnReturn1m)

            fun updReturn(m: String) {
                actualizarEstadoBoton(btnNever, m == "never")
                actualizarEstadoBoton(btn30s,   m == "30s")
                actualizarEstadoBoton(btn1m,    m == "1m")
            }

            btnNever.setOnClickListener { prefs.edit().putString(Prefs.Key.AUTO_LAUNCH_RETURN, "never").apply(); updReturn("never") }
            btn30s.setOnClickListener   { prefs.edit().putString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s").apply();   updReturn("30s") }
            btn1m.setOnClickListener    { prefs.edit().putString(Prefs.Key.AUTO_LAUNCH_RETURN, "1m").apply();    updReturn("1m") }

            val valorActual = prefs.getSafeString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            updReturn(valorActual)
            lanzarCargaApps(v)
        }
    }

    private fun lanzarCargaApps(v: View) {
        lifecycleScope.launch {
            val apps = withContext(ioDispatcher) {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                packageManager.queryIntentActivities(intent, 0)
                    .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
                    .sortedBy { it.first.lowercase() }
                    .toList()
            }
            if (!isDestroyed) {
                configurarSelectorApp(v, R.id.txtNavAppSeleccionada,   R.id.btnSeleccionarNavApp,    R.id.imgNavApp,   Prefs.Key.PKG_NAV,   apps)
                configurarSelectorApp(v, R.id.txtPhoneAppSeleccionada, R.id.btnSeleccionarPhoneApp,  R.id.imgPhoneApp, Prefs.Key.PKG_PHONE, apps)
                configurarSelectorApp(v, R.id.txtSearchAppSeleccionada,R.id.btnSeleccionarSearchApp, R.id.imgSearchApp,Prefs.Key.PKG_SEARCH,apps)
            }
        }
    }

    private fun configurarSelectorApp(v: View, tId: Int, bId: Int, iId: Int, key: String, apps: List<Pair<String, String>>) {
        val txt = v.findViewById<TextView>(tId)
        val img = v.findViewById<ImageView>(iId)
        val pkg = prefs.getString(key, "")

        fun actualizarVista(p: String) {
            val app = apps.find { it.second == p } ?: apps.firstOrNull()
            txt?.text = app?.first ?: STR_NOT_FOUND
            app?.let {
                try {
                    img?.setImageDrawable(packageManager.getApplicationIcon(it.second))
                } catch (e: Exception) {
                    android.util.Log.e("Settings", "Icon fail: ${e.message}")
                }
            }
        }

        actualizarVista(pkg ?: "")
        v.findViewById<View>(bId)?.setOnClickListener {
            mostrarMenuSeleccionApp("App", apps) { _, p ->
                prefs.edit().putString(key, p).apply()
                actualizarVista(p)
            }
        }
    }

    private fun configurarShowMusic(c: FrameLayout) {
        mostrarTab(c, "feat_mus", R.layout.tab_features_music) { v ->
            configurarToggle(v.findViewById(R.id.btnResumeOff),      v.findViewById(R.id.btnResumeOn),      Prefs.Key.AUTO_RESUME,       false)
            configurarToggle(v.findViewById(R.id.btnMusicWidgetOff), v.findViewById(R.id.btnMusicWidgetOn), Prefs.Key.SHOW_MUSIC_WIDGET, true)
            configurarWave(v)
        }
    }

    private fun configurarWave(v: View) {
        val bOff  = v.findViewById<TextView>(R.id.btnWaveOff)
        val bSim  = v.findViewById<TextView>(R.id.btnWaveSimulated)
        val bReac = v.findViewById<TextView>(R.id.btnWaveReactive)

        fun upd(m: String) {
            actualizarEstadoBoton(bOff,  m == "off")
            actualizarEstadoBoton(bSim,  m == "simulated")
            actualizarEstadoBoton(bReac, m == "reactive")
        }

        bOff.setOnClickListener  { prefs.edit().putString(Prefs.Key.WAVE_MODE, "off").apply();       upd("off") }
        bSim.setOnClickListener  { prefs.edit().putString(Prefs.Key.WAVE_MODE, "simulated").apply(); upd("simulated") }
        bReac.setOnClickListener {
            if (prefs.getString(Prefs.Key.WAVE_MODE, "off") != "reactive") mostrarPopupReactive { activarReactive() }
        }
        upd(prefs.getString(Prefs.Key.WAVE_MODE, "off") ?: "off")
    }

    private fun activarReactive() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putString(Prefs.Key.WAVE_MODE, "reactive").apply()
            AlertUtils.show(this, "Reactive OK")
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
        }
    }

    private fun mostrarPopupReactive(on: (() -> Unit)?) {
        AlertDialog.Builder(this)
            .setTitle("Modo Reactivo")
            .setMessage("Mic access required.")
            .setPositiveButton("OK") { _, _ -> on?.invoke() }
            .show()
    }

    private fun configurarShowAutomation(contenido: FrameLayout) {
        mostrarTab(contenido, "feat_aut", R.layout.tab_features_automation) { v ->
            val swReturn  = v.findViewById<Switch>(R.id.switchReturnHome)
            val swSpeed   = v.findViewById<Switch>(R.id.switchSpeedHmi)
            val swThermal = v.findViewById<Switch>(R.id.switchThermalWatchdog)

            // 1. Auto Return
            swReturn?.let {
                val modo = try {
                    prefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s") ?: "30s"
                } catch (e: Exception) { "30s" }
                it.isChecked = modo != "never"
                it.setOnCheckedChangeListener { _, b ->
                    prefs.edit { putString(Prefs.Key.AUTO_LAUNCH_RETURN, if (b) "30s" else "never") }
                }
            }

            // 2. Speed-Adaptive HMI
            swSpeed?.let {
                it.isChecked = prefs.getBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, Prefs.Default.SPEED_ADAPTIVE_HMI)
                it.setOnCheckedChangeListener { _, b ->
                    prefs.edit { putBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, b) }
                }
            }

            // 3. Thermal Watchdog
            swThermal?.let {
                it.isChecked = prefs.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON)
                it.setOnCheckedChangeListener { _, activo ->
                    if (activo) {
                        mostrarPopupThermal {
                            prefs.edit { putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, true) }
                        }
                        it.isChecked = false
                    } else {
                        prefs.edit { putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false) }
                    }
                }
            }
        }
    }

    private fun mostrarPopupThermal(onAccept: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Guardian Térmico 🌡️")
            .setMessage("Esta función protege tu radio del calor extremo.\n\n" +
                    "• Monitorea la temperatura del procesador.\n" +
                    "• Si supera los 75°C, desactivará los efectos visuales pesados.\n" +
                    "• Mejora la vida útil de la placa y evita reinicios.\n\n" +
                    "¿Deseas activarla?")
            .setPositiveButton("ACTIVAR") { _, _ ->
                onAccept()
                mostrarSeccionFeatures("automation")
            }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

    private fun configurarShowDriver(c: FrameLayout) {
        mostrarTab(c, "feat_drv", R.layout.tab_feautres_driver) { v ->
            configurarToggle(v.findViewById(R.id.btnDriverOff), v.findViewById(R.id.btnDriverOn), Prefs.Key.DRIVER_ASSIST, false)
        }
    }

    private fun mostrarSeccionReservada(n: String, b: TextView) {
        marcarSidebarActivo(b)
        binding.contenidoSettings.removeAllViews()
        val v = layoutInflater.inflate(R.layout.section_reservada, binding.contenidoSettings, false)
        v.findViewById<TextView>(R.id.txtReservadaNombre).text = n
        binding.contenidoSettings.addView(v)
    }

    private fun ejecutarReboot() {
        try {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).reboot(null)
        } catch (e: Exception) {
            android.util.Log.e("Settings", "Reboot fail: ${e.message}")
        }
    }

    private fun restablecerConfig() {
        prefs.edit { clear() }
        viewCache.clear()
        AlertUtils.show(this, "Reset ✓")
        startActivity(Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
    }

    private fun aplicarBrillo(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v.coerceIn(0.1f, 1.0f) }
    }

    private fun aplicarBrilloGuardado() {
        if (prefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual") {
            aplicarBrillo(prefs.getInt(Prefs.Key.BRILLO_VALOR, 70) / 100f)
        }
    }

    private fun configurarToggle(bO: TextView, bI: TextView, k: String, d: Boolean) {
        fun u(on: Boolean) {
            prefs.edit().putBoolean(k, on).apply()
            actualizarEstadoBoton(bO, !on)
            actualizarEstadoBoton(bI, on)
        }
        u(prefs.getBoolean(k, d))
        bO.setOnClickListener { u(false) }
        bI.setOnClickListener { u(true) }
    }

    private fun mostrarMenuSeleccionApp(t: String, apps: List<Pair<String, String>>, onS: (String, String) -> Unit) {
        val v = layoutInflater.inflate(R.layout.dialog_app_selection, null)
        val d = AlertDialog.Builder(this).setView(v).create()
        v.findViewById<TextView>(R.id.txtDialogTitle).text = t
        val rv = v.findViewById<RecyclerView>(R.id.rvAppList)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            inner class VH(vi: View) : RecyclerView.ViewHolder(vi) {
                val n = vi.findViewById<TextView>(R.id.txtAppName)
                val i = vi.findViewById<ImageView>(R.id.imgAppIcon)
            }
            override fun onCreateViewHolder(p: ViewGroup, t: Int) =
                VH(layoutInflater.inflate(R.layout.item_dialog_app, p, false))
            override fun getItemCount() = apps.size
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
                val (n, pkg) = apps[p]
                (h as VH).n.text = n
                try { h.i.setImageDrawable(packageManager.getApplicationIcon(pkg)) }
                catch (e: Exception) { android.util.Log.e("Settings", "Icon fail: ${e.message}") }
                h.itemView.setOnClickListener { onS(n, pkg); d.dismiss() }
            }
        }
        d.show()
    }

    @Suppress("DEPRECATION")
    private class WifiAdapter(
        private val redes: MutableList<android.net.wifi.ScanResult>,
        private var ssidConectado: String,
        private val onClick: () -> Unit
    ) : RecyclerView.Adapter<WifiAdapter.VH>() {

        class VH(vi: View) : RecyclerView.ViewHolder(vi) {
            val n = vi.findViewById<TextView>(R.id.txtWifiNombre)
            val e = vi.findViewById<TextView>(R.id.txtWifiEstado)
            val i = vi.findViewById<ImageView>(R.id.imgWifiSenal)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_wifi_red, p, false))

        override fun getItemCount() = redes.size

        override fun onBindViewHolder(h: VH, p: Int) {
            val s = redes[p]
            h.n.text = s.SSID
            h.e.visibility = if (s.SSID == ssidConectado) View.VISIBLE else View.GONE

            val nivel = WifiManager.calculateSignalLevel(s.level, 5)
            val icono = when (nivel) {
                1    -> R.drawable.ic_wifi_1_bar
                2    -> R.drawable.ic_wifi_2_bar
                3    -> R.drawable.ic_wifi_3_bar
                4    -> R.drawable.ic_wifi_4_bar
                else -> R.drawable.ic_wifi
            }
            h.i.setImageResource(icono)
            h.itemView.setOnClickListener { onClick() }
        }

        fun actualizar(nuevasRedes: List<android.net.wifi.ScanResult>, nuevaSsid: String) {
            redes.clear()
            redes.addAll(nuevasRedes)
            ssidConectado = nuevaSsid
            notifyDataSetChanged()
        }
    }

    /**
     * FIX #6: cargarImagenAsync con inSampleSize + RGB_565.
     *
     * La versión anterior decodificaba sin ningún sampling ni config de color.
     * Una imagen de wallpaper/splash típica de 3-4 MP ocupa 12-16 MB en ARGB_8888.
     * Con BITMAP_MAX_DIM=1024 y RGB_565 se reduce a ~2 MB — suficiente para
     * previsualizar en una UI de settings. La diferencia visual en una pantalla
     * de radio de 1024×600 es imperceptible.
     */
    private fun cargarImagenAsync(path: String, imageView: ImageView?) {
        lifecycleScope.launch {
            val bmp = withContext(ioDispatcher) {
                runCatching {
                    val opts = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        BitmapFactory.decodeFile(path, this)
                        inSampleSize = maxOf(1, maxOf(outWidth, outHeight) / BITMAP_MAX_DIM)
                        inJustDecodeBounds = false
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(path, opts)
                }.getOrNull()
            }
            if (!isDestroyed) imageView?.setImageBitmap(bmp)
        }
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, gr: IntArray) {
        super.onRequestPermissionsResult(rc, p, gr)
        if (rc == 1001 && gr.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putString(Prefs.Key.WAVE_MODE, "reactive").apply()
            AlertUtils.show(this, "Reactive ON")
        }
    }
}