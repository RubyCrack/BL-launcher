package com.ruben.launcherruby.activities

import android.Manifest
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.children
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.adapters.AppSelectionAdapter
import com.ruben.launcherruby.adapters.WifiAdapter
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.databinding.SectionConnectionsBinding
import com.ruben.launcherruby.databinding.SectionDisplayBinding
import com.ruben.launcherruby.databinding.SectionFeaturesRealBinding
import com.ruben.launcherruby.databinding.SectionGeneralBinding
import com.ruben.launcherruby.databinding.SectionReservadaBinding
import com.ruben.launcherruby.databinding.SectionTabsBinding
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.databinding.TabDisplayBrightnessBinding
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.databinding.TabDisplayLedBinding
import com.ruben.launcherruby.databinding.TabDisplayNocheBinding
import com.ruben.launcherruby.databinding.TabDisplayUnitBinding
import com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.databinding.TabFeaturesSplashBinding
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding
import com.ruben.launcherruby.databinding.TabFeautresDriverBinding
import com.ruben.launcherruby.databinding.TabFeautresGeneralBinding
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.databinding.TabGeneralPermisosBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.utils.AlertUtils
import com.ruben.launcherruby.utils.DispatcherProvider
import com.ruben.launcherruby.utils.FileUtils
import com.ruben.launcherruby.utils.LauncherEventBus
import com.ruben.launcherruby.utils.MapManager
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.ProfilePrefsManager
import com.ruben.launcherruby.utils.ThemeManager
import com.ruben.launcherruby.utils.ocultarBarrasSistema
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
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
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
        private const val STR_NO_SELECTION = "Sin seleccionar"
        private val LIGHT_TEXT_PRIMARY = "#252936".toColorInt()
        private val LIGHT_TEXT_SECONDARY = "#626978".toColorInt()
        private val LIGHT_DIVIDER = "#22000000".toColorInt()
        private val LIGHT_STROKE  = LIGHT_DIVIDER
        private val LIGHT_CHIP_BG = "#EEF2F7".toColorInt()
        private val DARK_CHIP_BG  = "#1AFFFFFF".toColorInt()
        private val DARK_CHIP_ACTIVE_BG = "#CCFFFFFF".toColorInt()

        private const val GPS_INTERVALO_MIN_S   = 2
        private const val GPS_INTERVALO_MAX_S   = 10
        private const val GPS_UBICACION_MAX_AGE = 5 * 60 * 1000L

        // FIX #6: Dimensión máxima para decode de imágenes de UI (wallpaper/splash).
        // No tiene sentido decodificar a más de la resolución de pantalla típica
        // de una radio (1024px). Reduce RAM y tiempo de IO en eMMC lento.
        private const val BITMAP_MAX_DIM = 1024

        // UI constants — extracted to avoid magic numbers (detekt MagicNumber)
        private const val CHIP_CORNER_RADIUS          = 40f
        private const val CHIP_STROKE_ACTIVE_WIDTH    = 4
        private const val CHIP_STROKE_LIGHT_WIDTH     = 1
        private const val SLOT_STROKE_ACTIVE_WIDTH    = 3
        private const val BRILLO_MIN                  = 10
        private const val BRILLO_MAX                  = 100
        private const val BRILLO_OFFSET               = 10
        private const val BRILLO_DEFAULT              = 70
        private const val BRILLO_DIVISOR              = 100f
        private const val BRILLO_SEEK_DEFAULT         = 60
        private const val LED_PRESET_SIZE_PX          = 40
        private const val LED_PRESET_MARGIN_PX        = 8
        private const val LIGHT_ALPHA_SEMITRANSPARENT = 210
        private const val LIGHT_ALPHA_MIN             = 180
        private const val LIGHT_LUMINANCE_THRESHOLD   = 0.7
        private const val SIDEBAR_OVERSHOOT           = 0.7f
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
        uri?.let { procesarImagenSeleccionada(it, nombreImagenPerfil("wallpaper_custom.jpg"), Prefs.Key.WALLPAPER_PATH, true) }
    }

    private val pickSplash = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { procesarImagenSeleccionada(it, nombreImagenPerfil("splash_custom.jpg"), Prefs.Key.SPLASH_PATH, false) }
    }

    private fun nombreImagenPerfil(baseName: String): String =
        "${profilePrefs.activeProfile.lowercase()}_$baseName"

    private fun procesarImagenSeleccionada(uri: Uri, nombre: String, prefKey: String, esWallpaper: Boolean) {
        lifecycleScope.launch {
            val path = FileUtils.guardarImagenLocal(this@SettingsActivity, uri, nombre)
            if (path != null) {
                profilePrefs.putString(prefKey, path)
                if (esWallpaper) {
                    aplicarWallpaper(path)
                    AlertUtils.show(this@SettingsActivity, "Imagen guardada ✓")
                    mostrarSeccionTheme("wallpaper")
                } else {
                    viewCache.remove("theme_spl")
                    AlertUtils.show(this@SettingsActivity, "Imagen guardada ✓")
                    mostrarSeccionTheme("splash")
                }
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
        ThemeManager.applyTheme(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), binding.animatedBackground)
        aplicarContrasteTemaClaro(binding.contenidoSettings)

        // Refrescar la pestaña de permisos si estamos en ella
        if (ultimaSeccion == "general" && ultimoTab == "permisos") {
            viewCache.remove("gen_permisos")
            mostrarSeccionGeneral(ultimoTab)
        }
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

    private fun limpiarRecursosSeccionActual() {
        if (ultimaSeccion != "connections") return
        desregistrarWifiReceiver()
        handlerWifi?.removeCallbacksAndMessages(null)
        wifiAdapter = null
        viewCache.remove("conn_wifi")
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
        
        // Animacion de salida (opcional pero complejo con recycle, mejor vaciamos y animamos entrada)
        contenedor.removeAllViews()
        contenedor.addView(vista)
        
        // WoW Factor: Transición fluida estilo iOS/MBUX
        vista.alpha = 0f
        vista.translationX = 80f
        vista.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
            .start()

        aplicarContrasteTemaClaro(vista)
    }

    // ── SECCIÓN: THEME ────────────────────────────────────────────────────

    private fun mostrarSeccionTheme(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = "theme"
        marcarSidebarActivo(binding.btnMenuTheme)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionTabsBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val contenido = sectionBinding.featuresContenido
        val tabs = mapOf(
            "dashboard" to sectionBinding.tabDashboard,
            "wallpaper" to sectionBinding.tabWallpaper,
            "splash"    to sectionBinding.tabSplash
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
        binding.contenidoSettings.addView(sectionBinding.root)
        aplicarContrasteTemaClaro(sectionBinding.root)
    }

    private fun configurarShowDashboard(contenido: FrameLayout) {
        ultimoTab = "dashboard"
        mostrarTab(contenido, "theme_dash", R.layout.tab_features_dashboard) { v ->
            val tabBinding = TabFeaturesDashboardBinding.bind(v)
            configurarThemesList(tabBinding.themeContainer)
            configurarDashboardCards(tabBinding)
            configurarModularSlots(tabBinding)

            tabBinding.switchNeonGlow.isChecked = prefs.getBoolean("neon_glow_enabled", true)
            tabBinding.switchNeonGlow.setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("neon_glow_enabled", isChecked).apply()
            }

            tabBinding.switchMetalGlow.isChecked = prefs.getBoolean("metal_glow_enabled", true)
            tabBinding.switchMetalGlow.setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("metal_glow_enabled", isChecked).apply()
            }

            tabBinding.switchThermalGlow.isChecked = prefs.getBoolean("thermal_glow_enabled", true)
            tabBinding.switchThermalGlow.setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("thermal_glow_enabled", isChecked).apply()
            }
        }
    }

    private fun configurarThemesList(container: android.widget.LinearLayout) {
        val temas = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive")
        val temaActual = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

        container.removeAllViews()
        temas.forEach { tema ->
            val btn = TextView(this).apply {
                text = tema
                setTextColor(colorTextoChipTema(tema == temaActual))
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

    private fun crearFondoTema(activo: Boolean, temaClaro: Boolean = temaClaroActivo()) = GradientDrawable().apply {
        setColor(
            when {
                activo -> Color.BLACK
                temaClaro -> LIGHT_CHIP_BG
                else -> DARK_CHIP_BG
            }
        )
        cornerRadius = CHIP_CORNER_RADIUS
        if (activo) setStroke(CHIP_STROKE_ACTIVE_WIDTH, Color.WHITE)
        else if (temaClaro) setStroke(CHIP_STROKE_LIGHT_WIDTH, LIGHT_STROKE)
    }

    private fun colorTextoChipTema(activo: Boolean, temaClaro: Boolean = temaClaroActivo()): Int =
        when {
            activo -> Color.WHITE
            temaClaro -> LIGHT_TEXT_SECONDARY
            else -> colorSidebarInactivo
        }

    private fun temaClaroActivo(): Boolean =
        profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == "Light"

    private fun aplicarContrasteTemaClaro(root: View) {
        ajustarContrasteTemaClaro(root)
    }

    private fun ajustarContrasteTemaClaro(view: View) {
        ajustarSeparadorTemaClaro(view)
        when (view) {
            is TextView -> ajustarTextoTemaClaro(view)
            is ViewGroup -> {
                for (i in 0 until view.childCount) {
                    ajustarContrasteTemaClaro(view.getChildAt(i))
                }
            }
        }
    }

    private fun ajustarTextoTemaClaro(textView: TextView) {
        if (textView.background != null) return

        val actual = textView.currentTextColor
        val alpha = Color.alpha(actual)
        if (temaClaroActivo()) {
            if (ThemeManager.luminance(actual) < LIGHT_LUMINANCE_THRESHOLD) return
            val base = if (alpha < LIGHT_ALPHA_SEMITRANSPARENT) LIGHT_TEXT_SECONDARY else LIGHT_TEXT_PRIMARY
            textView.setTextColor(Color.argb(alpha.coerceAtLeast(LIGHT_ALPHA_MIN), Color.red(base), Color.green(base), Color.blue(base)))
        } else if (esColorTextoClaroGestionado(actual)) {
            textView.setTextColor(Color.argb(alpha, 255, 255, 255))
        }
    }

    private fun esColorTextoClaroGestionado(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return (r == Color.red(LIGHT_TEXT_PRIMARY) && g == Color.green(LIGHT_TEXT_PRIMARY) && b == Color.blue(LIGHT_TEXT_PRIMARY)) ||
                (r == Color.red(LIGHT_TEXT_SECONDARY) && g == Color.green(LIGHT_TEXT_SECONDARY) && b == Color.blue(LIGHT_TEXT_SECONDARY))
    }

    private fun ajustarSeparadorTemaClaro(view: View) {
        val lp = view.layoutParams ?: return
        if (lp.height == 1 || lp.width == 1) {
            view.setBackgroundColor(if (temaClaroActivo()) LIGHT_DIVIDER else "#33FFFFFF".toColorInt())
        }
    }

    private fun aplicarCambioTema(tema: String, container: android.widget.LinearLayout) {
        profilePrefs.putString(Prefs.Key.UI_THEME, tema)
        AlertUtils.show(this, "Tema $tema aplicado")
        ThemeManager.applyTheme(tema, binding.animatedBackground)
        val temaClaro = tema == "Light"
        container.children.forEach { child ->
            if (child is TextView) {
                actualizarChipTema(child, tema, temaClaro)
            }
        }
        aplicarContrasteTemaClaro(binding.contenidoSettings)
    }

    private fun actualizarChipTema(chip: TextView, tema: String, temaClaro: Boolean) {
        val esActual = chip.text == tema
        chip.setTextColor(colorTextoChipTema(esActual, temaClaro))
        (chip.background as? GradientDrawable)?.apply {
            aplicarFondoChipTema(esActual, temaClaro)
        }
    }

    private fun GradientDrawable.aplicarFondoChipTema(esActual: Boolean, temaClaro: Boolean) {
        if (esActual) {
            setColor(Color.BLACK)
            setStroke(CHIP_STROKE_ACTIVE_WIDTH, Color.WHITE)
            return
        }

        setColor(if (temaClaro) LIGHT_CHIP_BG else DARK_CHIP_BG)
        setStroke(if (temaClaro) 1 else 0, if (temaClaro) LIGHT_STROKE else Color.TRANSPARENT)
    }

    private fun configurarDashboardCards(tabBinding: TabFeaturesDashboardBinding) {
        fun actualizarDots(tipo: String) {
            tabBinding.dotClassic.visibility = if (tipo == "classic") View.VISIBLE else View.GONE
            tabBinding.dotCard.visibility    = if (tipo == "card")    View.VISIBLE else View.GONE
            tabBinding.dotPerformance.visibility = if (tipo == "performance") View.VISIBLE else View.GONE
        }

        actualizarDots(profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO))

        tabBinding.cardClassicDashboard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
            actualizarDots("classic")
        }
        tabBinding.cardCardDashboard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, "card")
            actualizarDots("card")
        }
        tabBinding.cardPerformanceDashboard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, "performance")
            actualizarDots("performance")
        }
    }

    private fun configurarModularSlots(tabBinding: TabFeaturesDashboardBinding) {
        val mapA = mapOf(
            tabBinding.optSlotASiguiente to "shuffle_repeat",
            tabBinding.optSlotAClima to "clima",
            tabBinding.optSlotAVacio to "vacio"
        )
        val mapB = mapOf(
            tabBinding.optSlotBSiguiente to "shuffle_repeat",
            tabBinding.optSlotBClima to "clima",
            tabBinding.optSlotBVacio to "vacio"
        )

        actualizarVisualSlot(Prefs.Key.SLOT_CARD_A, mapA)
        actualizarVisualSlot(Prefs.Key.SLOT_CARD_B, mapB)

        mapA.forEach { (view, valor) -> view.setOnClickListener { guardarSlot(Prefs.Key.SLOT_CARD_A, valor, mapA) } }
        mapB.forEach { (view, valor) -> view.setOnClickListener { guardarSlot(Prefs.Key.SLOT_CARD_B, valor, mapB) } }
    }

    private fun guardarSlot(key: String, valor: String, map: Map<TextView, String>) {
        profilePrefs.putString(key, valor)
        actualizarVisualSlot(key, map)
        AlertUtils.show(this, "Slot: $valor")
    }

    private fun actualizarVisualSlot(prefKey: String, opcIdMap: Map<TextView, String>) {
        val actual = profilePrefs.getString(prefKey, "")
        opcIdMap.forEach { (tv, valor) ->
            val sel = valor == actual
            tv.setTextColor(if (sel) Color.WHITE else colorSidebarInactivo)
            (tv.background as? GradientDrawable)?.apply {
                if (sel) { setColor(Color.BLACK); setStroke(SLOT_STROKE_ACTIVE_WIDTH, Color.WHITE) }
                else { setColor("#2A2A3A".toColorInt()); setStroke(0, Color.TRANSPARENT) }
            }
        }
    }

    private fun configurarShowWallpaper(contenido: FrameLayout) {
        ultimoTab = "wallpaper"
        mostrarTab(contenido, "theme_wall", R.layout.tab_features_wallpaper) { v ->
            val tabBinding = TabFeaturesWallpaperBinding.bind(v)
            profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH)?.let {
                if (File(it).exists()) cargarImagenAsync(it, tabBinding.imgWallpaperPreview)
            }
            actualizarPuntosWallpaper(tabBinding)
            tabBinding.cardWallpaperDefault.setOnClickListener {
                profilePrefs.remove(Prefs.Key.WALLPAPER_PATH)
                tabBinding.imgWallpaperPreview.setImageDrawable(null)
                actualizarPuntosWallpaper(tabBinding)
            }
            tabBinding.btnBrowseWallpaper.setOnClickListener { pickWallpaper.launch(arrayOf("image/*")) }
        }
    }

    private fun actualizarPuntosWallpaper(tabBinding: TabFeaturesWallpaperBinding) {
        val hasCustom = profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH) != null
        tabBinding.dotWallpaperDefault.visibility = if (hasCustom) View.GONE else View.VISIBLE
        tabBinding.dotWallpaperCustom.visibility  = if (hasCustom) View.VISIBLE else View.GONE
    }

    private fun configurarShowSplash(contenido: FrameLayout) {
        ultimoTab = "splash"
        mostrarTab(contenido, "theme_spl", R.layout.tab_features_splash) { v ->
            val tabBinding = TabFeaturesSplashBinding.bind(v)
            profilePrefs.getNullableString(Prefs.Key.SPLASH_PATH)?.let {
                if (File(it).exists()) cargarImagenAsync(it, tabBinding.imgSplashPreview)
            }
            tabBinding.btnBrowseSplash.setOnClickListener { pickSplash.launch(arrayOf("image/*")) }
        }
    }

    // ── SECCIÓN: DISPLAY ──────────────────────────────────────────────────

    private fun mostrarSeccionDisplay(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = "display"
        marcarSidebarActivo(binding.btnMenuDisplay)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionDisplayBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val contenido = sectionBinding.displayContenido
        val tabs = mapOf(
            "darkmode"   to sectionBinding.tabDarkMode,
            "brightness" to sectionBinding.tabBrightness,
            "unit"       to sectionBinding.tabUnit,
            "gps"        to sectionBinding.tabGps,
            "noche"      to sectionBinding.tabNoche,
            "led"        to sectionBinding.tabLed
        )

        fun marcarTab(key: String) = tabs.forEach { (k, v) ->
            actualizarTabDisplay(v, k == key)
        }
        tabs.forEach { (key, view) -> view.setOnClickListener { marcarTab(key); configurarTabDisplay(key, contenido) } }

        marcarTab(tabInicial)
        configurarTabDisplay(tabInicial, contenido)
        binding.contenidoSettings.addView(sectionBinding.root)
        aplicarContrasteTemaClaro(sectionBinding.root)
    }

    private fun actualizarTabDisplay(tab: TextView, activo: Boolean) {
        val temaClaro = temaClaroActivo()
        tab.alpha = 1f
        tab.paint.isFakeBoldText = activo
        tab.setTextColor(
            when {
                activo && temaClaro -> LIGHT_TEXT_PRIMARY
                activo -> Color.WHITE
                temaClaro -> LIGHT_TEXT_SECONDARY
                else -> COLOR_INACTIVO
            }
        )
        tab.invalidate()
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
            val tabBinding = TabDisplayDarkmodeBinding.bind(v)
            setupDarkModeButtons(tabBinding)
            setupScreenOnButtons(tabBinding)
        }
    }

    private fun setupDarkModeButtons(tabBinding: TabDisplayDarkmodeBinding) {
        val btns = mapOf(
            "light" to tabBinding.btnLight,
            "dark"  to tabBinding.btnDark,
            "auto"  to tabBinding.btnAuto
        )
        fun sel(m: String, persist: Boolean) {
            if (persist) prefs.edit { putString(Prefs.Key.MODO_OSCURO, m) }
            btns.forEach { (k, b) -> actualizarEstadoBoton(b, k == m) }
        }
        sel(prefs.getString(Prefs.Key.MODO_OSCURO, "dark") ?: "dark", false)
        btns.forEach { (k, b) -> b.setOnClickListener { sel(k, true) } }
    }

    private fun setupScreenOnButtons(tabBinding: TabDisplayDarkmodeBinding) {
        val btnOff = tabBinding.btnScreenOff
        val btnOn  = tabBinding.btnScreenOn
        fun selP(on: Boolean, persist: Boolean) {
            if (persist) prefs.edit { putBoolean(Prefs.Key.PANTALLA_ON, on) }
            actualizarEstadoBoton(btnOff, !on)
            actualizarEstadoBoton(btnOn, on)
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        selP(prefs.getBoolean(Prefs.Key.PANTALLA_ON, true), false)
        btnOff.setOnClickListener { selP(false, true) }
        btnOn.setOnClickListener  { selP(true, true) }
    }

    private fun configurarShowBrightness(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_bright", R.layout.tab_display_brightness) { v ->
            val tabBinding = TabDisplayBrightnessBinding.bind(v)

            fun selB(manual: Boolean, persist: Boolean) {
                if (persist) prefs.edit { putString(Prefs.Key.BRILLO_MODO, if (manual) "manual" else "auto") }
                actualizarEstadoBoton(tabBinding.btnBrilloManual, manual)
                actualizarEstadoBoton(tabBinding.btnBrilloAuto, !manual)
                tabBinding.layoutSeekBrillo.visibility = if (manual) View.VISIBLE else View.GONE
                if (!manual) window.attributes = window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }

            val bA = prefs.getInt(Prefs.Key.BRILLO_VALOR, 70)
            tabBinding.seekBrillo.progress = (bA - 10).coerceAtLeast(0)
            tabBinding.txtBrilloValor.text = "$bA%"

            tabBinding.seekBrillo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) {
                    val v2 = (p + BRILLO_OFFSET).coerceIn(BRILLO_MIN, BRILLO_MAX)
                    tabBinding.txtBrilloValor.text = "$v2%"
                    aplicarBrillo(v2 / BRILLO_DIVISOR)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    prefs.edit { putInt(Prefs.Key.BRILLO_VALOR, (sb?.progress ?: BRILLO_SEEK_DEFAULT) + BRILLO_OFFSET) }
                }
            })

            selB(prefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual", false)
            tabBinding.btnBrilloManual.setOnClickListener { selB(true, true) }
            tabBinding.btnBrilloAuto.setOnClickListener { selB(false, true) }
        }
    }

    private fun configurarShowUnit(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_unit", R.layout.tab_display_unit) { v ->
            val tabBinding = TabDisplayUnitBinding.bind(v)
            configurarBotonPar(tabBinding.btn12h, tabBinding.btn24h, Prefs.Key.FORMATO_HORA, "12", "24")
            configurarBotonPar(tabBinding.btnKm, tabBinding.btnMile, Prefs.Key.UNIDAD_VEL, "km", "mi")
            configurarBotonPar(tabBinding.btnCelsius, tabBinding.btnFahrenheit, Prefs.Key.UNIDAD_TEMP, "C", "F")
        }
    }

    private fun configurarBotonPar(b1: TextView, b2: TextView, key: String, v1: String, v2: String) {
        fun sel(s: String, persist: Boolean) {
            if (persist) profilePrefs.putString(key, s)
            actualizarEstadoBoton(b1, s == v1)
            actualizarEstadoBoton(b2, s == v2)
        }
        sel(profilePrefs.getString(key, v1), false)
        b1.setOnClickListener { sel(v1, true) }
        b2.setOnClickListener { sel(v2, true) }
    }

    private fun configurarShowGps(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_gps", R.layout.tab_display_gps) { v ->
            val tabBinding = TabDisplayGpsBinding.bind(v)
            setupGpsSwitches(tabBinding)
            setupMapStyleSelector(tabBinding)
            setupGpsIntervalSeek(tabBinding)
            setupGpsCoordinatesEditor(tabBinding)
        }
    }

    private fun setupMapStyleSelector(tabBinding: TabDisplayGpsBinding) {
        val btns = mapOf(
            "auto" to tabBinding.btnMapStyleAuto,
            "light" to tabBinding.btnMapStyleLight,
            "dark" to tabBinding.btnMapStyleDark
        )

        fun upd(m: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.MAP_STYLE_MODE, m)
            btns.forEach { (key, btn) -> actualizarEstadoBoton(btn, key == m) }
            if (persist) MapManager.getInstancia()?.setPreferenciaEstilo(m)
        }

        upd(profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE), false)
        tabBinding.btnMapStyleAuto.setOnClickListener  { upd("auto", true) }
        tabBinding.btnMapStyleLight.setOnClickListener { upd("light", true) }
        tabBinding.btnMapStyleDark.setOnClickListener  { upd("dark", true) }
    }

    private fun setupGpsSwitches(tabBinding: TabDisplayGpsBinding) {
        val tarjetasDependientes = listOf(
            tabBinding.tarjetaVelocimetro,
            tabBinding.tarjetaIntervalo,
            tabBinding.tarjetaCoordenadas,
            tabBinding.tarjetaModoMapa,
            tabBinding.tarjetaRadares
        )

        fun aplicarEstadoMaster(activo: Boolean) {
            val alpha = if (activo) 1f else 0.4f
            tarjetasDependientes.forEach { tarjeta ->
                tarjeta.isEnabled = activo
                tarjeta.alpha = alpha
                (tarjeta as? ViewGroup)?.let { vg ->
                    for (i in 0 until vg.childCount) vg.getChildAt(i).isEnabled = activo
                }
            }
        }

        tabBinding.switchGpsMaster.isChecked = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        aplicarEstadoMaster(tabBinding.switchGpsMaster.isChecked)
        tabBinding.switchGpsMaster.setOnCheckedChangeListener { _, activo ->
            prefs.edit { putBoolean(Prefs.Key.GPS_ACTIVADO, activo) }
            aplicarEstadoMaster(activo)
        }

        tabBinding.switchVelocimetro.isChecked = prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        tabBinding.switchVelocimetro.setOnCheckedChangeListener { _, activo ->
            prefs.edit { putBoolean(Prefs.Key.VELOCIMETRO_ON, activo) }
        }

        tabBinding.switchRadares.isChecked = prefs.getBoolean(Prefs.Key.RADAR_ON, true)
        tabBinding.switchRadares.setOnCheckedChangeListener { _, activo ->
            prefs.edit { putBoolean(Prefs.Key.RADAR_ON, activo) }
            MapManager.getInstancia()?.setRadaresActivos(activo)
        }
    }

    private fun setupGpsIntervalSeek(tabBinding: TabDisplayGpsBinding) {
        val msGuardado  = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
        val segundos    = (msGuardado / 1000L).toInt().coerceIn(GPS_INTERVALO_MIN_S, GPS_INTERVALO_MAX_S)
        val pasoInicial = segundos - GPS_INTERVALO_MIN_S

        tabBinding.seekGpsIntervalo.max      = GPS_INTERVALO_MAX_S - GPS_INTERVALO_MIN_S
        tabBinding.seekGpsIntervalo.progress = pasoInicial
        tabBinding.txtGpsIntervaloValor.text = "${segundos}s"

        tabBinding.seekGpsIntervalo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                tabBinding.txtGpsIntervaloValor.text = "${p + GPS_INTERVALO_MIN_S}s"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val seg = ((sb?.progress ?: pasoInicial) + GPS_INTERVALO_MIN_S)
                    .coerceIn(GPS_INTERVALO_MIN_S, GPS_INTERVALO_MAX_S)
                prefs.edit { putLong(Prefs.Key.GPS_INTERVALO_MS, seg * 1000L) }
            }
        })
    }

    private fun setupGpsCoordinatesEditor(tabBinding: TabDisplayGpsBinding) {
        val latStr = profilePrefs.getCoordinate(
            Prefs.Key.LAT_DEFAULT,
            Prefs.Key.LAT_DEFAULT_STR,
            Prefs.Default.LAT_DEFAULT
        ).toString()

        val lonStr = profilePrefs.getCoordinate(
            Prefs.Key.LON_DEFAULT,
            Prefs.Key.LON_DEFAULT_STR,
            Prefs.Default.LON_DEFAULT
        ).toString()

        tabBinding.etLatDefault.setText(latStr)
        tabBinding.etLonDefault.setText(lonStr)

        tabBinding.btnObtenerActuales.setOnClickListener {
            obtenerUbiActual(tabBinding.etLatDefault, tabBinding.etLonDefault)
        }
        tabBinding.btnGuardarCoordenadas.setOnClickListener {
            guardarCoords(tabBinding.etLatDefault, tabBinding.etLonDefault)
        }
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
                profilePrefs.putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, lat)
                profilePrefs.putCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, lon)
                AlertUtils.show(this, "Guardado ✓")
            }
        }
    }

    private fun configurarShowNoche(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_noche", R.layout.tab_display_noche) { v ->
            val tabBinding = TabDisplayNocheBinding.bind(v)
            val btns = mapOf(
                "auto" to tabBinding.btnNocheAuto,
                "on"   to tabBinding.btnNocheOn,
                "off"  to tabBinding.btnNocheOff
            )

            fun sel(m: String, persist: Boolean) {
                if (persist) profilePrefs.putString(Prefs.Key.MODO_NOCHE, m)
                btns.forEach { (k, b) -> actualizarEstadoBoton(b, k == m) }
                tabBinding.layoutHorasNoche.visibility = if (m == "auto") View.VISIBLE else View.GONE
            }

            val hI = prefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21)
            val hF = prefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7)
            tabBinding.seekNocheInicio.progress = hI
            tabBinding.txtNocheInicioValor.text = TIME_FORMAT.format(hI)
            tabBinding.seekNocheFin.progress = hF
            tabBinding.txtNocheFinValor.text = TIME_FORMAT.format(hF)
            tabBinding.seekNocheInicio.setOnSeekBarChangeListener(
                crearSeekBarListener(tabBinding.txtNocheInicioValor, Prefs.Key.NOCHE_HORA_INI)
            )
            tabBinding.seekNocheFin.setOnSeekBarChangeListener(crearSeekBarListener(tabBinding.txtNocheFinValor, Prefs.Key.NOCHE_HORA_FIN))
            sel(profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE), false)
            btns.forEach { (k, b) -> b.setOnClickListener { sel(k, true) } }
        }
    }

    private fun crearSeekBarListener(txt: TextView, key: String) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { txt.text = TIME_FORMAT.format(p) }
        override fun onStartTrackingTouch(sb: SeekBar?) { /* Intended empty */ }
        override fun onStopTrackingTouch(sb: SeekBar?) { prefs.edit { putInt(key, sb?.progress ?: 0) } }
    }

    private fun configurarShowLed(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_led", R.layout.tab_display_led) { v ->
            val tabBinding = TabDisplayLedBinding.bind(v)
            setupLedMode(tabBinding)
            setupLedColorControls(tabBinding)
        }
    }

    private fun setupLedMode(tabBinding: TabDisplayLedBinding) {
        fun sel(m: String, persist: Boolean) {
            if (persist) prefs.edit { putString(Prefs.Key.LED_MODE, m) }
            val d = m == "dynamic"
            actualizarEstadoBoton(tabBinding.btnLedDynamic, d)
            actualizarEstadoBoton(tabBinding.btnLedStatic, !d)
            tabBinding.layoutLedStaticControls.visibility = if (d) View.GONE else View.VISIBLE
        }
        sel(prefs.getString(Prefs.Key.LED_MODE, "dynamic") ?: "dynamic", false)
        tabBinding.btnLedDynamic.setOnClickListener { sel("dynamic", true) }
        tabBinding.btnLedStatic.setOnClickListener { sel("static", true) }
    }

    private fun setupLedColorControls(tabBinding: TabDisplayLedBinding) {
        fun actualizarPreview() {
            val c = Color.rgb(tabBinding.seekLedR.progress, tabBinding.seekLedG.progress, tabBinding.seekLedB.progress)
            (tabBinding.viewLedColorPreview.background as? GradientDrawable)?.setColor(c)
            tabBinding.txtLedColorHex.text = "#%02X%02X%02X".format(Color.red(c), Color.green(c), Color.blue(c))
        }

        fun guardarYEnviar() {
            val c = Color.rgb(tabBinding.seekLedR.progress, tabBinding.seekLedG.progress, tabBinding.seekLedB.progress)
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
        listOf(tabBinding.seekLedR, tabBinding.seekLedG, tabBinding.seekLedB).forEach { it.setOnSeekBarChangeListener(listen) }

        val cP = prefs.getInt(Prefs.Key.LED_STATIC_COLOR, Color.RED)
        tabBinding.seekLedR.progress = Color.red(cP)
        tabBinding.seekLedG.progress = Color.green(cP)
        tabBinding.seekLedB.progress = Color.blue(cP)
        actualizarPreview()

        configurarPresetsLed(
            tabBinding.layoutLedPresets,
            tabBinding.seekLedR,
            tabBinding.seekLedG,
            tabBinding.seekLedB
        ) { guardarYEnviar() }
    }

    private fun configurarPresetsLed(l: android.widget.LinearLayout, sR: SeekBar, sG: SeekBar, sB: SeekBar, onSync: () -> Unit) {
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.WHITE).forEach { c ->
            val v = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
                layoutParams = android.widget.LinearLayout.LayoutParams(LED_PRESET_SIZE_PX, LED_PRESET_SIZE_PX).apply {
                    setMargins(LED_PRESET_MARGIN_PX, LED_PRESET_MARGIN_PX, LED_PRESET_MARGIN_PX, LED_PRESET_MARGIN_PX)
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

    // ── SECCIÓN: GENERAL ──────────────────────────────────────────────────

    private fun mostrarSeccionGeneral(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = "general"
        marcarSidebarActivo(binding.btnMenuGeneral)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionGeneralBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val c = sectionBinding.generalContenido
        val tabs = mapOf(
            "about"    to sectionBinding.tabAbout,
            "update"   to sectionBinding.tabUpdate,
            "exit"     to sectionBinding.tabExit,
            "permisos" to sectionBinding.tabPermisos,
            "health"   to sectionBinding.tabHealth
        )

        fun marcar(key: String) = tabs.forEach { (k, view) ->
            view.alpha = if (k == key) 1f else 0.5f
            view.paint.isFakeBoldText = k == key
            view.invalidate()
        }

        tabs.forEach { (k, view) -> view.setOnClickListener { marcar(k); configurarTabGeneral(k, c) } }
        marcar(tabInicial)
        configurarTabGeneral(tabInicial, c)
        binding.contenidoSettings.addView(sectionBinding.root)
    }

    private fun configurarTabGeneral(key: String, c: FrameLayout) {
        ultimoTab = key
        when (key) {
            "update"   -> configurarShowUpdate(c)
            "exit"     -> configurarShowExit(c)
            "permisos" -> configurarShowPermisos(c)
            "health"   -> configurarShowHealth(c)
            else       -> configurarShowAbout(c)
        }
    }

    private fun configurarShowAbout(c: FrameLayout) {
        mostrarTab(c, "gen_about", R.layout.tab_general_about) { v ->
            val tabBinding = TabGeneralAboutBinding.bind(v)
            tabBinding.rowDeviceNameValue.text = Build.MODEL
            tabBinding.rowAndroidValue.text    = "Android ${Build.VERSION.RELEASE}"
            tabBinding.rowSoftwareValue.text   = obtenerVersion()
        }
    }

    private fun obtenerVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" }
        catch (e: Exception) { "1.0" }

    private fun configurarShowUpdate(c: FrameLayout) {
        mostrarTab(c, "gen_update", R.layout.tab_general_update) { v ->
            val tabBinding = TabGeneralUpdateBinding.bind(v)
            tabBinding.txtVersionInstalada.text = "V: ${obtenerVersion()}"
            tabBinding.btnCheckUpdate.setOnClickListener {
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
            val tabBinding = TabGeneralExitBinding.bind(v)
            tabBinding.btnAndroidSettings.setOnClickListener {
                startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
            }
            tabBinding.btnExit.setOnClickListener   { finishAffinity() }
            tabBinding.btnReboot.setOnClickListener { ejecutarReboot() }
            tabBinding.btnReset.setOnClickListener  { restablecerConfig() }
        }
    }

    private fun configurarShowPermisos(c: FrameLayout) {
        mostrarTab(c, "gen_permisos", R.layout.tab_general_permisos) { v ->
            val tabBinding = TabGeneralPermisosBinding.bind(v)
            configurarFilaPermiso(tabBinding.estadoUbicacion, tabBinding.btnUbicacion, Manifest.permission.ACCESS_FINE_LOCATION, 2001)
            configurarFilaPermiso(tabBinding.estadoAudio, tabBinding.btnAudio, Manifest.permission.RECORD_AUDIO, 2002)
            tabBinding.btnGrantAllPermissions.setOnClickListener {
                val permisos = buildList {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                        add(Manifest.permission.READ_EXTERNAL_STORAGE)
                    }
                }.filter {
                    ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
                }

                if (permisos.isNotEmpty()) {
                    requestPermissions(permisos.toTypedArray(), 2005)
                }
            }
            tabBinding.btnOpenNativeSettings.setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
        }
    }

    private fun configurarShowHealth(c: FrameLayout) {
        mostrarTab(c, "gen_health", R.layout.tab_general_health) { v ->
            val tabBinding = TabGeneralHealthBinding.bind(v)
            val health = LauncherEventBus.health.value

            tabBinding.rowProfileValue.text = profilePrefs.activeProfile
            tabBinding.rowTelemetryValue.text = when (health.telemetryStatus) {
                LauncherEventBus.TelemetryStatus.TORQUE -> "TORQUE OK"
                LauncherEventBus.TelemetryStatus.HYBRID -> "HYBRID OK"
                LauncherEventBus.TelemetryStatus.CANBUS -> "CANBUS OK"
                LauncherEventBus.TelemetryStatus.TIMEOUT -> "SIN DATOS"
                LauncherEventBus.TelemetryStatus.UNKNOWN -> "--"
            }
            tabBinding.rowThermalValue.text = if (health.thermalActive) {
                "ACTIVO ${health.thermalTempC ?: "--"}°"
            } else {
                health.thermalTempC?.let { "OK ${it}°" } ?: "OK"
            }
            tabBinding.rowGpsValue.text = resolverEstadoGps(health)
            tabBinding.rowBluetoothValue.text = resolverEstadoBluetooth()
            tabBinding.rowMemoryValue.text = resolverMemoriaRuntime()
        }
    }

    private fun resolverEstadoGps(health: LauncherEventBus.HealthState): String {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return "SIN PERMISO"
        }

        if (health.lastGpsFixAtMs > 0L) {
            val ageSeconds = ((SystemClock.elapsedRealtime() - health.lastGpsFixAtMs) / 1000L)
                .coerceAtLeast(0L)
            val accuracy = health.lastGpsAccuracyM?.let { " ${it.toInt()}m" } ?: ""
            val provider = health.lastGpsProvider?.uppercase()?.take(3) ?: "GPS"
            return "$provider ${ageSeconds}s$accuracy"
        }

        val lm = getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val gps = runCatching { lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val net = runCatching { lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        return when {
            gps -> "GPS OK"
            net -> "NETWORK"
            else -> "OFF"
        }
    }

    private fun resolverEstadoBluetooth(): String {
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val adapter = bm?.adapter ?: return "--"
        return if (adapter.isEnabled) "ON" else "OFF"
    }

    private fun resolverMemoriaRuntime(): String {
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val maxMb = runtime.maxMemory() / (1024 * 1024)
        return "${usedMb}/${maxMb} MB"
    }

    private fun configurarFilaPermiso(st: TextView, btn: View, p: String, rc: Int) {
        val ok  = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        st.setTextColor(if (ok) Color.GREEN else Color.RED)
        btn.visibility = if (ok) View.GONE else View.VISIBLE
        btn.setOnClickListener { requestPermissions(arrayOf(p), rc) }
    }

    // ── SECCIÓN: CONNECTIONS ──────────────────────────────────────────────

    private fun mostrarSeccionConnections() {
        limpiarRecursosSeccionActual()
        ultimaSeccion = "connections"
        marcarSidebarActivo(binding.btnMenuConnections)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionConnectionsBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val c    = sectionBinding.connectionsContenido
        val tabW = sectionBinding.tabWifi
        val tabC = sectionBinding.tabCelular

        fun marcar(k: String) {
            tabW.alpha = if (k == "wifi") 1f else 0.5f
            tabC.alpha = if (k == "cell") 1f else 0.5f
            if (k == "wifi") configurarShowWifi(c) else configurarShowCelular(c)
        }

        tabW.setOnClickListener { marcar("wifi") }
        tabC.setOnClickListener { marcar("cell") }
        marcar("wifi")
        binding.contenidoSettings.addView(sectionBinding.root)
    }

    @Suppress("DEPRECATION")
    private fun configurarShowWifi(c: FrameLayout) {
        mostrarTab(c, "conn_wifi", R.layout.tab_connections_wifi) { v ->
            if (hiloWifi == null) {
                hiloWifi    = HandlerThread("wifi-th").apply { start() }
                handlerWifi = Handler(hiloWifi!!.looper)
            }

            val wm  = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val tabBinding = TabConnectionsWifiBinding.bind(v)
            val rv  = tabBinding.listaRedes
            val sin = tabBinding.txtSinRedes
            rv.layoutManager = LinearLayoutManager(this)

            val bOn  = tabBinding.btnWifiOn
            val bOff = tabBinding.btnWifiOff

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
        // FIX: verificar que el HandlerThread sigue vivo antes de post().
        // Si limpiarHiloWifi() fue llamado mientras había un scan pendiente,
        // postear en un looper detenido lanza IllegalStateException en algunas ROMs.
        val hw = handlerWifi ?: return
        if (hiloWifi?.isAlive != true) return
        hw.post {
            val redes = obtenerResultadosWifi(wm)
            val conn  = obtenerSsidConectado(wm)

            handlerUI.post {
                if (isDestroyed) return@post
                if (!rv.isAttachedToWindow) return@post
                if (mostrarEstadoWifiVacio(redes, rv, sin)) return@post
                actualizarAdapterWifi(redes, conn, rv, sin)
            }
        }
    }

    private fun obtenerResultadosWifi(wm: WifiManager): List<android.net.wifi.ScanResult> =
        try { wm.scanResults?.toList() ?: emptyList() }
        catch (_: SecurityException) { emptyList() }

    @Suppress("DEPRECATION")
    private fun obtenerSsidConectado(wm: WifiManager): String =
        wm.connectionInfo?.ssid?.replace("\"", "") ?: ""

    private fun mostrarEstadoWifiVacio(redes: List<android.net.wifi.ScanResult>, rv: RecyclerView, sin: View): Boolean {
        val vacio = redes.isEmpty()
        rv.visibility = if (vacio) View.GONE else View.VISIBLE
        sin.visibility = if (vacio) View.VISIBLE else View.GONE
        return vacio
    }

    private fun actualizarAdapterWifi(redes: List<android.net.wifi.ScanResult>, conn: String, rv: RecyclerView, sin: View) {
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

    private fun configurarShowCelular(c: FrameLayout) {
        mostrarTab(c, "conn_cell", R.layout.section_reservada) { v ->
            val tabBinding = SectionReservadaBinding.bind(v)
            tabBinding.txtReservadaNombre.text = "Cellular"
            tabBinding.txtReservadaInfo.text   = "No SIM support."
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
        limpiarRecursosSeccionActual()
        ultimaSeccion = "features"
        marcarSidebarActivo(binding.btnMenuFeatures)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionFeaturesRealBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val c = sectionBinding.featuresRealContenido
        val tabs = mapOf(
            "gen" to sectionBinding.tabFeatGeneral,
            "mus" to sectionBinding.tabFeatMusic,
            "aut" to sectionBinding.tabFeatAutomation,
            "drv" to sectionBinding.tabFeatDriver
        )

        fun marcar(k: String) {
            tabs.forEach { (key, view) ->
                val activo = (key == k)
                view.alpha = if (activo) 1f else 0.6f
                view.paint.isFakeBoldText = activo
                view.setTextColor(if (activo) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                view.backgroundTintList = android.content.res.ColorStateList.valueOf(
                    if (activo) DARK_CHIP_ACTIVE_BG else DARK_CHIP_BG
                )
                view.invalidate()
            }
            configurarTabFeatures(k, c)
        }

        tabs.forEach { (k, view) -> view.setOnClickListener { marcar(k) } }
        marcar(tabInicial.take(3))
        binding.contenidoSettings.addView(sectionBinding.root)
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
            val tabBinding = TabFeautresGeneralBinding.bind(v)
            configurarToggle(tabBinding.btnWidgetOff, tabBinding.btnWidgetOn, Prefs.Key.SHOW_ANDROID_WIDGET, true)

            val btnNever = tabBinding.btnReturnNever
            val btn30s   = tabBinding.btnReturn30s
            val btn1m    = tabBinding.btnReturn1m

            fun updReturn(m: String) {
                actualizarEstadoBoton(btnNever, m == "never")
                actualizarEstadoBoton(btn30s,   m == "30s")
                actualizarEstadoBoton(btn1m,    m == "1m")
            }

            btnNever.setOnClickListener { profilePrefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "never"); updReturn("never") }
            btn30s.setOnClickListener   { profilePrefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s");   updReturn("30s") }
            btn1m.setOnClickListener    { profilePrefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "1m");    updReturn("1m") }

            val valorActual = profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            updReturn(valorActual)
            lanzarCargaApps(tabBinding)
        }
    }

    private fun lanzarCargaApps(tabBinding: TabFeautresGeneralBinding) {
        lifecycleScope.launch {
            val apps = withContext(ioDispatcher) { cargarAppsLauncher() }
            if (!isDestroyed) {
                configurarSelectorApp(
                    AppSelectorConfig(
                        views = AppSelectorViews(
                            txt = tabBinding.txtNavAppSeleccionada,
                            btn = tabBinding.btnSeleccionarNavApp,
                            img = tabBinding.imgNavApp
                        ),
                        key = Prefs.Key.PKG_NAV,
                        apps = apps,
                        perfilado = true,
                        defaultValue = Prefs.Default.PKG_NAV
                    )
                )
                configurarSelectorApp(
                    AppSelectorConfig(
                        AppSelectorViews(tabBinding.txtPhoneAppSeleccionada, tabBinding.btnSeleccionarPhoneApp, tabBinding.imgPhoneApp),
                        Prefs.Key.PKG_PHONE,
                        apps
                    )
                )
                configurarSelectorApp(
                    AppSelectorConfig(
                        AppSelectorViews(tabBinding.txtSearchAppSeleccionada, tabBinding.btnSeleccionarSearchApp, tabBinding.imgSearchApp),
                        Prefs.Key.PKG_SEARCH,
                        apps
                    )
                )
            }
        }
    }

    private data class AppSelectorViews(
        val txt: TextView,
        val btn: View,
        val img: ImageView
    )

    private data class AppSelectorConfig(
        val views: AppSelectorViews,
        val key: String,
        val apps: List<Pair<String, String>>,
        val perfilado: Boolean = false,
        val defaultValue: String = "",
        val allowEmpty: Boolean = false
    )

    private fun configurarSelectorApp(config: AppSelectorConfig) {
        val (txt, btn, img) = config.views
        val key = config.key
        val apps = config.apps
        val perfilado = config.perfilado
        val defaultValue = config.defaultValue
        val allowEmpty = config.allowEmpty
        val pkg = if (perfilado) profilePrefs.getString(key, defaultValue) else prefs.getString(key, defaultValue)

        fun actualizarVista(p: String) {
            if (allowEmpty && p.isBlank()) {
                txt.text = STR_NO_SELECTION
                img.setImageResource(android.R.drawable.sym_def_app_icon)
                img.alpha = 0.35f
                return
            }

            img.alpha = 1f
            val app = apps.find { it.second == p } ?: apps.firstOrNull()
            txt.text = app?.first ?: STR_NOT_FOUND
            app?.let {
                try {
                    img.setImageDrawable(packageManager.getApplicationIcon(it.second))
                } catch (e: Exception) {
                    android.util.Log.e("Settings", "Icon fail: ${e.message}")
                }
            }
        }

        actualizarVista(pkg ?: "")
        btn.setOnClickListener {
            mostrarMenuSeleccionApp("App", apps, allowEmpty) { _, p ->
                if (perfilado) {
                    profilePrefs.putString(key, p)
                } else {
                    prefs.edit().putString(key, p).apply()
                }
                actualizarVista(p)
            }
        }
    }

    private fun configurarShowMusic(c: FrameLayout) {
        mostrarTab(c, "feat_mus", R.layout.tab_features_music) { v ->
            val tabBinding = TabFeaturesMusicBinding.bind(v)
            configurarToggle(tabBinding.btnResumeOff, tabBinding.btnResumeOn, Prefs.Key.AUTO_RESUME, false)
            configurarToggle(tabBinding.btnMusicWidgetOff, tabBinding.btnMusicWidgetOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)
            configurarWave(tabBinding)
        }
    }

    private fun configurarWave(tabBinding: TabFeaturesMusicBinding) {
        val bOff  = tabBinding.btnWaveOff
        val bSim  = tabBinding.btnWaveSimulated
        val bReac = tabBinding.btnWaveReactive

        fun upd(m: String) {
            actualizarEstadoBoton(bOff,  m == "off")
            actualizarEstadoBoton(bSim,  m == "simulated")
            actualizarEstadoBoton(bReac, m == "reactive")
        }

        bOff.setOnClickListener  { profilePrefs.putString(Prefs.Key.WAVE_MODE, "off");       upd("off") }
        bSim.setOnClickListener  { profilePrefs.putString(Prefs.Key.WAVE_MODE, "simulated"); upd("simulated") }
        bReac.setOnClickListener {
            if (profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE) != "reactive") {
                mostrarPopupReactive { activarReactive() }
            }
        }
        upd(profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE))
    }

    private fun activarReactive() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, "reactive")
            actualizarWaveSeleccion("reactive")
            AlertUtils.show(this, "Reactive OK")
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
        }
    }

    private fun actualizarWaveSeleccion(mode: String) {
        actualizarEstadoBoton(findViewById(R.id.btnWaveOff), mode == "off")
        actualizarEstadoBoton(findViewById(R.id.btnWaveSimulated), mode == "simulated")
        actualizarEstadoBoton(findViewById(R.id.btnWaveReactive), mode == "reactive")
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
            val tabBinding = TabFeaturesAutomationBinding.bind(v)
            val swReturn  = tabBinding.switchReturnHome
            val swLaunch  = tabBinding.switchAutoLaunchApps
            val swSpeed   = tabBinding.switchSpeedHmi
            val swThermal = tabBinding.switchThermalWatchdog

            // 1. Smart App Start
            swLaunch.isChecked = profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)
            swLaunch.setOnCheckedChangeListener { _, activo ->
                profilePrefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, activo)
            }

            lifecycleScope.launch {
                val apps = withContext(ioDispatcher) { cargarAppsLauncher() }
                if (isDestroyed) return@launch
                configurarSelectorApp(
                    AppSelectorConfig(
                        views = AppSelectorViews(
                            txt = tabBinding.txtAutoLaunch1,
                            btn = tabBinding.btnSelectAutoLaunch1,
                            img = tabBinding.imgAutoLaunch1
                        ),
                        key = Prefs.Key.AUTO_LAUNCH_APP_1,
                        apps = apps,
                        perfilado = true,
                        defaultValue = Prefs.Default.AUTO_LAUNCH_APP_1,
                        allowEmpty = true
                    )
                )
                configurarSelectorApp(
                    AppSelectorConfig(
                        views = AppSelectorViews(
                            txt = tabBinding.txtAutoLaunch2,
                            btn = tabBinding.btnSelectAutoLaunch2,
                            img = tabBinding.imgAutoLaunch2
                        ),
                        key = Prefs.Key.AUTO_LAUNCH_APP_2,
                        apps = apps,
                        perfilado = true,
                        defaultValue = Prefs.Default.AUTO_LAUNCH_APP_2,
                        allowEmpty = true
                    )
                )
            }

            // 2. Auto Return
            val modo = try {
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            } catch (e: Exception) { "30s" }
            swReturn.isChecked = modo != "never"
            swReturn.setOnCheckedChangeListener { _, b ->
                profilePrefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, if (b) "30s" else "never")
            }

            // 3. Speed-Adaptive HMI
            swSpeed.isChecked = prefs.getBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, Prefs.Default.SPEED_ADAPTIVE_HMI)
            swSpeed.setOnCheckedChangeListener { _, b ->
                prefs.edit { putBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, b) }
            }

            // 4. Thermal Watchdog
            swThermal.isChecked = prefs.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON)
            swThermal.setOnCheckedChangeListener { _, activo -> handleThermalWatchdogChange(swThermal, activo) }
        }
    }

    private fun handleThermalWatchdogChange(swThermal: SwitchCompat, activo: Boolean) {
        if (!activo) {
            prefs.edit { putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false) }
            return
        }

        mostrarPopupThermal(
            onAccept = {
                prefs.edit { putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, true) }
                setSwitchCheckedSilently(swThermal, true)
            },
            onCancel = {
                prefs.edit { putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false) }
                setSwitchCheckedSilently(swThermal, false)
            }
        )
    }

    private fun setSwitchCheckedSilently(switch: SwitchCompat, checked: Boolean) {
        switch.setOnCheckedChangeListener(null)
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, activo -> handleThermalWatchdogChange(switch, activo) }
    }

    private fun mostrarPopupThermal(onAccept: () -> Unit, onCancel: () -> Unit) {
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
            .setNegativeButton("CANCELAR") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    private fun configurarShowDriver(c: FrameLayout) {
        mostrarTab(c, "feat_drv", R.layout.tab_feautres_driver) { v ->
            val tabBinding = TabFeautresDriverBinding.bind(v)
            configurarToggle(tabBinding.btnDriverOff, tabBinding.btnDriverOn, Prefs.Key.DRIVER_ASSIST, false)
        }
    }

    private fun mostrarSeccionReservada(n: String, b: TextView) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = "reserved"
        marcarSidebarActivo(b)
        binding.contenidoSettings.removeAllViews()
        val sectionBinding = SectionReservadaBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        sectionBinding.txtReservadaNombre.text = n
        binding.contenidoSettings.addView(sectionBinding.root)
    }

    private fun ejecutarReboot() {
        try {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).reboot(null)
        } catch (e: Exception) {
            android.util.Log.e("Settings", "Reboot fail: ${e.message}")
        }
    }

    private fun restablecerConfig() {
        profilePrefs.clearAllProfiles()
        prefs.edit(commit = false) { clear() }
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
            aplicarBrillo(prefs.getInt(Prefs.Key.BRILLO_VALOR, BRILLO_DEFAULT) / BRILLO_DIVISOR)
        }
    }

    private fun configurarToggle(bO: TextView, bI: TextView, k: String, d: Boolean) {
        fun u(on: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putBoolean(k, on)
            actualizarEstadoBoton(bO, !on)
            actualizarEstadoBoton(bI, on)
        }
        u(profilePrefs.getBoolean(k, d), false)
        bO.setOnClickListener { u(false, true) }
        bI.setOnClickListener { u(true, true) }
    }

    private fun cargarAppsLauncher(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .sortedBy { it.first.lowercase() }
            .toList()
    }

    private fun mostrarMenuSeleccionApp(
        t: String,
        apps: List<Pair<String, String>>,
        includeEmpty: Boolean = false,
        onS: (String, String) -> Unit
    ) {
        val dialogBinding = DialogAppSelectionBinding.inflate(layoutInflater)
        val d = AlertDialog.Builder(this).setView(dialogBinding.root).create()
        val opciones = if (includeEmpty) listOf(STR_NO_SELECTION to "") + apps else apps
        dialogBinding.txtDialogTitle.text = t
        dialogBinding.rvAppList.layoutManager = LinearLayoutManager(this)
        dialogBinding.rvAppList.adapter = AppSelectionAdapter(opciones, packageManager) { label, packageName ->
            onS(label, packageName)
            d.dismiss()
        }
        d.show()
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
            if (!isDestroyed && imageView != null) imageView.setImageBitmap(bmp)
            else bmp?.recycle()
        }
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, gr: IntArray) {
        super.onRequestPermissionsResult(rc, p, gr)
        if (rc == 1001 && gr.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, "reactive")
            actualizarWaveSeleccion("reactive")
            AlertUtils.show(this, "Reactive ON")
        }
    }
}
