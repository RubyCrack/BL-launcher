package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.prefs.putCoordinate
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.databinding.SectionAdvancedBinding
import com.ruben.launcherruby.databinding.TabAdvancedAndroidTweaksBinding
import com.ruben.launcherruby.databinding.SectionAppearanceBinding
import com.ruben.launcherruby.databinding.SectionConnectionsBinding
import com.ruben.launcherruby.databinding.SectionFunctionsBinding
import com.ruben.launcherruby.databinding.SectionSystemBinding
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.databinding.TabAppearanceBackgroundsBinding
import com.ruben.launcherruby.databinding.TabAppearanceDisplayBinding
import com.ruben.launcherruby.databinding.TabAppearanceEffectsBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeBinding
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
import com.ruben.launcherruby.databinding.TabFunctionsDrivingBinding
import com.ruben.launcherruby.databinding.TabFeautresDriverBinding
import com.ruben.launcherruby.databinding.TabFeautresGeneralBinding
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.databinding.TabGeneralPermisosBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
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
import com.ruben.launcherruby.ui.settings.SettingsNavigationPolicy
import com.ruben.launcherruby.ui.settings.SettingsPermissionAction
import com.ruben.launcherruby.ui.settings.SettingsPermissionCoordinator
import com.ruben.launcherruby.ui.settings.SettingsRoute
import com.ruben.launcherruby.ui.settings.SettingsSection
import com.ruben.launcherruby.ui.settings.SettingsPermissionsController
import com.ruben.launcherruby.ui.settings.SettingsTabHostController
import com.ruben.launcherruby.ui.settings.SettingsUiStyler
import com.ruben.launcherruby.ui.settings.SettingsUserController
import com.ruben.launcherruby.ui.settings.SettingsWifiController
import com.ruben.launcherruby.ui.settings.tweaks.SettingsAndroidTweaksController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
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

    private enum class DarkModeContent {
        THEME,
        EFFECTS,
        SCREEN
    }

    private var ultimaSeccion = SettingsNavigationPolicy.DEFAULT.section.key
    private var ultimoTab = SettingsNavigationPolicy.DEFAULT.tab
    private var backgroundSubtab = "wallpaper"

    // Caché de estados para Dirty Checking (v4.4)
    private var cacheBotonSidebarActivo: View? = null

    private lateinit var binding: ActivitySettingsBinding

    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.io

    private val permissionCoordinator = SettingsPermissionCoordinator()
    private val settingsCanLogController by lazy {
        SettingsCanLogController(
            applicationContext,
            prefs,
            profilePrefs,
            lifecycleScope,
            ::detenerRegistroCanConPermiso,
            ::elegirCarpetaCanLog,
            ::solicitarExportDiagnosticoConPermiso,
            ::solicitarOemLogcatConPermiso
        )
    }
    private val settingsHealthStatusController by lazy {
        SettingsHealthStatusController(this, prefs, profilePrefs)
    }
    private val settingsAndroidTweaksController by lazy {
        SettingsAndroidTweaksController(this, prefs, ::mostrarPopupInfo)
    }
    private val settingsPermissionsController by lazy {
        SettingsPermissionsController(this)
    }
    private val settingsAppSelectorControllerDelegate = lazy {
        SettingsAppSelectorController(this, profilePrefs, lifecycleScope, ioDispatcher)
    }
    private val settingsAppSelectorController by settingsAppSelectorControllerDelegate
    private val settingsMusicControllerDelegate = lazy {
        SettingsMusicController(this, profilePrefs, ::actualizarEstadoBoton, ::mostrarPopupInfo)
    }
    private val settingsMusicController by settingsMusicControllerDelegate
    private val settingsWifiControllerDelegate = lazy {
        SettingsWifiController(this, ::actualizarEstadoBoton)
    }
    private val settingsWifiController by settingsWifiControllerDelegate
    private val settingsImageController by lazy {
        SettingsImageController(
            this,
            profilePrefs,
            lifecycleScope,
            ioDispatcher,
            ::isDestroyed,
            onWallpaperSaved = {
                backgroundSubtab = "wallpaper"
                tabHostController.invalidate("theme_wall")
                tabHostController.invalidate("appearance_backgrounds")
                mostrarSeccionAppearance("backgrounds")
            },
            onSplashSaved = {
                backgroundSubtab = "splash"
                tabHostController.invalidate("theme_spl")
                tabHostController.invalidate("appearance_backgrounds")
                mostrarSeccionAppearance("backgrounds")
            }
        )
    }
    private val settingsUiStyler by lazy {
        SettingsUiStyler(this, profilePrefs)
    }
    private val tabHostController by lazy {
        SettingsTabHostController(this, profilePrefs, settingsUiStyler)
    }
    private val settingsUserController by lazy {
        SettingsUserController(this, prefs, profilePrefs, ::cargarImagenAsync, ::dpSettings)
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
    private val settingsGpsController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsGpsController(
            this,
            profilePrefs,
            ::actualizarEstadoBoton
        )
    }
    private val settingsThemeController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsThemeController(
            this,
            profilePrefs,
            settingsUiStyler,
            binding.animatedBackground,
            ::applySettingsVisualTheme,
            ::cargarImagenAsync,
            pickWallpaper,
            pickSplash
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
    // FIX-DIALOG-LEAK: diálogo modal vivo (setCancelable(false)) debe cerrarse en
    // onDestroy o Android lanza WindowLeaked si la Activity muere con él abierto.
    private var dialogoActivo: AlertDialog? = null

    companion object {
        /**
         * True mientras los Ajustes del launcher están en primer plano. Lo consulta el
         * auto-retorno post-arranque (HomeAutoLaunchController): si el usuario está
         * haciendo cosas en Ajustes, el timer de retorno NO debe robarle el foco y
         * devolverlo al dashboard.
         */
        @Volatile
        var enPrimerPlano: Boolean = false
            private set

        private val COLOR_INACTIVO = "#BBFFFFFF".toColorInt()
        private const val TIME_FORMAT    = "%02d:00"
        // 1s mínimo: coherente con Prefs.Default.GPS_INTERVALO=1000ms. Antes era 2, lo que hacía
        // que abrir el ajuste y tocar el seekbar reescribiera un mínimo de 2s y deshiciera la mejora
        // a 1 Hz. Ver docs/reverse_engineering/gps_findings.md (WIN 1).

        // UI constants — extracted to avoid magic numbers (detekt MagicNumber)
        private const val BRILLO_MIN                  = 10
        private const val BRILLO_MAX                  = 100
        private const val BRILLO_OFFSET               = 10
        private const val BRILLO_DEFAULT              = 70
        private const val BRILLO_DIVISOR              = 100f
        private const val BRILLO_SEEK_DEFAULT         = 60
        private const val SIDEBAR_OVERSHOOT           = 0.7f
        private const val REQ_CAN_LOG_WRITE_STORAGE   = 2010
        // Tope de re-bind del tab Health: el bind hace ~25 setText + resolve* en Main y health
        // emite ~1Hz por telemetría → sin esto se repintaba la pestaña entera cada segundo mientras el tab
        // está abierto. La primera carga sigue siendo inmediata (bind explícito al entrar).
    }

    private val colorSidebarInactivo = COLOR_INACTIVO
    private val colorSidebarActivo   = Color.WHITE

    /**
     * Helper unificado para actualizar botones de selección (Segmented Controls).
     * Garantiza el contraste (Texto Negro sobre Fondo Blanco) y la opacidad.
     */
    private fun actualizarEstadoBoton(btn: TextView?, seleccionado: Boolean) {
        btn?.let { settingsUiStyler.applySegmentOptionState(it, seleccionado) }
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
            tabHostController.invalidate("advanced_logs")
            mostrarSeccionAdvanced("logs")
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
        outState.putString("permission_action", permissionCoordinator.pendingAction()?.name)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.attachFrames(this, "Settings")
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.ocultarBarrasSistema()
        configurarSidebar()
        permissionCoordinator.restore(savedInstanceState?.getString("permission_action"))

        val route = SettingsNavigationPolicy.restore(
            savedInstanceState?.getString("seccion") ?: ultimaSeccion,
            savedInstanceState?.getString("tab") ?: ultimoTab
        )
        mostrarRuta(route)
    }

    private fun mostrarRuta(route: SettingsRoute) {
        when (route.section) {
            SettingsSection.APPEARANCE -> mostrarSeccionAppearance(route.tab)
            SettingsSection.FUNCTIONS -> mostrarSeccionFunctions(route.tab)
            SettingsSection.CONNECTIONS -> mostrarSeccionConnections(route.tab)
            SettingsSection.USER -> mostrarSeccionUser()
            SettingsSection.SYSTEM -> mostrarSeccionSystem(route.tab)
            SettingsSection.ADVANCED -> mostrarSeccionAdvanced(route.tab)
        }
    }

    override fun onResume() {
        super.onResume()
        enPrimerPlano = true
        window.ocultarBarrasSistema()
        aplicarBrilloGuardado()
        ThemeManager.applyTheme(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), binding.animatedBackground)
        applySettingsVisualTheme()
        aplicarModoMovimientoSettings()

        // Refrescar la pestaña de permisos si estamos en ella
        if (ultimaSeccion == SettingsSection.SYSTEM.key && ultimoTab == "permissions") {
            tabHostController.invalidate("gen_permisos")
            mostrarSeccionSystem(ultimoTab)
        }
        if (ultimaSeccion == SettingsSection.ADVANCED.key && ultimoTab == "tweaks") {
            settingsAndroidTweaksController.refresh()
        }
    }

    override fun onPause() {
        enPrimerPlano = false
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        dialogoActivo?.dismiss()
        dialogoActivo = null
        // FIX-AUDIT-4: cerrar diálogos modales que viven en controllers para no
        // filtrar ventanas si la Activity se destruye/recrea con uno abierto.
        if (settingsMusicControllerDelegate.isInitialized()) {
            settingsMusicControllerDelegate.value.dismissDialogs()
        }
        if (settingsAppSelectorControllerDelegate.isInitialized()) {
            settingsAppSelectorControllerDelegate.value.dismissDialogs()
        }
        if (settingsWifiControllerDelegate.isInitialized()) {
            settingsWifiControllerDelegate.value.destroy()
        }
        tabHostController.clear()
    }

    private fun applySettingsVisualTheme() {
        settingsUiStyler.applySettingsChrome(
            binding.animatedBackground,
            binding.sidebarContainer,
            binding.sidebar,
            binding.sidebarSelectionPill,
            binding.btnVolverSettings
        )
        settingsUiStyler.applyLightThemeContrast(binding.contenidoSettings)
    }

    private fun limpiarRecursosSeccionActual() {
        tabHostController.cancelActiveJob()
        if (ultimaSeccion != "connections") return
        settingsWifiController.clearSection()
        tabHostController.invalidate("conn_wifi")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    // ── Sidebar ───────────────────────────────────────────────────────────

    private fun configurarSidebar() {
        binding.btnMenuAppearance.setOnClickListener { mostrarSeccionAppearance("home") }
        binding.btnMenuFunctions.setOnClickListener { mostrarSeccionFunctions("apps") }
        binding.btnMenuConnections.setOnClickListener { mostrarSeccionConnections("wifi") }
        binding.btnMenuUser.setOnClickListener { mostrarSeccionUser() }
        binding.btnMenuSystem.setOnClickListener { mostrarSeccionSystem("about") }
        binding.btnMenuAdvanced.setOnClickListener { mostrarSeccionAdvanced("status") }
        binding.btnVolverSettings.setOnClickListener  { finish() }
    }

    private fun marcarSidebarActivo(botonActivo: TextView) {
        if (cacheBotonSidebarActivo == botonActivo) return
        cacheBotonSidebarActivo = botonActivo

        val botones = listOf(
            binding.btnMenuAppearance, binding.btnMenuFunctions, binding.btnMenuConnections,
            binding.btnMenuUser, binding.btnMenuSystem, binding.btnMenuAdvanced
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
        onShow: (View) -> Job? = { null },
        init: (View) -> Unit
    ) {
        tabHostController.show(contenedor, cacheKey, layoutRes, onShow, init)
    }

    private fun dpSettings(value: Int): Int =
        settingsUiStyler.dp(value)

    // ── SECCIÓN: USER ─────────────────────────────────────────────────────

    private fun mostrarSeccionUser() {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.USER.key
        ultimoTab = "profile"
        marcarSidebarActivo(binding.btnMenuUser)
        mostrarTab(binding.contenidoSettings, "user_profile", R.layout.tab_user_profile) { view ->
            settingsUserController.bind(TabUserProfileBinding.bind(view))
        }
    }

    // ── SECCIÓN: APARIENCIA ───────────────────────────────────────────────

    private fun mostrarSeccionAppearance(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.APPEARANCE.key
        marcarSidebarActivo(binding.btnMenuAppearance)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionAppearanceBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val contenido = sectionBinding.appearanceContent
        val tabs = mapOf(
            "home" to sectionBinding.tabAppearanceHome,
            "theme" to sectionBinding.tabAppearanceTheme,
            "display" to sectionBinding.tabAppearanceDisplay,
            "backgrounds" to sectionBinding.tabAppearanceBackgrounds,
            "effects" to sectionBinding.tabAppearanceEffects,
            "lighting" to sectionBinding.tabAppearanceLighting
        )

        fun show(key: String) {
            val resolved = key.takeIf { it in tabs } ?: "home"
            ultimoTab = resolved
            tabs.forEach { (tabKey, view) -> actualizarTabDisplay(view, tabKey == resolved) }
            when (resolved) {
                "theme" -> configurarShowAppearanceTheme(contenido)
                "display" -> configurarShowAppearanceDisplay(contenido)
                "backgrounds" -> configurarShowAppearanceBackgrounds(contenido)
                "effects" -> configurarShowAppearanceEffects(contenido)
                "lighting" -> configurarShowLed(contenido)
                else -> configurarShowDashboard(contenido)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { show(key) } }
        show(tabInicial)
        binding.contenidoSettings.addView(sectionBinding.root)
        settingsUiStyler.applyLightThemeContrast(sectionBinding.root)
    }

    private fun configurarShowDashboard(
        contenido: FrameLayout,
        cacheKey: String = "theme_dash",
        themeOnly: Boolean = false,
        effectsOnly: Boolean = false
    ) {
        if (!effectsOnly && !themeOnly) ultimoTab = "home"
        mostrarTab(contenido, cacheKey, R.layout.tab_features_dashboard) { v ->
            val tab = TabFeaturesDashboardBinding.bind(v)
            settingsThemeController.bindDashboard(tab)
            applyDashboardVisibility(tab, themeOnly, effectsOnly)
        }
    }

    private fun applyDashboardVisibility(
        tab: TabFeaturesDashboardBinding,
        themeOnly: Boolean,
        effectsOnly: Boolean
    ) {
        val children = tab.dashboardSettingsContent.children.toList()
        val themeStart = children.indexOf(tab.txtThemeVisualTitle)
        val themeEnd = children.indexOf(tab.rowGlobalDynamic)
        val effectsStart = children.indexOf(tab.txtVisualEffectsTitle)
        if (themeStart < 0 || themeEnd < themeStart || effectsStart <= themeEnd) return

        children.forEachIndexed { index, child ->
            val isTheme = index in themeStart..themeEnd
            val isEffects = index >= effectsStart
            val isOther = index > themeEnd && index < effectsStart
            
            val isVisible = if (themeOnly) isTheme else if (effectsOnly) isEffects else isOther
            child.visibility = if (isVisible) View.VISIBLE else View.GONE
        }
    }

    private fun configurarShowWallpaper(contenido: FrameLayout) {
        ultimoTab = "backgrounds"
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

    private fun configurarShowAppearanceBackgrounds(contenido: FrameLayout) {
        mostrarTab(contenido, "appearance_backgrounds", R.layout.tab_appearance_backgrounds) { view ->
            val group = TabAppearanceBackgroundsBinding.bind(view)
            fun show(wallpaper: Boolean) {
                backgroundSubtab = if (wallpaper) "wallpaper" else "splash"
                actualizarTabDisplay(group.tabWallpaper, wallpaper)
                actualizarTabDisplay(group.tabSplash, !wallpaper)
                if (wallpaper) configurarShowWallpaper(group.backgroundsContent)
                else configurarShowSplash(group.backgroundsContent)
                ultimoTab = "backgrounds"
            }
            group.tabWallpaper.setOnClickListener { show(true) }
            group.tabSplash.setOnClickListener { show(false) }
            show(backgroundSubtab != "splash")
        }
    }

    private fun configurarShowAppearanceDisplay(contenido: FrameLayout) {
        mostrarTab(contenido, "appearance_display", R.layout.tab_appearance_display) { view ->
            val group = TabAppearanceDisplayBinding.bind(view)
            fun show(page: String) {
                actualizarTabDisplay(group.tabBrightness, page == "brightness")
                actualizarTabDisplay(group.tabNight, page == "night")
                actualizarTabDisplay(group.tabScreen, page == "screen")
                when (page) {
                    "night" -> configurarShowNoche(group.displayContent)
                    "screen" -> configurarShowDarkMode(
                        group.displayContent,
                        "appearance_display_screen",
                        DarkModeContent.SCREEN
                    )
                    else -> configurarShowBrightness(group.displayContent)
                }
                ultimoTab = "display"
            }
            group.tabBrightness.setOnClickListener { show("brightness") }
            group.tabNight.setOnClickListener { show("night") }
            group.tabScreen.setOnClickListener { show("screen") }
            show("brightness")
        }
    }

    private fun configurarShowAppearanceTheme(contenido: FrameLayout) {
        mostrarTab(contenido, "appearance_theme", R.layout.tab_appearance_theme) { view ->
            val group = TabAppearanceThemeBinding.bind(view)
            fun show(visualTheme: Boolean) {
                actualizarTabDisplay(group.tabVisualTheme, visualTheme)
                actualizarTabDisplay(group.tabLightDarkMode, !visualTheme)
                if (visualTheme) {
                    configurarShowDashboard(group.themeContent, "appearance_theme_choices", themeOnly = true)
                } else {
                    configurarShowDarkMode(
                        group.themeContent,
                        "appearance_theme_mode",
                        DarkModeContent.THEME
                    )
                }
                ultimoTab = "theme"
            }
            group.tabVisualTheme.setOnClickListener { show(true) }
            group.tabLightDarkMode.setOnClickListener { show(false) }
            show(true)
        }
    }

    private fun configurarShowAppearanceEffects(contenido: FrameLayout) {
        mostrarTab(contenido, "appearance_effects", R.layout.tab_appearance_effects) { view ->
            val group = TabAppearanceEffectsBinding.bind(view)
            fun show(motion: Boolean) {
                actualizarTabDisplay(group.tabMotion, motion)
                actualizarTabDisplay(group.tabDashboardEffects, !motion)
                if (motion) configurarShowDarkMode(
                    group.effectsContent,
                    "appearance_effects_motion",
                    DarkModeContent.EFFECTS
                )
                else configurarShowDashboard(group.effectsContent, "appearance_effects_dashboard", effectsOnly = true)
                ultimoTab = "effects"
            }
            group.tabMotion.setOnClickListener { show(true) }
            group.tabDashboardEffects.setOnClickListener { show(false) }
            show(true)
        }
    }

    private fun actualizarTabDisplay(tab: TextView, activo: Boolean) {
        tab.isSelected = activo
        tab.alpha = 1f
        tab.paint.isFakeBoldText = activo
        tab.setTextColor(settingsUiStyler.sectionTabTextColor(activo))
        tab.backgroundTintList = android.content.res.ColorStateList.valueOf(
            settingsUiStyler.featureTabBackgroundColor(activo)
        )
        tab.invalidate()
    }

    private fun configurarShowDarkMode(
        contenido: FrameLayout,
        cacheKey: String,
        content: DarkModeContent
    ) {
        mostrarTab(contenido, cacheKey, R.layout.tab_display_darkmode) { v ->
            val tab = TabDisplayDarkmodeBinding.bind(v)
            settingsDisplayController.bindDarkMode(tab)
            tab.txtAppearanceSectionTitle.text = when (content) {
                DarkModeContent.THEME -> "Modo claro y oscuro"
                DarkModeContent.EFFECTS -> "Efectos y movimiento"
                DarkModeContent.SCREEN -> "Pantalla encendida"
            }
            tab.rowAppearanceMode.visibility = if (content == DarkModeContent.THEME) View.VISIBLE else View.GONE
            tab.rowKeepScreenOn.visibility = if (content == DarkModeContent.SCREEN) View.VISIBLE else View.GONE
            val effectsVisibility = if (content == DarkModeContent.EFFECTS) View.VISIBLE else View.GONE
            tab.rowMotionPresets.visibility = effectsVisibility
            tab.layoutMotionCustom.visibility = effectsVisibility
            tab.rowReduceMotionDriving.visibility = effectsVisibility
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
            settingsGpsController.bind(TabDisplayGpsBinding.bind(v))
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

    // ── SECCIÓN: SISTEMA ──────────────────────────────────────────────────

    private fun mostrarSeccionSystem(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.SYSTEM.key
        marcarSidebarActivo(binding.btnMenuSystem)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionSystemBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val c = sectionBinding.systemContent
        val tabs = mapOf(
            "permissions" to sectionBinding.tabSystemPermissions,
            "update" to sectionBinding.tabSystemUpdate,
            "about" to sectionBinding.tabSystemAbout,
            "actions" to sectionBinding.tabSystemActions
        )

        fun show(key: String) {
            val resolved = key.takeIf { it in tabs } ?: "about"
            ultimoTab = resolved
            tabs.forEach { (tabKey, view) -> actualizarTabDisplay(view, tabKey == resolved) }
            when (resolved) {
                "permissions" -> configurarShowPermisos(c)
                "update" -> configurarShowUpdate(c)
                "actions" -> configurarShowExit(c)
                else -> configurarShowAbout(c)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { show(key) } }
        show(tabInicial)
        binding.contenidoSettings.addView(sectionBinding.root)
        settingsUiStyler.applyLightThemeContrast(sectionBinding.root)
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

    private fun mostrarSeccionAdvanced(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.ADVANCED.key
        marcarSidebarActivo(binding.btnMenuAdvanced)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionAdvancedBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val content = sectionBinding.advancedContent
        val tabs = mapOf(
            "status" to sectionBinding.tabAdvancedStatus,
            "telemetry" to sectionBinding.tabAdvancedTelemetry,
            "logs" to sectionBinding.tabAdvancedLogs,
            "diagnostics" to sectionBinding.tabAdvancedDiagnostics,
            "tweaks" to sectionBinding.tabAdvancedTweaks
        )

        fun show(key: String) {
            val resolved = key.takeIf { it in tabs } ?: "status"
            ultimoTab = resolved
            tabs.forEach { (tabKey, view) -> actualizarTabDisplay(view, tabKey == resolved) }
            if (resolved == "tweaks") {
                configurarShowAndroidTweaks(content)
            } else {
                val page = when (resolved) {
                    "telemetry" -> SettingsHealthStatusController.AdvancedPage.TELEMETRY
                    "logs" -> SettingsHealthStatusController.AdvancedPage.LOGS
                    "diagnostics" -> SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS
                    else -> SettingsHealthStatusController.AdvancedPage.STATUS
                }
                configurarShowAdvancedPage(content, resolved, page)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { show(key) } }
        show(tabInicial)
        binding.contenidoSettings.addView(sectionBinding.root)
        settingsUiStyler.applyLightThemeContrast(sectionBinding.root)
    }

    private fun configurarShowAndroidTweaks(c: FrameLayout) {
        mostrarTab(
            c,
            "advanced_tweaks",
            R.layout.tab_advanced_android_tweaks,
            onShow = {
                settingsAndroidTweaksController.refresh()
                null
            },
            init = { settingsAndroidTweaksController.bind(TabAdvancedAndroidTweaksBinding.bind(it)) }
        )
    }

    private fun configurarShowAdvancedPage(
        c: FrameLayout,
        key: String,
        page: SettingsHealthStatusController.AdvancedPage
    ) {
        mostrarTab(
            c, "advanced_$key", R.layout.tab_general_health,
            onShow = { v ->
                val tabBinding = TabGeneralHealthBinding.bind(v)
                LauncherDiagnostics.invalidateStaticCache()
                settingsHealthStatusController.bind(tabBinding, LauncherEventBus.health.value)
                if (page == SettingsHealthStatusController.AdvancedPage.LOGS ||
                    page == SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS
                ) {
                    settingsCanLogController.bind(tabBinding)
                }
                settingsHealthStatusController.showOnlySection(v, tabBinding, page)
                settingsHealthStatusController.startLiveUpdates(tabBinding) { state ->
                    settingsCanLogController.updateCanLogState(tabBinding, state)
                    settingsHealthStatusController.showOnlySection(v, tabBinding, page)
                }
            }
        ) { }
    }

    /**
     * FIX-EXPORT-PERMISSION: "Exportar diagnóstico" comparte el mismo permiso legacy
     * (API 28 sin carpeta SAF) que la parada del CAN, pero exportaba sin pedirlo y
     * fallaba siempre. Se reutiliza el mismo request code con un pending propio.
     */
    private fun solicitarExportDiagnosticoConPermiso() {
        solicitarPermisoEscritura(SettingsPermissionAction.EXPORT_DIAGNOSTICS)
    }

    private fun solicitarOemLogcatConPermiso() {
        solicitarPermisoEscritura(SettingsPermissionAction.CAPTURE_OEM_LOGCAT)
    }

    private fun detenerRegistroCanConPermiso() {
        if (!CanBusDiagnosticLogger.requiresLegacyWritePermission(applicationContext)) {
            detenerRegistrosCanYPerf()
            return
        }

        solicitarPermisoEscritura(SettingsPermissionAction.STOP_LOGS)
    }

    private fun solicitarPermisoEscritura(action: SettingsPermissionAction) {
        if (!permissionCoordinator.begin(action)) return
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            REQ_CAN_LOG_WRITE_STORAGE
        )
    }

    /**
     * Parada coordinada CAN + PerfProbe. Si PERF sigue activo y solo se parara el CAN, el archivo
     * de rendimiento no se exportaría hasta volver a Ruta Segura, quedando "grabando solo"
     * (PROPUESTA_CODEX §2). Ambos comparten destino y la misma permission legacy, así que se
     * detienen en el mismo punto. flushNow/stop son no-op si no estaban activos.
     */
    private fun detenerRegistrosCanYPerf() {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.stop(this)
        // FrameMetricsLogger (claude_proposal 2026-06-26): el registro FPS comparte destino y permiso
        // legacy con el CAN, así que se detiene/exporta en el mismo punto. No-op si no estaba activo.
        com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger.stop(this)
        CanBusDiagnosticLogger.stopSession()
    }

    // ── SECCIÓN: CONNECTIONS ──────────────────────────────────────────────

    private fun mostrarSeccionConnections(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.CONNECTIONS.key
        marcarSidebarActivo(binding.btnMenuConnections)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionConnectionsBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val c    = sectionBinding.connectionsContenido
        val tabW = sectionBinding.tabWifi
        val tabR = sectionBinding.tabRadio

        fun marcar(k: String) {
            actualizarTabDisplay(tabW, k == "wifi")
            actualizarTabDisplay(tabR, k == "radio")
            ultimoTab = k
            if (k == "wifi") {
                configurarShowWifi(c)
            } else {
                settingsWifiController.clearSection()
                configurarShowRadio(c)
            }
        }

        tabW.setOnClickListener { marcar("wifi") }
        tabR.setOnClickListener { marcar("radio") }
        marcar(if (tabInicial == "radio") "radio" else "wifi")
        binding.contenidoSettings.addView(sectionBinding.root)
    }

    @Suppress("DEPRECATION")
    private fun configurarShowWifi(c: FrameLayout) {
        mostrarTab(c, "conn_wifi", R.layout.tab_connections_wifi) { v ->
            settingsWifiController.bind(TabConnectionsWifiBinding.bind(v))
        }
    }

    // ── SECCIÓN: FUNCIONES ────────────────────────────────────────────────

    private fun mostrarSeccionFunctions(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.FUNCTIONS.key
        marcarSidebarActivo(binding.btnMenuFunctions)
        binding.contenidoSettings.removeAllViews()

        val sectionBinding = SectionFunctionsBinding.inflate(layoutInflater, binding.contenidoSettings, false)
        val c = sectionBinding.functionsContent
        val tabs = mapOf(
            "music" to sectionBinding.tabFunctionsMusic,
            "apps" to sectionBinding.tabFunctionsApps,
            "automation" to sectionBinding.tabFunctionsAutomation,
            "driving" to sectionBinding.tabFunctionsDriving,
            "location" to sectionBinding.tabFunctionsLocation
        )

        fun marcar(k: String) {
            val resolved = k.takeIf { it in tabs } ?: "apps"
            tabs.forEach { (key, view) ->
                actualizarTabDisplay(view, key == resolved)
            }
            ultimoTab = resolved
            when (resolved) {
                "music" -> configurarShowMusic(c)
                "automation" -> configurarShowAutomation(c)
                "driving" -> configurarShowFunctionsDriving(c)
                "location" -> configurarShowGps(c)
                else -> configurarShowFeaturesGen(c)
            }
        }

        tabs.forEach { (k, view) -> view.setOnClickListener { marcar(k) } }
        marcar(tabInicial)
        binding.contenidoSettings.addView(sectionBinding.root)
        settingsUiStyler.applyLightThemeContrast(sectionBinding.root)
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
                "• Si alcanza 85°C durante tres lecturas, desactivará los efectos visuales pesados.\n" +
                "• Mejora la vida útil de la placa y evita reinicios.\n\n" +
                "¿Deseas activarla?"
        
        view.findViewById<android.widget.Button>(R.id.btnAccept).setOnClickListener {
            onAccept()
            mostrarSeccionFunctions("automation")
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

    private fun configurarShowFunctionsDriving(contenido: FrameLayout) {
        mostrarTab(contenido, "functions_driving", R.layout.tab_functions_driving) { view ->
            val group = TabFunctionsDrivingBinding.bind(view)
            fun show(assistant: Boolean) {
                actualizarTabDisplay(group.tabAssistant, assistant)
                actualizarTabDisplay(group.tabUnits, !assistant)
                if (assistant) configurarShowDriver(group.drivingContent)
                else configurarShowUnit(group.drivingContent)
                ultimoTab = "driving"
            }
            group.tabAssistant.setOnClickListener { show(true) }
            group.tabUnits.setOnClickListener { show(false) }
            show(true)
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
        tabHostController.clear()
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
            val completion = permissionCoordinator.complete(granted) ?: return
            if (!completion.granted) {
                AlertUtils.show(this, "Permiso denegado. Usa Elegir carpeta para guardar el log.")
                return
            }
            when (completion.action) {
                SettingsPermissionAction.STOP_LOGS -> detenerRegistrosCanYPerf()
                SettingsPermissionAction.EXPORT_DIAGNOSTICS -> settingsCanLogController.exportDiagnostics()
                SettingsPermissionAction.CAPTURE_OEM_LOGCAT -> settingsCanLogController.captureOemLogcat()
            }
        }
    }
}
