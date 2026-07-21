package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.prefs.putCoordinate
import com.ruben.launcherruby.ui.settings.SettingsFunctionsSectionController
import com.ruben.launcherruby.ui.settings.SettingsGeneralController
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
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.databinding.SectionConnectionsBinding
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.settings.SettingsAppSelectorController
import com.ruben.launcherruby.ui.settings.SettingsAppearanceSectionController
import com.ruben.launcherruby.ui.settings.SettingsCanLogController
import com.ruben.launcherruby.ui.settings.SettingsHealthStatusController
import com.ruben.launcherruby.ui.settings.SettingsImageController
import com.ruben.launcherruby.ui.settings.SettingsMusicController
import com.ruben.launcherruby.ui.settings.SettingsNavigationPolicy
import com.ruben.launcherruby.ui.settings.SettingsNestedNavigationPolicy
import com.ruben.launcherruby.ui.settings.SettingsPermissionAction
import com.ruben.launcherruby.ui.settings.SettingsPermissionCoordinator
import com.ruben.launcherruby.ui.settings.SettingsRoute
import com.ruben.launcherruby.ui.settings.SettingsSection
import com.ruben.launcherruby.ui.settings.SettingsPermissionsController
import com.ruben.launcherruby.ui.settings.SettingsTabHostController
import com.ruben.launcherruby.ui.settings.SettingsSystemSectionController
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

    private var ultimaSeccion = SettingsNavigationPolicy.DEFAULT.section.key
    private var ultimoTab = SettingsNavigationPolicy.DEFAULT.tab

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
                settingsAppearanceSectionController.onWallpaperSaved()
            },
            onSplashSaved = {
                settingsAppearanceSectionController.onSplashSaved()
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
    private val settingsAppearanceSectionControllerDelegate = lazy {
        SettingsAppearanceSectionController(
            activity = this,
            rootContainer = binding.contenidoSettings,
            tabHost = tabHostController,
            themeController = settingsThemeController,
            displayController = settingsDisplayController,
            styler = settingsUiStyler,
            updateTab = ::actualizarTabDisplay,
            onTabChanged = { ultimoTab = it }
        )
    }
    private val settingsAppearanceSectionController by settingsAppearanceSectionControllerDelegate
    private val settingsFunctionsSectionControllerDelegate = lazy {
        SettingsFunctionsSectionController(
            activity = this,
            rootContainer = binding.contenidoSettings,
            tabHost = tabHostController,
            profilePrefs = profilePrefs,
            featuresController = settingsFeaturesController,
            musicController = settingsMusicController,
            gpsController = settingsGpsController,
            styler = settingsUiStyler,
            updateTab = ::actualizarTabDisplay,
            updateButton = ::actualizarEstadoBoton,
            onTabChanged = { ultimoTab = it }
        )
    }
    private val settingsFunctionsSectionController by settingsFunctionsSectionControllerDelegate
    private val settingsSystemSectionController by lazy {
        SettingsSystemSectionController(
            activity = this,
            rootContainer = binding.contenidoSettings,
            tabHost = tabHostController,
            generalController = settingsGeneralController,
            permissionsController = settingsPermissionsController,
            healthController = settingsHealthStatusController,
            canLogController = settingsCanLogController,
            androidTweaksController = settingsAndroidTweaksController,
            styler = settingsUiStyler,
            updateTab = ::actualizarTabDisplay,
            onTabChanged = { ultimoTab = it }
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
        outState.putString("nested_tab", currentNestedTab())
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
        val nestedTab = SettingsNestedNavigationPolicy.restore(
            route.section,
            route.tab,
            savedInstanceState?.getString("nested_tab")
        )
        mostrarRuta(route, nestedTab)
    }

    private fun mostrarRuta(route: SettingsRoute, nestedTab: String?) {
        when (route.section) {
            SettingsSection.APPEARANCE -> mostrarSeccionAppearance(route.tab, nestedTab)
            SettingsSection.FUNCTIONS -> mostrarSeccionFunctions(route.tab, nestedTab)
            SettingsSection.CONNECTIONS -> mostrarSeccionConnections(route.tab)
            SettingsSection.USER -> mostrarSeccionUser()
            SettingsSection.SYSTEM -> mostrarSeccionSystem(route.tab)
            SettingsSection.ADVANCED -> mostrarSeccionAdvanced(route.tab)
        }
    }

    private fun currentNestedTab(): String? = when {
        ultimaSeccion == SettingsSection.APPEARANCE.key &&
            settingsAppearanceSectionControllerDelegate.isInitialized() ->
            settingsAppearanceSectionControllerDelegate.value.currentNestedTab()
        ultimaSeccion == SettingsSection.FUNCTIONS.key &&
            settingsFunctionsSectionControllerDelegate.isInitialized() ->
            settingsFunctionsSectionControllerDelegate.value.currentNestedTab()
        else -> null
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

    private fun mostrarSeccionAppearance(tabInicial: String, nestedTab: String? = null) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.APPEARANCE.key
        marcarSidebarActivo(binding.btnMenuAppearance)
        settingsAppearanceSectionController.show(tabInicial, nestedTab)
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

    private fun aplicarModoMovimientoSettings() {
        if (MotionSettingsManager.config(profilePrefs).ambient) {
            binding.animatedBackground.reanudarAnimador()
        } else {
            binding.animatedBackground.pausarAnimador()
        }
    }

    // ── SECCIÓN: SISTEMA ──────────────────────────────────────────────────

    private fun mostrarSeccionSystem(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.SYSTEM.key
        marcarSidebarActivo(binding.btnMenuSystem)
        settingsSystemSectionController.showSystem(tabInicial)
    }

    private fun configurarShowRadio(c: FrameLayout) {
        mostrarTab(c, "gen_radio", R.layout.tab_general_radio) { v ->
            settingsGeneralController.bindRadio(TabGeneralRadioBinding.bind(v))
        }
    }

    private fun obtenerVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" }
        catch (e: Exception) { "1.0" }

    private fun mostrarSeccionAdvanced(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.ADVANCED.key
        marcarSidebarActivo(binding.btnMenuAdvanced)
        settingsSystemSectionController.showAdvanced(tabInicial)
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

    private fun mostrarSeccionFunctions(tabInicial: String, nestedTab: String? = null) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.FUNCTIONS.key
        marcarSidebarActivo(binding.btnMenuFunctions)
        settingsFunctionsSectionController.show(tabInicial, nestedTab)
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
        startActivity(MainActivity.profileSelectorIntent(this).apply {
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
