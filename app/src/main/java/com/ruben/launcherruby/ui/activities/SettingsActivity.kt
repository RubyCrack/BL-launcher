package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.core.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.common.putCoordinate
import com.ruben.launcherruby.ui.settings.SettingsDisplayController
import com.ruben.launcherruby.ui.settings.SettingsFeaturesController
import com.ruben.launcherruby.ui.settings.SettingsGeneralController
import com.ruben.launcherruby.ui.settings.SettingsThemeController
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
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
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.hardware.canbus.CanBusDiagnosticLogger
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.settings.SettingsAppSelectorController
import com.ruben.launcherruby.ui.settings.SettingsCanLogController
import com.ruben.launcherruby.ui.settings.SettingsHealthStatusController
import com.ruben.launcherruby.ui.settings.SettingsImageController
import com.ruben.launcherruby.ui.settings.SettingsMusicController
import com.ruben.launcherruby.ui.settings.SettingsPermissionsController
import com.ruben.launcherruby.ui.settings.SettingsUiStyler
import com.ruben.launcherruby.ui.settings.SettingsUserController
import com.ruben.launcherruby.ui.settings.SettingsWifiController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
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

    private val viewCache = mutableMapOf<String, java.lang.ref.SoftReference<View>>()
    private val tabHostCache = mutableMapOf<String, java.lang.ref.SoftReference<View>>()

    private var sectionStateJob: Job? = null
    private val settingsCanLogController by lazy {
        SettingsCanLogController(
            applicationContext,
            prefs,
            profilePrefs,
            lifecycleScope,
            ::detenerRegistroCanConPermiso,
            ::elegirCarpetaCanLog
        )
    }
    private val settingsHealthStatusController by lazy {
        SettingsHealthStatusController(this, prefs, profilePrefs)
    }
    private val settingsPermissionsController by lazy {
        SettingsPermissionsController(this)
    }
    private val settingsAppSelectorController by lazy {
        SettingsAppSelectorController(this, profilePrefs, lifecycleScope, ioDispatcher)
    }
    private val settingsMusicController by lazy {
        SettingsMusicController(this, profilePrefs, ::actualizarEstadoBoton)
    }
    private val settingsWifiController by lazy {
        SettingsWifiController(this, ::actualizarEstadoBoton)
    }
    private val settingsImageController by lazy {
        SettingsImageController(
            this,
            profilePrefs,
            lifecycleScope,
            ioDispatcher,
            ::isDestroyed,
            onWallpaperSaved = {
                viewCache.remove("theme_wall")
                mostrarSeccionTheme("wallpaper")
            },
            onSplashSaved = {
                viewCache.remove("theme_spl")
                mostrarSeccionTheme("splash")
            }
        )
    }
    private val settingsUiStyler by lazy {
        SettingsUiStyler(this, profilePrefs)
    }
    private val settingsDisplayController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsDisplayController(
            this,
            profilePrefs,
            ::actualizarEstadoBoton,
            ::aplicarModoMovimientoSettings,
            ::aplicarBrillo,
            ::mostrarPopupInfo
        )
    }
    private val settingsThemeController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsThemeController(
            this,
            profilePrefs,
            settingsUiStyler,
            binding.animatedBackground,
            { settingsUiStyler.applyLightThemeContrast(binding.contenidoSettings) },
            ::cargarImagenAsync,
            pickWallpaper,
            pickSplash,
            colorSidebarInactivo
        )
    }
    private val settingsGeneralController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsGeneralController(
            this,
            ::ejecutarReboot,
            ::restablecerConfig,
            ::finishAffinity,
            obtenerVersion()
        )
    }
    private val settingsFeaturesController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsFeaturesController(
            profilePrefs,
            settingsAppSelectorController,
            ::actualizarEstadoBoton,
            ::mostrarPopupThermal
        )
    }
    private var pendingStopCanLogAfterPermission = false
    // FIX-DIALOG-LEAK: diálogo modal vivo (setCancelable(false)) debe cerrarse en
    // onDestroy o Android lanza WindowLeaked si la Activity muere con él abierto.
    private var dialogoActivo: AlertDialog? = null

    companion object {
        private val COLOR_INACTIVO = "#BBFFFFFF".toColorInt()
        private const val TIME_FORMAT    = "%02d:00"
        // 1s mínimo: coherente con Prefs.Default.GPS_INTERVALO=1000ms. Antes era 2, lo que hacía
        // que abrir el ajuste y tocar el seekbar reescribiera un mínimo de 2s y deshiciera la mejora
        // a 1 Hz. Ver docs/reverse_engineering/gps_findings.md (WIN 1).
        private const val GPS_INTERVALO_MIN_S   = 1
        private const val GPS_INTERVALO_MAX_S   = 10
        private const val GPS_UBICACION_MAX_AGE = 5 * 60 * 1000L

        // UI constants — extracted to avoid magic numbers (detekt MagicNumber)
        private const val SLOT_STROKE_ACTIVE_WIDTH    = 3
        private const val BRILLO_MIN                  = 10
        private const val BRILLO_MAX                  = 100
        private const val BRILLO_OFFSET               = 10
        private const val BRILLO_DEFAULT              = 70
        private const val BRILLO_DIVISOR              = 100f
        private const val BRILLO_SEEK_DEFAULT         = 60
        private const val LED_PRESET_SIZE_PX          = 40
        private const val LED_PRESET_MARGIN_PX        = 8
        private const val SIDEBAR_OVERSHOOT           = 0.7f
        private const val REQ_CAN_LOG_WRITE_STORAGE   = 2010
        // Tope de re-bind del tab Health: el bind hace ~25 setText + resolve* en Main y health
        // emite ~1Hz por telemetría → sin esto se repintaba la pestaña entera cada segundo mientras el tab
        // está abierto. La primera carga sigue siendo inmediata (bind explícito al entrar).
        private const val HEALTH_BIND_THROTTLE_MS     = 1000L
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

    private val pickCanLogFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            CanBusDiagnosticLogger.setExportFolder(applicationContext, uri)
            viewCache.remove("gen_health")
            mostrarSeccionGeneral("health")
        }.onFailure {
            AlertUtils.show(this, "No se pudo guardar el acceso a la carpeta")
        }
    }

    private fun elegirCarpetaCanLog() {
        pickCanLogFolder.launch(null)
    }

    private fun nombreImagenPerfil(baseName: String): String =
        settingsImageController.profileImageName(baseName)

    private fun procesarImagenSeleccionada(uri: Uri, nombre: String, prefKey: String, esWallpaper: Boolean) {
        settingsImageController.processSelectedImage(uri, nombre, prefKey, esWallpaper)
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
            // FIX-AUDIT-6: features/user faltaban → tras recreación (LMK/rotación)
            // estas secciones caían al theme por defecto perdiendo el contexto.
            "features"    -> mostrarSeccionFeatures(tab)
            "user"        -> mostrarSeccionUser()
            "theme"       -> mostrarSeccionTheme(tab)
            else          -> mostrarSeccionTheme("dashboard")
        }
    }

    override fun onResume() {
        super.onResume()
        window.ocultarBarrasSistema()
        aplicarBrilloGuardado()
        ThemeManager.applyTheme(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), binding.animatedBackground)
        aplicarModoMovimientoSettings()
        settingsUiStyler.applyLightThemeContrast(binding.contenidoSettings)

        // Refrescar la pestaña de permisos si estamos en ella
        if (ultimaSeccion == "general" && ultimoTab == "permisos") {
            viewCache.remove("gen_permisos")
            mostrarSeccionGeneral(ultimoTab)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        dialogoActivo?.dismiss()
        dialogoActivo = null
        // FIX-AUDIT-4: cerrar diálogos modales que viven en controllers para no
        // filtrar ventanas si la Activity se destruye/recrea con uno abierto.
        settingsMusicController.dismissDialogs()
        settingsAppSelectorController.dismissDialogs()
        settingsWifiController.destroy()
        viewCache.clear()
        tabHostCache.clear()
    }

    private fun limpiarRecursosSeccionActual() {
        sectionStateJob?.cancel()
        sectionStateJob = null
        if (ultimaSeccion != "connections") return
        settingsWifiController.clearSection()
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
        binding.btnMenuUser.setOnClickListener        { mostrarSeccionUser() }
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

    private fun mostrarTab(
        contenedor: FrameLayout,
        cacheKey: String,
        layoutRes: Int,
        // FIX-AUDIT-1: onShow corre en CADA entrada (también cache hit), después de
        // cancelar el sectionStateJob anterior. Las tabs con collectors (Health) los
        // relanzan aquí; antes solo se levantaban en `init`, que no corre al reusar
        // la vista cacheada → Health/CAN Log quedaba congelado al volver.
        onShow: (View) -> Unit = {},
        init: (View) -> Unit
    ) {
        // Cancelar jobs reactivos del tab anterior para evitar fugas de memoria
        sectionStateJob?.cancel()
        sectionStateJob = null

        var vista = viewCache[cacheKey]?.get()
        if (vista == null) {
            vista = layoutInflater.inflate(layoutRes, contenedor, false).also {
                settingsUiStyler.applyCommonTabStyle(it)
                init(it)
            }
            viewCache[cacheKey] = java.lang.ref.SoftReference(vista)
            tabHostCache.remove(cacheKey)
        }
        onShow(vista)
        val host = tabHostCache[cacheKey]?.get() ?: crearTabHost(cacheKey, vista)
        if (host.parent === contenedor) return
        (host.parent as? ViewGroup)?.removeView(host)
        
        // Animacion de salida (opcional pero complejo con recycle, mejor vaciamos y animamos entrada)
        contenedor.removeAllViews()
        contenedor.addView(host)
        
        if (MotionSettingsManager.config(profilePrefs).transitions) {
            // WoW Factor: Transición fluida estilo iOS/MBUX
            host.alpha = 0f
            host.translationX = 80f
            host.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(300)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                .withLayer()
                .start()
        } else {
            host.animate().cancel()
            host.alpha = 1f
            host.translationX = 0f
        }

        settingsUiStyler.applyLightThemeContrast(host)
    }

    private fun crearTabHost(cacheKey: String, contenido: View): View {
        // FIX-AUDIT-2: casi todas las tabs ya son ScrollView en su XML. Envolverlas
        // en otro NestedScrollView creaba doble contenedor de scroll vertical
        // (gestos/rebotes raros, contenido que parece cortado según densidad).
        // Si la tab ya hace scroll vertical o contiene una lista que gestiona su
        // propio scroll, se usa tal cual como host; solo las tabs planas se envuelven.
        val host: View = if (contenido.isSelfScrollingSettingsTab()) {
            (contenido as? ScrollView)?.isFillViewport = true
            (contenido as? NestedScrollView)?.isFillViewport = true
            contenido.apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                (this as? ViewGroup)?.clipToPadding = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                // Padding inferior común (absoluto, no acumulativo: crearTabHost puede
                // re-ejecutarse sobre la misma vista si el host cacheado fue liberado
                // por el SoftReference mientras la vista sobrevivía).
                if (this is ScrollView || this is NestedScrollView) {
                    setPadding(paddingLeft, paddingTop, paddingRight, dpSettings(28))
                }
            }
        } else {
            NestedScrollView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                setPadding(0, 0, 0, dpSettings(28))
                addView(
                    contenido,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
        }
        tabHostCache[cacheKey] = java.lang.ref.SoftReference(host)
        return host
    }

    private fun View.isSelfScrollingSettingsTab(): Boolean =
        this is ScrollView || this is NestedScrollView || containsRecyclerView()

    private fun View.containsRecyclerView(): Boolean {
        if (this is RecyclerView) return true
        val group = this as? ViewGroup ?: return false
        for (i in 0 until group.childCount) {
            if (group.getChildAt(i).containsRecyclerView()) return true
        }
        return false
    }

    private fun dpSettings(value: Int): Int =
        settingsUiStyler.dp(value)

    // ── SECCIÓN: USER ─────────────────────────────────────────────────────

    private fun mostrarSeccionUser() {
        limpiarRecursosSeccionActual()
        ultimaSeccion = "user"
        marcarSidebarActivo(binding.btnMenuUser)
        mostrarTab(binding.contenidoSettings, "user_profile", R.layout.tab_user_profile) { view ->
            SettingsUserController(
                this,
                prefs,
                profilePrefs,
                ::cargarImagenAsync,
                ::dpSettings
            ).bind(TabUserProfileBinding.bind(view))
        }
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
        settingsUiStyler.applyLightThemeContrast(sectionBinding.root)
    }

    private fun configurarShowDashboard(contenido: FrameLayout) {
        ultimoTab = "dashboard"
        mostrarTab(contenido, "theme_dash", R.layout.tab_features_dashboard) { v ->
            settingsThemeController.bindDashboard(TabFeaturesDashboardBinding.bind(v))
        }
    }

    private fun configurarShowWallpaper(contenido: FrameLayout) {
        ultimoTab = "wallpaper"
        mostrarTab(contenido, "theme_wall", R.layout.tab_features_wallpaper) { v ->
            settingsThemeController.bindWallpaper(TabFeaturesWallpaperBinding.bind(v))
        }
    }

    private fun configurarShowSplash(contenido: FrameLayout) {
        ultimoTab = "splash"
        mostrarTab(contenido, "theme_spl", R.layout.tab_features_splash) { v ->
            settingsThemeController.bindSplash(TabFeaturesSplashBinding.bind(v))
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
        settingsUiStyler.applyLightThemeContrast(sectionBinding.root)
    }

    private fun actualizarTabDisplay(tab: TextView, activo: Boolean) {
        tab.alpha = 1f
        tab.paint.isFakeBoldText = activo
        tab.setTextColor(settingsUiStyler.sectionTabTextColor(activo))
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
            settingsDisplayController.bindDarkMode(TabDisplayDarkmodeBinding.bind(v))
        }
    }

    private fun aplicarModoMovimientoSettings() {
        if (MotionSettingsManager.config(profilePrefs).ambient) {
            binding.animatedBackground.reanudarAnimador()
        } else {
            binding.animatedBackground.pausarAnimador()
        }
    }

    private fun configurarShowBrightness(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_bright", R.layout.tab_display_brightness) { v ->
            settingsDisplayController.bindBrightness(TabDisplayBrightnessBinding.bind(v))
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

    private fun configurarShowNoche(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_noche", R.layout.tab_display_noche) { v ->
            settingsDisplayController.bindNoche(TabDisplayNocheBinding.bind(v))
        }
    }

    private fun configurarShowLed(contenido: FrameLayout) {
        mostrarTab(contenido, "disp_led", R.layout.tab_display_led) { v ->
            settingsDisplayController.bindLed(TabDisplayLedBinding.bind(v))
        }
    }

    private fun setupMapStyleSelector(tabBinding: TabDisplayGpsBinding) {
        val btns = mapOf(
            "auto" to tabBinding.btnMapStyleAuto,
            "light" to tabBinding.btnMapStyleLight,
            "dark" to tabBinding.btnMapStyleDark,
            "theme" to tabBinding.btnMapStyleTheme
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
        tabBinding.btnMapStyleTheme.setOnClickListener { upd("theme", true) }
    }

    private fun setupGpsSwitches(tabBinding: TabDisplayGpsBinding) {
        val tarjetasDependientes = listOf(
            tabBinding.tarjetaVelocimetro,
            tabBinding.tarjetaIntervalo,
            tabBinding.tarjetaCoordenadas,
            tabBinding.tarjetaModoMapa,
            tabBinding.tarjetaRadares,
            tabBinding.tarjetaMapFusion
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

        tabBinding.switchGpsMaster.isChecked = profilePrefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        aplicarEstadoMaster(tabBinding.switchGpsMaster.isChecked)
        tabBinding.switchGpsMaster.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.GPS_ACTIVADO, activo)
            aplicarEstadoMaster(activo)
        }

        tabBinding.switchVelocimetro.isChecked = profilePrefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        tabBinding.switchVelocimetro.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.VELOCIMETRO_ON, activo)
        }

        tabBinding.switchRadares.isChecked = profilePrefs.getBoolean(Prefs.Key.RADAR_ON, true)
        tabBinding.switchRadares.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.RADAR_ON, activo)
            MapManager.getInstancia()?.setRadaresActivos(activo)
        }

        // Fusión GPS+CAN (clave por perfil vía ProfilePrefsManager; HomeActivity la relee vía HomePrefsCache en onResume)
        tabBinding.switchMapFusion.isChecked =
            profilePrefs.getBoolean(Prefs.Key.MAP_FUSION_ON, Prefs.Default.MAP_FUSION_ON)
        tabBinding.switchMapFusion.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.MAP_FUSION_ON, activo)
        }
    }

    private fun setupGpsIntervalSeek(tabBinding: TabDisplayGpsBinding) {
        val msGuardado  = profilePrefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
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
                profilePrefs.putLong(Prefs.Key.GPS_INTERVALO_MS, seg * 1000L)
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
            "health"   to sectionBinding.tabHealth,
            "radio"    to sectionBinding.tabRadio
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
            "radio"    -> configurarShowRadio(c)
            else       -> configurarShowAbout(c)
        }
    }

    private fun configurarShowRadio(c: FrameLayout) {
        mostrarTab(c, "gen_radio", R.layout.tab_general_radio) { v ->
            settingsGeneralController.bindRadio(TabGeneralRadioBinding.bind(v))
        }
    }

    private fun configurarShowAbout(c: FrameLayout) {
        mostrarTab(c, "gen_about", R.layout.tab_general_about) { v ->
            settingsGeneralController.bindAbout(TabGeneralAboutBinding.bind(v))
        }
    }

    private fun obtenerVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" }
        catch (e: Exception) { "1.0" }

    private fun configurarShowUpdate(c: FrameLayout) {
        mostrarTab(c, "gen_update", R.layout.tab_general_update) { v ->
            settingsGeneralController.bindUpdate(TabGeneralUpdateBinding.bind(v))
        }
    }

    private fun configurarShowExit(c: FrameLayout) {
        mostrarTab(c, "gen_exit", R.layout.tab_general_exit) { v ->
            settingsGeneralController.bindExit(TabGeneralExitBinding.bind(v))
        }
    }

    private fun configurarShowPermisos(c: FrameLayout) {
        mostrarTab(c, "gen_permisos", R.layout.tab_general_permisos) { v ->
            settingsPermissionsController.bind(TabGeneralPermisosBinding.bind(v))
        }
    }

    @OptIn(FlowPreview::class)
    @android.annotation.SuppressLint("RepeatOnLifecycleWrongUsage")
    private fun configurarShowHealth(c: FrameLayout) {
        // FIX-AUDIT-1: el bind + los collectors van en onShow (corre en cada entrada,
        // también al reusar la vista cacheada), no en init. Antes, al volver a Health
        // desde otra tab, la vista se reusaba, init NO corría y los collectors —ya
        // cancelados por mostrarTab— no se relanzaban → estado congelado.
        mostrarTab(
            c, "gen_health", R.layout.tab_general_health,
            onShow = { v ->
                val tabBinding = TabGeneralHealthBinding.bind(v)
                // Re-escaneo completo al entrar; las emisiones posteriores de health
                // reutilizan la caché estática (~4s) en vez de machacar el main thread.
                LauncherDiagnostics.invalidateStaticCache()
                settingsHealthStatusController.bind(tabBinding, LauncherEventBus.health.value)
                settingsCanLogController.bind(tabBinding)

                // FIX-HEALTH-BG: repeatOnLifecycle para no colectar en background (§10.2).
                sectionStateJob = lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        launch {
                            // FIX-HEALTH-THROTTLE: acota el re-bind a 1×/s como mucho (coalesce
                            // de ráfagas de telemetría). La carga inicial ya se hizo arriba.
                            LauncherEventBus.health.sample(HEALTH_BIND_THROTTLE_MS).collect { health ->
                                settingsHealthStatusController.bind(tabBinding, health)
                            }
                        }
                        launch {
                            CanBusDiagnosticLogger.state.collectLatest { state ->
                                settingsCanLogController.updateCanLogState(tabBinding, state)
                            }
                        }
                    }
                }
            }
        ) { v ->
            // Secciones colapsables: agrupa las ~20 filas en bloques desplegables (por defecto
            // colapsados) para poder navegar y llegar al final sin scroll infinito.
            settingsHealthStatusController.setupCollapsibleSections(v, TabGeneralHealthBinding.bind(v))
        }
    }

    private fun detenerRegistroCanConPermiso() {
        if (!CanBusDiagnosticLogger.requiresLegacyWritePermission(applicationContext)) {
            CanBusDiagnosticLogger.stopSession()
            return
        }

        pendingStopCanLogAfterPermission = true
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            REQ_CAN_LOG_WRITE_STORAGE
        )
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
            if (k == "wifi") {
                configurarShowWifi(c)
            } else {
                settingsWifiController.clearSection()
                configurarShowCelular(c)
            }
        }

        tabW.setOnClickListener { marcar("wifi") }
        tabC.setOnClickListener { marcar("cell") }
        marcar("wifi")
        binding.contenidoSettings.addView(sectionBinding.root)
    }

    @Suppress("DEPRECATION")
    private fun configurarShowWifi(c: FrameLayout) {
        mostrarTab(c, "conn_wifi", R.layout.tab_connections_wifi) { v ->
            settingsWifiController.bind(TabConnectionsWifiBinding.bind(v))
        }
    }

    private fun configurarShowCelular(c: FrameLayout) {
        mostrarTab(c, "conn_cell", R.layout.section_reservada) { v ->
            val tabBinding = SectionReservadaBinding.bind(v)
            tabBinding.txtReservadaNombre.text = "Cellular"
            tabBinding.txtReservadaInfo.text   = "No SIM support."
        }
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
                    settingsUiStyler.featureTabBackgroundColor(activo)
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
            settingsFeaturesController.bindFeaturesGen(TabFeautresGeneralBinding.bind(v))
        }
    }

    private fun configurarShowMusic(c: FrameLayout) {
        mostrarTab(c, "feat_mus", R.layout.tab_features_music) { v ->
            settingsMusicController.bind(TabFeaturesMusicBinding.bind(v))
        }
    }

    private fun configurarShowAutomation(contenido: FrameLayout) {
        mostrarTab(contenido, "feat_aut", R.layout.tab_features_automation) { v ->
            settingsFeaturesController.bindAutomation(TabFeaturesAutomationBinding.bind(v))
        }
    }

    /**
     * Popup informativo de solo lectura (botón "ENTENDIDO"). Reutiliza dialog_warning
     * pero con icono de información y sin acción destructiva. Se registra en dialogoActivo
     * para que onDestroy lo cierre y no salte WindowLeaked.
     */
    private fun mostrarPopupInfo(titulo: String, mensaje: String) {
        val view = layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(true)
            .create()

        view.findViewById<android.widget.ImageView>(R.id.imgIcon).apply {
            setImageResource(R.drawable.ic_info_outline)
            setColorFilter(android.graphics.Color.parseColor("#64B5F6"))
        }
        view.findViewById<android.widget.TextView>(R.id.txtTitle).text = titulo
        view.findViewById<android.widget.TextView>(R.id.txtMessage).text = mensaje
        view.findViewById<android.widget.Button>(R.id.btnCancel).visibility = View.GONE
        view.findViewById<android.widget.Button>(R.id.btnAccept).apply {
            text = "ENTENDIDO"
            setOnClickListener { dialog.dismiss() }
        }

        dialog.setOnDismissListener { if (dialogoActivo === dialog) dialogoActivo = null }
        dialogoActivo = dialog
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun mostrarPopupThermal(onAccept: () -> Unit, onCancel: () -> Unit) {
        val view = layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(false)
            .create()

        view.findViewById<android.widget.TextView>(R.id.txtTitle).text = "Guardian Térmico 🌡️"
        view.findViewById<android.widget.TextView>(R.id.txtMessage).text = "Esta función protege tu radio del calor extremo.\n\n" +
                "• Monitorea la temperatura del procesador.\n" +
                "• Si supera los 75°C, desactivará los efectos visuales pesados.\n" +
                "• Mejora la vida útil de la placa y evita reinicios.\n\n" +
                "¿Deseas activarla?"
        
        view.findViewById<android.widget.Button>(R.id.btnAccept).setOnClickListener {
            onAccept()
            mostrarSeccionFeatures("automation")
            dialog.dismiss()
        }
        view.findViewById<android.widget.Button>(R.id.btnCancel).setOnClickListener {
            onCancel()
            dialog.dismiss()
        }
        dialog.setOnDismissListener { if (dialogoActivo === dialog) dialogoActivo = null }
        dialogoActivo = dialog

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun configurarShowDriver(c: FrameLayout) {
        mostrarTab(c, "feat_drv", R.layout.tab_feautres_driver) { v ->
            settingsFeaturesController.bindDriver(TabFeautresDriverBinding.bind(v))
        }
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
        getSharedPreferences(Prefs.FILE, MODE_PRIVATE).edit(commit = true) { clear() }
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
        if (profilePrefs.getString(Prefs.Key.BRILLO_MODO, "manual") == "manual") {
            aplicarBrillo(profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, BRILLO_DEFAULT) / BRILLO_DIVISOR)
        }
    }



    private fun cargarImagenAsync(path: String, imageView: ImageView?) {
        settingsImageController.loadImageAsync(path, imageView)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, gr: IntArray) {
        super.onRequestPermissionsResult(rc, p, gr)
        if (rc == SettingsMusicController.REQ_RECORD_AUDIO && gr.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            settingsMusicController.onRecordAudioPermissionGranted()
        }
        if (rc == REQ_CAN_LOG_WRITE_STORAGE) {
            val granted = gr.firstOrNull() == PackageManager.PERMISSION_GRANTED
            if (granted && pendingStopCanLogAfterPermission) {
                pendingStopCanLogAfterPermission = false
                CanBusDiagnosticLogger.stopSession()
            } else {
                pendingStopCanLogAfterPermission = false
                AlertUtils.show(this, "Permiso denegado. Usa Elegir carpeta para guardar el log.")
            }
        }
    }
}
