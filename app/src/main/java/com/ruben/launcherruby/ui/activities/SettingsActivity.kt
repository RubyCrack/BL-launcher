package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.ui.settings.SettingsFunctionsSectionController
import com.ruben.launcherruby.ui.settings.SettingsGeneralController
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.dashboardStyle
import com.ruben.launcherruby.ui.settings.SettingsAppSelectorController
import com.ruben.launcherruby.ui.settings.SettingsAppearanceSectionController
import com.ruben.launcherruby.ui.settings.SettingsCanLogController
import com.ruben.launcherruby.ui.settings.SettingsConnectionsSectionController
import com.ruben.launcherruby.ui.settings.SettingsObdController
import com.ruben.launcherruby.ui.settings.SettingsHealthActionsController
import com.ruben.launcherruby.ui.settings.SettingsHealthStatusController
import com.ruben.launcherruby.ui.settings.SettingsImageController
import com.ruben.launcherruby.ui.settings.SettingsMusicController
import com.ruben.launcherruby.ui.settings.SettingsNavigationPolicy
import com.ruben.launcherruby.ui.settings.SettingsNestedNavigationPolicy
import com.ruben.launcherruby.ui.settings.SettingsObdExportController
import com.ruben.launcherruby.ui.settings.SettingsPermissionAction
import com.ruben.launcherruby.ui.settings.SettingsPermissionCoordinator
import com.ruben.launcherruby.ui.settings.SettingsRoute
import com.ruben.launcherruby.ui.settings.SettingsSection
import com.ruben.launcherruby.ui.settings.SettingsPermissionsController
import com.ruben.launcherruby.ui.settings.SettingsSidebarController
import com.ruben.launcherruby.ui.settings.SettingsTabHostController
import com.ruben.launcherruby.ui.settings.SettingsSystemSectionController
import com.ruben.launcherruby.ui.settings.SettingsTeardownCoordinator
import com.ruben.launcherruby.ui.settings.SettingsUiStyler
import com.ruben.launcherruby.ui.settings.SettingsUserController
import com.ruben.launcherruby.ui.settings.SettingsResetController
import com.ruben.launcherruby.ui.settings.SettingsWifiController
import com.ruben.launcherruby.ui.settings.tweaks.SettingsAndroidTweaksController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import androidx.lifecycle.ViewModelProvider
import com.ruben.launcherruby.features.spotify.SpotifyServices
import com.ruben.launcherruby.ui.settings.SettingsSpotifyController
import com.ruben.launcherruby.ui.settings.SettingsSpotifyViewModel
import java.lang.ref.WeakReference

/** Settings composition root and Android framework owner. */
class SettingsActivity : AppCompatActivity() {

    private var ultimaSeccion = SettingsNavigationPolicy.DEFAULT.section.key
    private var ultimoTab = SettingsNavigationPolicy.DEFAULT.tab
    private var hadSpotifyViewModel = false
    private var hasResumedOnce = false

    private lateinit var binding: ActivitySettingsBinding

    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private val drivingActionGuard by lazy { DrivingActionGuard(this) }
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.storage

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
    private val settingsHealthActionsControllerDelegate = lazy {
        SettingsHealthActionsController(this, profilePrefs, openObd = { mostrarSeccionConnections("obd") }) {
            // The preset changes values represented by these cached, currently hidden tabs.
            listOf("theme_dash", "appearance_theme", "appearance_effects", "appearance_theme_choices", "appearance_effects_dashboard",
                "appearance_music_visual", "feat_aut", "feat_gen", "functions_music_playback")
                .forEach(tabHostController::invalidate)
        }
    }
    private val settingsHealthActionsController by settingsHealthActionsControllerDelegate
    private val settingsHealthStatusController by lazy {
        SettingsHealthStatusController(this, prefs, profilePrefs, settingsHealthActionsController)
    }
    private val settingsAndroidTweaksControllerDelegate = lazy {
        SettingsAndroidTweaksController(this, prefs, ::mostrarPopupInfo)
    }
    private val settingsAndroidTweaksController by settingsAndroidTweaksControllerDelegate
    private val settingsPermissionsController by lazy {
        SettingsPermissionsController(this, profilePrefs)
    }
    private val settingsAppSelectorControllerDelegate = lazy {
        SettingsAppSelectorController(this, profilePrefs, lifecycleScope, DispatcherProvider.telemetry)
    }
    private val settingsAppSelectorController by settingsAppSelectorControllerDelegate
    private val settingsMusicControllerDelegate = lazy {
        SettingsMusicController(this, profilePrefs, ::actualizarEstadoBoton, ::mostrarPopupInfo)
    }
    private val settingsMusicController by settingsMusicControllerDelegate
    private val settingsSpotifyControllerDelegate = lazy {
        val model = ViewModelProvider(this, SettingsSpotifyViewModel.Factory(SpotifyServices.get(applicationContext).accounts, applicationContext))
            .get(SettingsSpotifyViewModel::class.java)
        SettingsSpotifyController(this, profilePrefs, lifecycleScope, model, drivingActionGuard)
    }
    private val settingsSpotifyController by settingsSpotifyControllerDelegate
    private val settingsWifiControllerDelegate = lazy {
        SettingsWifiController(this, ::actualizarEstadoBoton)
    }
    private val settingsWifiController by settingsWifiControllerDelegate
    private val obdPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    private var pendingOtaExport: String? = null
    private val otaDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        val sha256 = pendingOtaExport
        pendingOtaExport = null
        if (uri != null && sha256 != null) lifecycleScope.launch {
            val message = try {
                com.ruben.launcherruby.core.updater.OtaUpdater.exportVerifiedApk(applicationContext, sha256, uri)
                getString(R.string.settings_update_save_apk_done)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                getString(R.string.settings_update_save_apk_failed)
            }
            AlertUtils.show(this@SettingsActivity, message)
        }
    }

    private fun chooseOtaExportDestination(sha256: String, name: String) {
        if (pendingOtaExport != null) return
        pendingOtaExport = sha256
        try {
            otaDocumentLauncher.launch(name)
        } catch (_: android.content.ActivityNotFoundException) {
            pendingOtaExport = null
            AlertUtils.show(this, getString(R.string.settings_update_save_apk_failed))
        }
    }

    private val obdDocumentLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        settingsObdExportController.onDocumentCreated(uri)
    }
    private val settingsObdExportControllerDelegate = lazy {
        SettingsObdExportController(this, DispatcherProvider.io) { fileName ->
            obdDocumentLauncher.launch(fileName)
        }
    }
    private val settingsObdExportController: SettingsObdExportController by settingsObdExportControllerDelegate
    private val settingsObdControllerDelegate = lazy {
        SettingsObdController(this, settingsUiStyler,
            requestPermissions = { obdPermissions.launch(it) },
            export = settingsObdExportController::export,
            drivingActionGuard = drivingActionGuard)
    }
    private val settingsObdController by settingsObdControllerDelegate

    private val settingsImageControllerDelegate = lazy {
        SettingsImageController(
            this,
            profilePrefs,
            lifecycleScope,
            ioDispatcher,
            ::isDestroyed,
            onWallpaperSaved = {
                settingsAppearanceSectionController.onWallpaperSaved()
            }
        )
    }
    private val settingsImageController: SettingsImageController by settingsImageControllerDelegate
    private val settingsUiStyler by lazy {
        SettingsUiStyler(this, profilePrefs)
    }
    private val tabHostController by lazy {
        SettingsTabHostController(this, profilePrefs, settingsUiStyler)
    }
    private val sidebarControllerDelegate = lazy {
        SettingsSidebarController(binding, profilePrefs)
    }
    private val sidebarController by sidebarControllerDelegate
    private val settingsUserController by lazy {
        SettingsUserController(
            this,
            prefs,
            profilePrefs,
            settingsImageController::loadImageAsync,
            settingsUiStyler::dp,
            scope = lifecycleScope,
            lifecycleOwner = this,
            drivingActionGuard = drivingActionGuard,
            onOpenProfileAdmin = {
                drivingActionGuard.runWhenStationary {
                    profileAdminLauncher.launch(Intent(this, AdminActivity::class.java))
                }
            }
        )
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
    private val settingsGpsControllerDelegate = lazy {
        com.ruben.launcherruby.ui.settings.SettingsGpsController(
            this,
            profilePrefs,
            ::actualizarEstadoBoton
        )
    }
    private val settingsGpsController by settingsGpsControllerDelegate
    private val settingsThemeController by lazy {
        com.ruben.launcherruby.ui.settings.SettingsThemeController(
            this,
            profilePrefs,
            settingsUiStyler,
            binding.animatedBackground,
            ::applySettingsVisualTheme,
            ::aplicarModoMovimientoSettings
        )
    }
    private val settingsGeneralControllerDelegate = lazy {
        com.ruben.launcherruby.ui.settings.SettingsGeneralController(
            this,
            ::ejecutarReboot,
            ::restablecerConfig,
            ::finishAffinity,
            obtenerVersion(),
            drivingActionGuard,
            settingsUiStyler,
            chooseOtaExportDestination = ::chooseOtaExportDestination
        )
    }
    private val settingsGeneralController by settingsGeneralControllerDelegate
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
            imageController = settingsImageController,
            pickWallpaper = pickWallpaper,
            displayController = settingsDisplayController,
            musicController = settingsMusicController,
            styler = settingsUiStyler,
            updateTab = settingsUiStyler::applySectionTabState,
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
            spotifyController = { settingsSpotifyController },
            gpsController = settingsGpsController,
            styler = settingsUiStyler,
            updateTab = settingsUiStyler::applySectionTabState,
            updateButton = ::actualizarEstadoBoton,
            onTabChanged = { ultimoTab = it }
        )
    }
    private val settingsFunctionsSectionController by settingsFunctionsSectionControllerDelegate
    private val settingsConnectionsSectionControllerDelegate = lazy {
        SettingsConnectionsSectionController(
            activity = this,
            rootContainer = binding.contenidoSettings,
            tabHost = tabHostController,
            generalController = settingsGeneralController,
            wifiController = settingsWifiController,
            obdController = settingsObdController,
            styler = settingsUiStyler,
            updateTab = settingsUiStyler::applySectionTabState,
            onTabChanged = { ultimoTab = it }
        )
    }
    private val settingsConnectionsSectionController by settingsConnectionsSectionControllerDelegate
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
            updateTab = settingsUiStyler::applySectionTabState,
            onTabChanged = { ultimoTab = it }
        )
    }
    private val settingsTeardownCoordinator = SettingsTeardownCoordinator()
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

        private const val REQ_CAN_LOG_WRITE_STORAGE   = 2010
    }

    /**
     * Helper unificado para actualizar botones de selección (Segmented Controls).
     * Garantiza el contraste (Texto Negro sobre Fondo Blanco) y la opacidad.
     */
    private fun actualizarEstadoBoton(btn: TextView?, seleccionado: Boolean) {
        btn?.let { settingsUiStyler.applySegmentOptionState(it, seleccionado) }
    }

    // ── Activity Results ──────────────────────────────────────────────────

    private val pickWallpaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            settingsImageController.processSelectedWallpaper(
                it,
                settingsImageController.profileImageName("wallpaper_custom.jpg")
            )
        }
    }

    private val pickCanLogFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            DiagnosticLogStorage.setExportFolder(applicationContext, uri)
            tabHostController.invalidate("advanced_logs")
            mostrarSeccionAdvanced("logs")
        }.onFailure {
            AlertUtils.show(this, "No se pudo guardar el acceso a la carpeta")
        }
    }

    private val profileAdminLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            tabHostController.invalidate("user_profile")
            if (ultimaSeccion == SettingsSection.USER.key) {
                mostrarSeccionUser()
            }
        }

    private fun elegirCarpetaCanLog() {
        pickCanLogFolder.launch(null)
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("seccion", ultimaSeccion)
        outState.putString("tab",     ultimoTab)
        outState.putString("nested_tab", currentNestedTab())
        outState.putString("permission_action", permissionCoordinator.pendingAction()?.name)
        outState.putString("ota_export", pendingOtaExport)
        if (settingsObdExportControllerDelegate.isInitialized()) {
            outState.putString("obd_export", settingsObdExportController.pendingTrace())
            outState.putBoolean("obd_export_picker_pending", settingsObdExportController.pickerPending())
        }
        outState.putBoolean("has_spotify_vm", hadSpotifyViewModel || settingsSpotifyControllerDelegate.isInitialized())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingOtaExport = savedInstanceState?.getString("ota_export")
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.attachFrames(this, "Settings")
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.animatedBackground.pausarAnimador()
        window.ocultarBarrasSistema()
        sidebarController.bind(
            mapOf(
                SettingsSection.APPEARANCE to { mostrarSeccionAppearance("home") },
                SettingsSection.FUNCTIONS to { mostrarSeccionFunctions("apps") },
                SettingsSection.CONNECTIONS to { mostrarSeccionConnections("wifi") },
                SettingsSection.USER to { mostrarSeccionUser() },
                SettingsSection.SYSTEM to { mostrarSeccionSystem("about") },
                SettingsSection.ADVANCED to { mostrarSeccionAdvanced("status") }
            )
        )
        binding.btnVolverSettings.setOnClickListener { finish() }
        settingsThemeController.applyStoredTheme()
        permissionCoordinator.restore(savedInstanceState?.getString("permission_action"))
        settingsObdExportController.restorePendingTrace(
            savedInstanceState?.getString("obd_export"),
            savedInstanceState?.getBoolean("obd_export_picker_pending") == true
        )
        hadSpotifyViewModel = savedInstanceState?.getBoolean("has_spotify_vm", false) == true

        val route = SettingsNavigationPolicy.restore(
            savedInstanceState?.getString("seccion") ?: intent.getStringExtra("settings_section") ?: ultimaSeccion,
            savedInstanceState?.getString("tab") ?: intent.getStringExtra("settings_tab") ?: ultimoTab
        )
        val nestedTab = SettingsNestedNavigationPolicy.restore(
            route.section,
            route.tab,
            savedInstanceState?.getString("nested_tab")
        )
        mostrarRuta(route, nestedTab)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("settings_section") || intent.hasExtra("settings_tab")) {
            hasResumedOnce = false
            mostrarRuta(SettingsNavigationPolicy.restore(
                intent.getStringExtra("settings_section"), intent.getStringExtra("settings_tab")
            ), null)
        }
    }

    private fun mostrarRuta(route: SettingsRoute, nestedTab: String?) {
        when (route.section) {
            SettingsSection.APPEARANCE -> mostrarSeccionAppearance(route.tab, nestedTab)
            SettingsSection.FUNCTIONS -> mostrarSeccionFunctions(route.tab)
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
        else -> null
    }

    override fun onResume() {
        super.onResume()
        enPrimerPlano = true
        window.ocultarBarrasSistema()
        if (settingsSpotifyControllerDelegate.isInitialized() || hadSpotifyViewModel) {
            ViewModelProvider(
                this,
                SettingsSpotifyViewModel.Factory(SpotifyServices.get(applicationContext).accounts, applicationContext)
            )[SettingsSpotifyViewModel::class.java].onSettingsResumed()
        }
        settingsDisplayController.applyStoredBrightness()
        settingsDisplayController.applyKeepScreenOn()
        settingsThemeController.applyStoredTheme()
        aplicarModoMovimientoSettings()

        if (hasResumedOnce) {
            if (ultimaSeccion == SettingsSection.FUNCTIONS.key && ultimoTab in setOf("apps", "automation")) {
                mostrarSeccionFunctions(ultimoTab)
            }

            // Refrescar la pestaña de permisos si estamos en ella
            if (ultimaSeccion == SettingsSection.SYSTEM.key && ultimoTab == "permissions") {
                tabHostController.invalidate("gen_permisos")
                mostrarSeccionSystem(ultimoTab)
            }
            if (ultimaSeccion == SettingsSection.ADVANCED.key && ultimoTab == "tweaks") {
                settingsAndroidTweaksController.refresh()
            }
            settingsGpsController.refreshFreeformAccessibilityStatus()
        }
        if (ultimaSeccion == SettingsSection.CONNECTIONS.key &&
            settingsConnectionsSectionControllerDelegate.isInitialized()
        ) {
            settingsConnectionsSectionController.onResume()
        }
        hasResumedOnce = true
    }

    override fun onPause() {
        enPrimerPlano = false
        binding.animatedBackground.pausarAnimador()
        if (settingsSpotifyControllerDelegate.isInitialized()) settingsSpotifyControllerDelegate.value.onPause()
        if (settingsGeneralControllerDelegate.isInitialized()) {
            settingsGeneralControllerDelegate.value.cancelErrorRequests()
            settingsGeneralControllerDelegate.value.cancelInstallRequest()
        }
        if (ultimaSeccion == SettingsSection.CONNECTIONS.key &&
            settingsConnectionsSectionControllerDelegate.isInitialized()
        ) {
            settingsConnectionsSectionController.onPause()
        }
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            com.ruben.launcherruby.ui.settings.SettingsDashboardPreviews.clearCache()
        }
    }

    override fun onDestroy() {
        try {
            if (isFinishing) {
                com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions.cancelIfAwaitingPermission()
            }
            val failure = settingsTeardownCoordinator.run(
                releaseTransientUi = {
                    binding.btnVolverSettings.setOnClickListener(null)
                    try {
                        dialogoActivo?.dismiss()
                    } finally {
                        dialogoActivo = null
                    }
                },
                releaseControllers = listOf(
                    { drivingActionGuard.close() },
                    { if (settingsSpotifyControllerDelegate.isInitialized()) settingsSpotifyControllerDelegate.value.close() },
                    // FIX-AUDIT-4: cerrar diálogos modales que viven en controllers para no
                    // filtrar ventanas si la Activity se destruye/recrea con uno abierto.
                    {
                        if (settingsGeneralControllerDelegate.isInitialized()) {
                            settingsGeneralControllerDelegate.value.dismissDialogs()
                        }
                    },
                    {
                        if (settingsMusicControllerDelegate.isInitialized()) {
                            settingsMusicControllerDelegate.value.dismissDialogs()
                        }
                    },
                    {
                        if (settingsAppSelectorControllerDelegate.isInitialized()) {
                            settingsAppSelectorControllerDelegate.value.dismissDialogs()
                        }
                    },
                    {
                        if (settingsHealthActionsControllerDelegate.isInitialized()) {
                            settingsHealthActionsControllerDelegate.value.dismissDialogs()
                        }
                    },
                    {
                        if (settingsGpsControllerDelegate.isInitialized()) {
                            settingsGpsControllerDelegate.value.dismissDialogs()
                        }
                    },
                    {
                        if (settingsImageControllerDelegate.isInitialized()) {
                            settingsImageControllerDelegate.value.clear()
                        }
                    },
                    {
                        if (settingsAndroidTweaksControllerDelegate.isInitialized()) {
                            settingsAndroidTweaksControllerDelegate.value.unbind()
                        }
                    },
                    {
                        if (settingsConnectionsSectionControllerDelegate.isInitialized()) {
                            settingsConnectionsSectionController.clear()
                        }
                    },
                    {
                        if (settingsWifiControllerDelegate.isInitialized()) {
                            settingsWifiControllerDelegate.value.destroy()
                        }
                    },
                    {
                        if (sidebarControllerDelegate.isInitialized()) {
                            sidebarController.clear()
                        }
                    }
                ),
                clearTabs = {
                    tabHostController.clear()
                    binding.contenidoSettings.removeAllViews()
                }
            )
            if (failure != null) {
                android.util.Log.e("Settings", "Settings teardown failed", failure)
            }
        } finally {
            super.onDestroy()
        }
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
        tabHostController.refreshThemeIfChanged()
        if (ultimaSeccion == SettingsSection.USER.key) {
            settingsUserController.refreshTheme()
        }
        if (settingsWifiControllerDelegate.isInitialized()) {
            settingsWifiController.refreshTheme()
        }
        if (settingsObdControllerDelegate.isInitialized()) {
            settingsObdController.refreshTheme()
        }
        // The shared contrast pass may adjust tab content, so restore Spotify's
        // full-color themed resource after styling when its controller is already bound.
        if (settingsSpotifyControllerDelegate.isInitialized()) {
            settingsSpotifyController.refreshTheme()
        }
        if (enPrimerPlano) {
            aplicarModoMovimientoSettings()
        }
    }

    private fun limpiarRecursosSeccionActual() {
        if (settingsGeneralControllerDelegate.isInitialized()) {
            settingsGeneralControllerDelegate.value.onErrorViewerHidden()
            settingsGeneralControllerDelegate.value.cancelInstallRequest()
        }
        tabHostController.cancelActiveJob()
        if (ultimaSeccion != "connections") return
        if (settingsConnectionsSectionControllerDelegate.isInitialized()) {
            settingsConnectionsSectionController.clear()
        } else if (settingsWifiControllerDelegate.isInitialized()) {
            settingsWifiController.pauseSection()
            tabHostController.invalidate("conn_wifi")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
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

    // ── SECCIÓN: USER ─────────────────────────────────────────────────────

    private fun mostrarSeccionUser() {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.USER.key
        ultimoTab = "profile"
        sidebarController.select(SettingsSection.USER)
        mostrarTab(
            binding.contenidoSettings,
            "user_profile",
            R.layout.tab_user_profile,
            onShow = { view ->
                settingsUserController.bind(TabUserProfileBinding.bind(view))
                null
            },
            init = {}
        )
    }

    // ── SECCIÓN: APARIENCIA ───────────────────────────────────────────────

    private fun mostrarSeccionAppearance(tabInicial: String, nestedTab: String? = null) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.APPEARANCE.key
        sidebarController.select(SettingsSection.APPEARANCE)
        settingsAppearanceSectionController.show(tabInicial, nestedTab)
    }

    private fun aplicarModoMovimientoSettings() {
        val dashboard = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        val style = profilePrefs.dashboardStyle(dashboard)
        if (!settingsUiStyler.isLightThemeActive() && style != "minimal" && MotionSettingsManager.config(profilePrefs).ambient) {
            binding.animatedBackground.reanudarAnimador()
        } else {
            binding.animatedBackground.pausarAnimador()
        }
    }

    // ── SECCIÓN: SISTEMA ──────────────────────────────────────────────────

    private fun mostrarSeccionSystem(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.SYSTEM.key
        sidebarController.select(SettingsSection.SYSTEM)
        settingsSystemSectionController.showSystem(tabInicial)
    }

    private fun obtenerVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" }
        catch (e: Exception) { "1.0" }

    private fun mostrarSeccionAdvanced(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.ADVANCED.key
        sidebarController.select(SettingsSection.ADVANCED)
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
        if (permissionCoordinator.pendingAction() != null) {
            AlertUtils.show(this, "Ya hay una solicitud de permiso en curso")
            return
        }
        lifecycleScope.launch {
            when (com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions.request(
                applicationContext, com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator.Target.STOP_ALL
            )) {
                com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator.Result.REQUEST_PERMISSION ->
                    solicitarPermisoEscritura(SettingsPermissionAction.STOP_LOGS)
                else -> Unit
            }
        }
    }

    private fun solicitarPermisoEscritura(action: SettingsPermissionAction) {
        if (!permissionCoordinator.begin(action)) {
            if (action == SettingsPermissionAction.STOP_LOGS) {
                com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions.cancelIfAwaitingPermission()
            }
            AlertUtils.show(this, "Ya hay una solicitud de permiso en curso")
            return
        }
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            REQ_CAN_LOG_WRITE_STORAGE
        )
    }

    // ── SECCIÓN: CONNECTIONS ──────────────────────────────────────────────

    private fun mostrarSeccionConnections(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.CONNECTIONS.key
        sidebarController.select(SettingsSection.CONNECTIONS)
        settingsConnectionsSectionController.show(tabInicial)
    }

    // ── SECCIÓN: FUNCIONES ────────────────────────────────────────────────

    private fun mostrarSeccionFunctions(tabInicial: String) {
        limpiarRecursosSeccionActual()
        ultimaSeccion = SettingsSection.FUNCTIONS.key
        sidebarController.select(SettingsSection.FUNCTIONS)
        settingsFunctionsSectionController.show(tabInicial)
    }

    /**
     * Popup informativo de solo lectura (botón "ENTENDIDO"). Reutiliza dialog_warning
     * pero con icono de información y sin acción destructiva. Se registra en dialogoActivo
     * para que onDestroy lo cierre y no salte WindowLeaked.
     */
    private fun mostrarPopupInfo(titulo: String, mensaje: String) {
        if (isFinishing || isDestroyed) return
        dialogoActivo?.dismiss()
        val view = layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = LauncherDialogBuilder(this)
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
        if (isFinishing || isDestroyed) return
        dialogoActivo?.dismiss()
        val view = layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = LauncherDialogBuilder(this)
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
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (powerManager == null) {
                AlertUtils.show(this, getString(R.string.settings_reboot_unavailable))
                return
            }
            powerManager.reboot(null)
        } catch (e: Exception) {
            android.util.Log.e("Settings", "Reboot fail: ${e.message}")
            AlertUtils.show(this, getString(R.string.settings_reboot_unavailable))
        }
    }

    private val settingsResetController by lazy {
        SettingsResetController(this, profilePrefs,
            onSuccess = {
                tabHostController.clear()
                AlertUtils.show(this, "Reset ✓")
                startActivity(MainActivity.profileSelectorIntent(this).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
            },
            onFailure = {
                AlertUtils.show(this, "No se pudo completar el restablecimiento. Inténtalo de nuevo.")
            },
            onPartialFailure = {
                AlertUtils.show(this, "Se restablecieron los ajustes, pero no se pudieron desconectar todas las cuentas de Spotify. Inténtalo de nuevo.")
            },
            beforeReset = {
                settingsImageController.cancelWallpaperImport()
                val accounts = com.ruben.launcherruby.features.spotify.SpotifyServices.get(applicationContext).accounts
                var failed = false
                ProfilePrefsManager.PROFILES.forEach {
                    try {
                        accounts.disconnect(it)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    }
                }
                check(!failed) { "Could not disconnect all Spotify accounts" }
            }
        )
    }

    private fun restablecerConfig() = settingsResetController.reset()

    private fun aplicarBrillo(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v.coerceIn(0.1f, 1.0f) }
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, gr: IntArray) {
        super.onRequestPermissionsResult(rc, p, gr)
        if (settingsPermissionsController.onRequestPermissionsResult(rc, p, gr) &&
            ultimaSeccion == SettingsSection.SYSTEM.key && ultimoTab == "permissions") {
            tabHostController.invalidate("gen_permisos")
            mostrarSeccionSystem(ultimoTab)
        }
        if (rc == SettingsMusicController.REQ_RECORD_AUDIO && gr.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            settingsMusicController.onRecordAudioPermissionGranted()
        }
        if (rc == REQ_CAN_LOG_WRITE_STORAGE) {
            val granted = gr.firstOrNull() == PackageManager.PERMISSION_GRANTED
            val action = permissionCoordinator.complete() ?: return
            if (action == SettingsPermissionAction.STOP_LOGS) {
                com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions.permissionResult(granted)
                return
            }
            if (!granted) {
                AlertUtils.show(this, "Permiso denegado. Usa Elegir carpeta para guardar el log.")
                return
            }
            when (action) {
                SettingsPermissionAction.STOP_LOGS -> Unit
                SettingsPermissionAction.EXPORT_DIAGNOSTICS -> settingsCanLogController.exportDiagnostics()
                SettingsPermissionAction.CAPTURE_OEM_LOGCAT -> settingsCanLogController.captureOemLogcat()
            }
        }
    }
}
