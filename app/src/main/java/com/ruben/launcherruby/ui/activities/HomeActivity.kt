package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModelProvider
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.legal.LegalNoticeController
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.MusicUiState
import com.ruben.launcherruby.BlackBirdApplication
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.startup.HomeAutoLaunchController
import com.ruben.launcherruby.ui.home.HomeAppFallbackController
import com.ruben.launcherruby.ui.home.HomeClockFormatter
import com.ruben.launcherruby.ui.home.telemetry.HomeHmiSafetyController
import com.ruben.launcherruby.ui.home.telemetry.HomeNeedleSweepController
import com.ruben.launcherruby.ui.home.telemetry.NeedleSweepReading
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.map.HomeMapStartupGate
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import com.ruben.launcherruby.ui.home.map.HomeRadarRecordDeliveryGate
import com.ruben.launcherruby.ui.home.map.RadarMotionSampleResolver
import com.ruben.launcherruby.ui.home.memory.AndroidHomeMemoryOptimizationBackend
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizer
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizerController
import com.ruben.launcherruby.ui.home.memory.HomeMemoryProtectedPackages
import com.ruben.launcherruby.ui.home.music.HomeMusicAppSelectorController
import com.ruben.launcherruby.ui.home.music.HomeMusicModeControlsController
import com.ruben.launcherruby.ui.home.music.HomeMusicAppIconController
import com.ruben.launcherruby.ui.home.music.HomeNativeRadioPresentationController
import com.ruben.launcherruby.ui.home.music.HomeMusicProgressController
import com.ruben.launcherruby.ui.home.music.HomeMusicStateCoordinator
import com.ruben.launcherruby.ui.home.music.HomeMusicTextController
import com.ruben.launcherruby.ui.home.HomePhoneCardController
import com.ruben.launcherruby.ui.home.music.HomeRadioWaveController
import com.ruben.launcherruby.ui.home.music.HomeMusicUiController
import com.ruben.launcherruby.ui.home.profile.HomeProfileSwitchController
import com.ruben.launcherruby.ui.home.music.NextTrackTextFormatter
import com.ruben.launcherruby.ui.home.music.HomeAlbumArtController
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeMemoryPressurePolicy
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.dashboard.HomePerformanceDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomePerformanceSafetyController
import com.ruben.launcherruby.ui.home.dashboard.AndroidHomePerformanceSafetyRenderer
import com.ruben.launcherruby.ui.home.dashboard.HomeCardDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedSourceCoordinator
import com.ruben.launcherruby.ui.home.theme.HomeNightModeController
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.ui.home.theme.HomeArtworkAccentPolicy
import com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort
import com.ruben.launcherruby.ui.home.theme.HomeThemeMotionController
import com.ruben.launcherruby.ui.home.music.HomeVinylController
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropTransitionPolicy
import com.ruben.launcherruby.ui.home.startup.HomeSecondaryReleaseReason
import com.ruben.launcherruby.ui.home.startup.HomeStagedStartupController
import com.ruben.launcherruby.ui.home.startup.HomeStartupPhasePolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationOwner
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationPolicy
import com.ruben.launcherruby.ui.home.startup.HomeShellPresentationController
import com.ruben.launcherruby.ui.home.startup.HomeStartupOperations
import com.ruben.launcherruby.ui.home.startup.HomeEssentialStartupActions
import com.ruben.launcherruby.ui.home.startup.HomeSecondaryStartupActions
import com.ruben.launcherruby.ui.home.startup.HomeDecorativeStartupActions
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.home.startup.HomeStartupResumePolicy
import com.ruben.launcherruby.ui.home.startup.HomeResumeCoordinator
import com.ruben.launcherruby.ui.home.startup.HomeResumePort
import com.ruben.launcherruby.ui.home.startup.HomeResumeResult
import com.ruben.launcherruby.ui.home.startup.HomeStartupScheduler
import com.ruben.launcherruby.ui.home.startup.StartupOperation
import com.ruben.launcherruby.ui.home.startup.StartupOperationRunner
import com.ruben.launcherruby.ui.home.startup.StartupPermissionFollowUpGate
import com.ruben.launcherruby.ui.home.startup.HomeStartupPermissionsController
import com.ruben.launcherruby.ui.home.startup.StartupPermissionResultPolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupHealthController
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchPolicy
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchTarget
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.home.telemetry.HomeThermalBudgetController
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingPolicy
import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.features.maps.data.RadarRepository
import com.ruben.launcherruby.features.maps.location.SpeedSample
import com.ruben.launcherruby.features.maps.location.SpeedSource
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.MapStartupUiPolicy
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.features.maps.radar.RadarCacheStore
import com.ruben.launcherruby.features.maps.radar.RadarCanonicalizer
import com.ruben.launcherruby.features.maps.radar.RadarRelevancePolicy
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeController
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeDiagnosticGate
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeSnapshot
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.MusicAccessPolicy
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.views.RadioWaveView
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
import com.ruben.launcherruby.ui.home.navigation.HomeNavigationController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/**
 * HomeActivity v5.1 — AC8257 Hardened Edition
 *
 * FIXES v5.1 sobre v5.0:
 *
 *  FIX-STUB-MAP  stubMapView = b.stubMapView estaba comentado (línea 396 original).
 *         Consecuencia: stubMapView era siempre null en modo "card", lo que hacía
 *         que la condición `tipo == "card" && stubMapView != null` fuera siempre
 *         false. El else-branch llamaba inicializarMapaPostLaunch() directamente
 *         con mapInflated = false, devolviendo null como MapView → el MapManager
 *         nunca se creaba → el mapa no cargaba. Esta es la causa principal del
 *         fallo intermitente observado en la pantalla izquierda (negra).
 *         Solución: descomentar la asignación.
 *
 *  FIX-SAVESTATE  MapView requiere 5 callbacks de ciclo de vida:
 *         onCreate, onResume, onPause, onSaveInstanceState, onDestroy.
 *         Faltaba onSaveInstanceState. En el AC8257 con LMK agresivo, si el
 *         proceso muere mientras la Activity está en background y el sistema
 *         intenta restaurarlo, el MapView puede quedar en estado inconsistente
 *         al recrearse (tiles corruptos, cámara reseteada a 0,0).
 *         Solución: añadir override onSaveInstanceState que delega en
 *         mapManager.guardarEstado(outState).
 */
class HomeActivity : AppCompatActivity() {

    // ── Layouts ───────────────────────────────────────────────────────────
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
        class Performance(val b: ActivityHomePerformanceBinding) : Binding()
    }
    private lateinit var ui: Binding
    private val classicUi     get() = (ui as? Binding.Classic)?.b
    private val cardUi        get() = (ui as? Binding.Card)?.b
    private val performanceUi get() = (ui as? Binding.Performance)?.b

    // ── ViewStubs para Instant Launch (v5.0) ──────────────────────────────
    private var mapInflated = false


    // ── Vistas resueltas (paso 1 del troceado: migrándose a HomeViews por grupos) ──
    // Grupos ya migrados: Performance gauges.
    private val views = HomeViews()
    private var graphicsQualityAtLastResume: String? = null
    private var hasResumedGraphicsPresentation = false
    private var artworkDominantColor: Int? = null
    private var artworkVibrantColor: Int? = null
    private var artworkMusicModeAccentColor: Int? = null
    private var activeArtworkSurfaceAccentColor: Int? = null
    private var currentWeatherUiState: WeatherUiState? = null
    private var lastArtworkAccentTheme: String? = null
    private var lastArtworkAccentProfile: String? = null
    private var resumeCoordinatorInProgress = false
    private var prefsRefreshedDuringResume = false
    private var graphicsPresentationInProgress = false
    private var classicDashboard: HomeClassicDashboardController? = null
    private val classicSpeedSource = ClassicSpeedSourceCoordinator()

    // ── Variables Globales ──────────────────────────────────────────────────
    private val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private val profileSessionCoordinator by lazy {
        ProfileSessionCoordinator(SharedPreferencesProfileSessionStore(prefs))
    }
    private val resumeCoordinator by lazy(LazyThreadSafetyMode.NONE) {
        HomeResumeCoordinator(object : HomeResumePort {
            override fun isHostAvailable() = !isFinishing && !isDestroyed && ::ui.isInitialized
            override fun cancelPendingReturn() = autoLaunchController.cancelPendingReturn()
            override fun synchronizeActivityProfile() { profilePrefs.activeProfile }
            override fun hasDashboardChanged() = profilePrefs.getString(
                Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO
            ) != dashboardActual
            override fun synchronizeManagerProfile() { viewModel.synchronizeActiveProfile() }
            override fun registerTelemetry() = viewModel.registrarTelemetria()
            override fun resumeMode() = HomeStartupResumePolicy.resolve(
                isSettled = stagedStartupController.isSettled,
                essentialsCompleted = stagedStartupController.hasCompletedEssentials,
                secondaryCompleted = stagedStartupController.hasCompletedSecondary
            )
            override fun readReverseState(): Boolean =
                com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive.also {
                    ultimoReverseActive = it
                }
            override fun beginResume() {
                classicDashboard?.resume()
                stagedStartupController.onResumed()
            }
            override fun resumeMap() { mapManager?.reanudar() }
            override fun restoreEssentials() = restoreStartupEssentialsState()
            override fun restoreSecondary() = restoreStartupSecondaryState()
            override fun applyWarmPresentation() = applyWarmResumeState()
            override fun refreshTelemetrySource() = viewModel.carManager.refreshTelemetrySource()
            override fun refreshPreferences() = refreshFunctionalHomeState()
            override fun applyTheme() = themeMotionController.applyTheme(prefsCache.uiTheme)
            override fun notifyAlbumProfile() = albumArtController.onActiveProfileChanged()
            override fun resumeAlbum() {
                // Apply the base accent before the cached album palette can restore its colors.
                applyThemeAccents()
                albumArtController.onResume()
            }
            override fun reapplyAlbum() = albumArtController.reaplicarFondoMusicalActual()
            override fun suppressForReverse() = aplicarEstadoMarchaAtras(true)
            override fun onFailure(operation: String, error: Exception) {
                PerfProbe.mark("Home.resume.$operation.failed:${error.javaClass.simpleName}")
                Log.e("HomeActivity", "Home resume $operation failed", error)
            }
        })
    }
    private val clockFormatter by lazy { HomeClockFormatter() }
    private val autoLaunchController by lazy {
        HomeAutoLaunchController(
            applicationContext,
            profilePrefs,
            lifecycleScope,
            isActivityUnavailable = { isDestroyed || isFinishing },
            isPackagePlaybackActive = musicManager::isPackagePlaybackActive,
            isAlreadyPlaying = { pkg ->
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                musicManager.isPackagePlayingOrActive(pkg, audioManager?.isMusicActive == true)
            },
            tryResumeInBackground = { pkg ->
                musicManager.tryResumePackageInBackground(pkg)
            },
            onPackageLaunched = { pkg -> musicManager.markStartupAutoLaunch(pkg) },
            // No lanzar apps de arranque encima de otra app (p.ej. Ajustes): solo con Home visible.
            isLauncherForeground = {
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            },
            // No devolver al dashboard mientras el usuario está en los Ajustes del launcher.
            isUserBusyInSettings = { SettingsActivity.enPrimerPlano }
        )
    }
    private val musicManager: MusicManager get() = viewModel.musicManager
    private val viewModel: HomeViewModel by lazy {
        ViewModelProvider(this)[HomeViewModel::class.java]
    }
    private var mapManager: MapManager? = null
    private var radarRuntimeController: RadarRuntimeController? = null
    private val radarRecordDeliveryGate = HomeRadarRecordDeliveryGate()
    private val mapPresentationController = HomeMapPresentationController()
    private val navigationController = HomeNavigationController()
    private var mapFirstFrameReached = false
    private var mapInitializationPending = false
    private var startupPresentationOwner = HomeStartupPresentationOwner.SHELL
    private var pendingMapSavedState: Bundle? = null
    private val startupPermissionFollowUpGate = StartupPermissionFollowUpGate()
    private val stagedStartupController by lazy(LazyThreadSafetyMode.NONE) {
        HomeStagedStartupController(
            scheduler = object : HomeStartupScheduler {
                override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
                    window.decorView.postOnAnimationDelayed(runnable, delayMs)
                }

                override fun remove(runnable: Runnable) {
                    window.decorView.removeCallbacks(runnable)
                }

                override fun nowMs(): Long = SystemClock.elapsedRealtime()
            },
            canRun = {
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    !isFinishing && !isDestroyed
            },
            runEssentials = ::runStartupEssentials,
            runSecondary = ::runStartupSecondary,
            runPermissions = ::runStartupPermissions,
            runDecorative = ::runStartupDecorative,
            onStageFailed = { stage, error ->
                PerfProbe.mark(
                    "Home.startup.${stage.name.lowercase()}.failed:" +
                        error.javaClass.simpleName
                )
                Log.e("HomeActivity", "Startup stage $stage failed", error)
            },
            onCompleted = {
                PerfProbe.startupMilestone(StartupMilestone.POST_FRAME_WORK_READY)
                PerfProbe.mark("Home.startup.complete")
            }
        )
    }
    private val startupOperationRunner = StartupOperationRunner { name, error ->
        PerfProbe.mark(
            "Home.startup.operation.failed:$name:${error.javaClass.simpleName}"
        )
        Log.e("HomeActivity", "Startup operation $name failed", error)
    }
    private val startupOperations = HomeStartupOperations(startupOperationRunner)
    private val shellPresentationController by lazy(LazyThreadSafetyMode.NONE) {
        HomeShellPresentationController(
            refreshPreferences = prefsCache::refresh,
            rebuildAccentViews = { accentViews = buildAccentViews() },
            applyStaticTheme = {
                themeMotionController.applyTheme(
                    theme = prefsCache.uiTheme,
                    applyMotion = false,
                    reason = HomeThemeApplyReason.COLD_SHELL
                )
            },
            applyStaticProfile = ::applyStaticProfileState
        )
    }
    private val mapInitializationRunnable = Runnable { initializePendingMapIfSafe() }
    private val postMapStartupRunnable = Runnable {
        stagedStartupController.onMapSubmitted()
        mapInitializationRunnable.run()
    }

    // ── Estado interno y Caché de UI (v4.4 Efficiency) ─────────────────────
    private var cacheUltimasRpm:      String? = null
    private var cacheUltimoColorBordeRpm: Int? = null
    private var cacheUltimoReloj:     String? = null
    // Rendering del dashboard "performance" (gauges + textos de estado). Null salvo
    // cuando el binding activo es Performance. Ver HomePerformanceDashboardController.
    private var perfDashboard: HomePerformanceDashboardController? = null
    private var cardDashboard: HomeCardDashboardController? = null
    private val tripComputer = com.ruben.launcherruby.ui.home.telemetry.TripComputer()
    // Cruise panel (mini-player de música del modo safety en Performance). Null salvo
    // cuando el binding activo es Performance. Ver HomeCruisePanelController.
    private var cruisePanel: com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController? = null
    private var pendingCanToPerfAfterPermission = false
    private var pendingCombinedStopAfterPermission = false
    private var diagnosticHomeToken = 0L
    private var logHandoffInProgress = false
    private val musicControlsLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private val musicLayoutLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private val performanceSafetyController by lazy(LazyThreadSafetyMode.NONE) {
        HomePerformanceSafetyController(
            renderer = AndroidHomePerformanceSafetyRenderer(
                performanceBinding = { performanceUi },
                views = views,
                cardDashboard = { cardDashboard },
                cruisePanel = { cruisePanel }
            ),
            isPerformanceActive = { PerfProbe.isActive },
            isFpsActive = { FrameMetricsLogger.isActive },
            combinedPhase = { CombinedDiagnosticRecording.state.value.phase.name.takeUnless { it == "IDLE" } }
        )
    }

    private val nightModeController by lazy(LazyThreadSafetyMode.NONE) {
        HomeNightModeController(
            currentHour = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
            nightStartHour = {
                profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21).coerceIn(0, 23)
            },
            nightEndHour = {
                profilePrefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7).coerceIn(0, 23)
            },
            applyHeadlightTheme = { /* Desacoplado: las luces automáticas/DRL no deben forzar tema Dark */ },
            applyMapNight = { night -> mapManager?.setModoNoche(night) },
            applyModeAlpha = { alpha -> views.btnModoNoche?.alpha = alpha }
        )
    }

    private val musicAppSelectorController by lazy {
        // FIX BUG 4: profilePrefs compartido — evita 3 instancias de ProfilePrefsManager
        HomeMusicAppSelectorController(this, lifecycleScope, musicManager, profilePrefs)
    }
    private val appFallbackController by lazy {
        // FIX BUG 4: profilePrefs compartido
        HomeAppFallbackController(this, lifecycleScope, profilePrefs)
    }
    private val hmiSafetyController by lazy {
        HomeHmiSafetyController(
            this,
            lifecycleScope,
            updateThermalPerformance = ::actualizarEstadoTermicoPerformance
        )
    }
    // Presupuesto térmico/movimiento extraído de esta Activity (refactor 2026-07-06).
    // Las lambdas conservan EXACTAMENTE los efectos previos sobre views/controllers.
    private val thermalBudgetController by lazy {
        HomeThermalBudgetController(
            renderStatus = { texto, hot, tempC ->
                performanceUi?.txtThermalStatusPerf?.text = texto
                performanceUi?.txtThermalStatusPerf?.setTextColor(
                    if (hot) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
                )
                // Espejo en la tarjeta de estado del cruise panel (misma info, sin cambiar de dashboard).
                performanceUi?.txtThermalStatusCruise?.text = texto
                performanceUi?.txtThermalStatusCruise?.setTextColor(
                    if (hot) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
                )
                views.txtThermalWarningGlobal?.visibility = if (hot) View.VISIBLE else View.GONE
                views.txtThermalWarningGlobal?.text =
                    if (hot) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
            },
            aplicarNivelesTermicos = { level ->
                vinylController.setThermalLevel(level)
                updateMiniEqualizerMotion()
                radioWaveController.setThermalLevel(level)
                // THERMAL-CAM: cámara del mapa calmada (~5 Hz, umbral mayor) desde WARM.
                mapManager?.setCamaraCalmada(level != ThermalLevel.NORMAL)
                if (level == ThermalLevel.HOT) {
                    views.phoneAnimatedBackground?.pausarAnimador()
                }
                phoneCardController.onMotionPolicyChanged()
            },
            calmarDecoraciones = {
                updateMiniEqualizerMotion()
                vinylController.onMotionPolicyChanged()
                albumArtController.reevaluateBackdropTransition()
                views.animatedBackground?.pausarAnimador()
                views.phoneAnimatedBackground?.pausarAnimador()
                radioWaveController.ocultar()
                // FIX-RIPPLE-HMI: el ripple INFINITE de radares también es motion decorativo.
                mapManager?.setAnimacionesDecorativas(false)
            },
            restaurarPreferenciaMovimiento = themeMotionController::applyMotionPreference,
            refrescarDecoracionesMusica = {
                vinylController.onPreferenceChanged()
            },
            isReverseActive = { ultimoReverseActive == true },
            reduceMotionWhileDriving = { prefsCache.reduceMotionWhileDriving }
        )
    }
    // Fusión GPS+velocidad del mapa (P1 fix-time + P2 ticker de dead-reckoning).
    // El flag se relee en caliente vía prefsCache (refresh en onResume) → el toggle de
    // Settings aplica sin reiniciar. OFF (default) ⇒ passthrough exacto.
    private val mapFusionController by lazy {
        HomeMapFusionController(
            isFusionEnabled = { prefsCache.mapFusionOn },
            vehicleSpeedSample = {
                viewModel.carManager.resolvedSpeedSnapshot()?.let { snapshot ->
                    SpeedSample(
                        speedMps = snapshot.speedKmh / 3.6f,
                        source = SpeedSource.CAN,
                        sampledAtMs = snapshot.sampledAtMs
                    )
                }
            },
            isReverse = { ultimoReverseActive == true },
            applyRealLocation = { loc ->
                forwardRadarLocation(loc)
                nightModeController.onLocation(loc)
                mapManager?.actualizarPosicion(loc)
            },
            applyPredictedLocation = { loc ->
                forwardRadarLocation(loc)
                mapManager?.actualizarPosicion(loc)
            }
        )
    }
    private val locationStatusController by lazy {
        HomeLocationStatusController(
            this,
            prefs,
            lifecycleScope,
            isActivityDestroyed = { isDestroyed || isFinishing },
            updateSpeedText = {
                classicSpeedSource.onGps(it).let { update ->
                    if (update.shouldRender) classicDashboard?.renderSpeed(update.speedKmh)
                }
                views.txtVelocidad?.text = it
            },
            updateMapPosition = { loc ->
                mapFusionController.onGpsLocation(loc)
                if (loc.hasBearing()) {
                    classicDashboard?.renderBearing(loc.bearing)
                }
            },
            updateWeatherPosition = { viewModel.weatherManager.actualizarPosicionGps(it) },
            updateGnssQuality = mapFusionController::onGnssQualityChanged,
            onFixExpired = { MapSafetyState.setRadarPositionFresh(false) },
            updateGnssSignal = { classicDashboard?.onGnssSignal(it) },
            updateHomeGpsStatus = mapPresentationController::updateGpsStatus
        )
    }
    private val musicUiController by lazy { HomeMusicUiController() }
    private val musicTextController by lazy { HomeMusicTextController() }
    private val memoryOptimizerController by lazy {
        val optimizer = HomeMemoryOptimizer(
            AndroidHomeMemoryOptimizationBackend(applicationContext)
        )
        HomeMemoryOptimizerController(
            scope = lifecycleScope,
            optimizeAction = optimizer::optimize,
            protectedPackages = ::memoryOptimizationProtectedPackages,
            inactivityOption = {
                prefs.getSafeString(Prefs.Key.MEMORY_INACTIVITY, Prefs.Default.MEMORY_INACTIVITY)
            },
            beforeOptimize = AppIconCache::trim,
            feedback = { message -> AlertUtils.show(applicationContext, message) }
        )
    }
    private val profileSwitchController by lazy {
        HomeProfileSwitchController(
            activity = this,
            profilePrefs = profilePrefs,
            sessionCoordinator = profileSessionCoordinator,
            scope = lifecycleScope
        )
    }
    private val musicProgressController: HomeMusicProgressController by lazy {
        HomeMusicProgressController(
            views = views,
            scope = lifecycleScope,
            musicManager = musicManager,
            progressStyle = { prefsCache.musicProgressStyle },
            currentState = { musicStateCoordinator.currentState },
            lastTimestamp = { musicStateCoordinator.lastTimestampMs },
            isActivityGone = { isDestroyed || isFinishing }
        )
    }
    private val musicModeControlsController by lazy {
        HomeMusicModeControlsController(views)
    }
    private val musicAppIconController by lazy {
        HomeMusicAppIconController(
            scope = lifecycleScope,
            context = applicationContext,
            views = views,
            onDefaultIconRendered = {
                themeMotionController.applyTheme(prefsCache.uiTheme)
                albumArtController.reaplicarFondoMusicalActual()
            }
        )
    }
    private val nativeRadioPresentationController by lazy {
        HomeNativeRadioPresentationController(
            views = views,
            density = resources.displayMetrics.density,
            isCard = { ui is Binding.Card }
        )
    }
    private val radioWaveController by lazy {
        HomeRadioWaveController(
            views = views,
            scope = lifecycleScope,
            musicManager = musicManager,
            waveMode = { prefsCache.waveMode },
            environment = ::radioWaveEnvironment,
            hasAudioPermission = {
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            },
            audioSessionId = { musicManager.getAudioSessionId() },
            requestAudioPermissionOnce = {
                if (
                    startupPermissionFollowUpGate.canRequestAudioPermission() &&
                    !prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)
                ) {
                    prefs.edit { putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true) }
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
                }
            }
        )
    }
    private fun radioWaveEnvironment(): HomeRadioWaveController.Environment = HomeRadioWaveController.Environment(
        hostAvailable = !isFinishing && !isDestroyed,
        startupMotionAllowed = isStartupMotionAllowed(),
        suppressedBySpeed = thermalBudgetController.motionSuppressedBySpeed,
        reverseActive = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
    )

    private val phoneCardController: HomePhoneCardController by lazy {
        HomePhoneCardController(
            phoneWidgetProvider = { views.phoneWidget },
            musicWidgetProvider = { views.musicWidget },
            animatedBgProvider = { views.phoneAnimatedBackground },
            statusProvider = { views.txtPhoneStatus },
            primaryProvider = { views.txtPhonePrimary },
            secondaryProvider = { views.txtPhoneSecondary },
            themeNameProvider = { prefsCache.uiTheme },
            motionAmbientProvider = {
                isStartupMotionAllowed() &&
                    prefsCache.motion.ambient &&
                    !JancarMcuEventMonitor.state.value.reverseActive
            },
            thermalLevelProvider = { LauncherEventBus.health.value.thermalLevel },
            motionSuppressedBySpeedProvider = {
                thermalBudgetController.motionSuppressedBySpeed
            },
            onVisibilityChanged = { publishFrameMetricsSection() },
            isHostAlive = { !isFinishing && !isDestroyed }
        )
    }
    private val startupPermissionsController by lazy {
        HomeStartupPermissionsController(this, prefs) { result ->
            iniciarGPS()
            actualizarIconosEstado()
            startupPermissionFollowUpGate.onPermissionResult(result)
            val allowsFollowUp = StartupPermissionResultPolicy.allowsFollowUpPrompt(result)
            if (isStartupMotionAllowed()) {
                radioWaveController.gestionar(musicManager.state.value)
            } else {
                radioWaveController.ocultar()
            }
            if (allowsFollowUp) {
                solicitarPermisoSiNecesario()
            }
        }
    }
    private val startupHealthController by lazy {
        HomeStartupHealthController(this, lifecycleScope, musicManager, viewModel.carManager)
    }

    private var dashboardActual:   String? = null
    // FIX-MCU-TRANSITION: solo reaccionar a transiciones de marcha atrás,
    // no a cada emisión de McuState (freno/ACC/keys).
    private var ultimoReverseActive: Boolean? = null
    private var cacheRealTelemetryState: TelemetryUiState? = null
    private val needleSweepController by lazy {
        HomeNeedleSweepController(
            applyValues = ::aplicarValoresSweep,
            currentReading = { cacheRealTelemetryState?.let { NeedleSweepReading(it.rpm, it.speed ?: 0) } },
            isHostDestroyed = { isDestroyed || isFinishing },
            onCompleted = {
                perfDashboard?.invalidateSpeedCache()
                cacheUltimasRpm = null
                cardDashboard?.invalidateTelemetryCache()
                cacheRealTelemetryState?.let {
                    actualizarRpmVisual(it)
                    perfDashboard?.onTelemetry(it)
                } ?: aplicarValoresSweep(0, null)
            }
        )
    }
    // FIX-PREFSCACHE: los ~11 campos cached* (tema, motion, wave, vinyl, formato hora,
    // dynamic background y unidades...) se centralizan en HomePrefsCache.
    // Se rellena en el constructor y se re-lee con refresh() en onResume(); los hot-paths
    // leen prefsCache.* sin tocar disco ni necesitar el fallback `?:` defensivo.
    private val prefsCache by lazy { HomePrefsCache(profilePrefs, prefs) }
    private val vinylController: HomeVinylController by lazy {
        HomeVinylController(
            lifecycleScope   = lifecycleScope,
            prefsCache       = prefsCache,
            cardProvider     = { views.albumCard as? com.google.android.material.card.MaterialCardView },
            stateProvider    = { musicStateCoordinator.currentState },
            timestampProvider = { musicStateCoordinator.lastTimestampMs },
            isActivityDestroyed = { isDestroyed || isFinishing },
            motionAllowed = ::vinylMotionAllowed
        )
    }
    private var miniEqualizerHostResumed = false

    private fun updateMiniEqualizerMotion() {
        val interval = com.ruben.launcherruby.ui.home.music.MiniEqualizerMotionPolicy.intervalMs(
            hostResumed = miniEqualizerHostResumed,
            startupMotionAllowed = isStartupMotionAllowed(),
            ambientMotionEnabled = prefsCache.motion.ambient,
            thermalLevel = thermalBudgetController.level,
            suppressedBySpeed = thermalBudgetController.motionSuppressedBySpeed,
            reverseActive = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
        )
        (views.btnSelectorMusica as? com.ruben.launcherruby.ui.views.MiniEqualizerView)
            ?.setAnimationBudget(interval)
    }

    private fun vinylMotionAllowed(): Boolean =
        isStartupMotionAllowed() &&
            !thermalBudgetController.motionSuppressedBySpeed &&
            !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
    private val albumArtController: HomeAlbumArtController by lazy {
        HomeAlbumArtController(
            context          = this,
            lifecycleScope   = lifecycleScope,
            prefsCache       = prefsCache,
            profilePrefs     = profilePrefs,
            views            = views,
            musicManager     = musicManager,
            vinylController  = vinylController,
            fmTunerActive    = { nativeRadioPresentationController.isActive },
            isActivityDestroyed = { isDestroyed || isFinishing },
            onApplyTheme        = { themeMotionController.applyTheme(prefsCache.uiTheme) },
            onApplyCanvasMode   = themeMotionController::applyCanvasMode,
            onApplyProgressColor = ::aplicarColorProgreso,
            onSyncLeds          = ::sincronizarLedsFisicos,
            accentColor         = ::colorAcentoActual,
            onArtworkThemeColorsChanged = ::onArtworkThemeColorsChanged,
            decorativeEffectsAllowed = ::isStartupMotionAllowed,
            backdropTransitionAllowed = {
                HomeMusicBackdropTransitionPolicy.allowsCrossfade(
                    startupMotionAllowed = isStartupMotionAllowed(),
                    transitionsEnabled = prefsCache.motion.transitions,
                    thermalHot = thermalBudgetController.level == ThermalLevel.HOT,
                    suppressedBySpeed = thermalBudgetController.motionSuppressedBySpeed,
                    reverseActive = ultimoReverseActive == true
                )
            }
        )
    }
    private val themeMotionController: HomeThemeMotionController by lazy(LazyThreadSafetyMode.NONE) {
        HomeThemeMotionController(
            port = AndroidHomeThemeMotionPort(
                scope = lifecycleScope,
                views = views,
                profilePrefs = profilePrefs,
                accentViews = { accentViews },
                classicDashboard = { classicDashboard },
                applyProgressColor = ::aplicarColorProgreso,
                notifyMapThemeChanged = { mapManager?.notificarCambioTemaLauncher() },
                isHostAlive = { !isFinishing && !isDestroyed },
                clearDynamicPaletteAction = { albumArtController.clearDynamicPalette() },
                reevaluateBackdropAction = {
                    albumArtController.reevaluateBackdropTransition()
                },
                phoneMotionAction = {
                    updateMiniEqualizerMotion()
                    phoneCardController.onMotionPolicyChanged()
                    vinylController.onMotionPolicyChanged()
                },
                manageRadioWaveAction = {
                    radioWaveController.gestionar(musicManager.state.value)
                },
                hideRadioWaveAction = { radioWaveController.ocultar() },
                mapDecorativeMotionAction = { mapManager?.setAnimacionesDecorativas(it) }
            ),
            environment = ::themeMotionEnvironment,
            animatedBackgroundEnabled = {
                prefsCache.animatedBgMode != Prefs.BG_MODE_OFF
            },
            isHostAlive = { !isFinishing && !isDestroyed }
        )
    }
    private val musicStateCoordinator by lazy {
        HomeMusicStateCoordinator(
            HomeMusicStateCoordinator.Output(
                updateControls = ::actualizarVisibilidadControles,
                updateNativeRadio = nativeRadioPresentationController::render,
                manageRadioWave = { radioWaveController.gestionar(it) },
                hideRadioWave = { radioWaveController.ocultar() },
                updateAppIcon = { musicAppIconController.render(it.paqueteApp) },
                updateProgress = { musicProgressController.actualizarProgreso(it) },
                updateAnimatedBackground = themeMotionController::updateAnimatedBackground,
                updateModes = ::actualizarShuffleRepeat,
                updateVinyl = { vinylController.onMusicStateChanged(it) },
                updateCruisePanel = { cruisePanel?.onMusicState(it) },
                recordControlsLayout = ::registrarPosicionControles
            )
        )
    }

    private var accentViews: List<View> = emptyList()

    // FIX v3.4.5: Gating de Telemetría.
    private var ultimoUpdateVisualTacho = 0L

    private var modoNocheForzado: String
        get() = nightModeController.mode
        set(value) {
            if (nightModeController.mode == value) return
            nightModeController.setMode(value)
            profilePrefs.putString(Prefs.Key.MODO_NOCHE, value)
        }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PerfProbe.startupMilestone(StartupMilestone.HOME_STARTED)
        if (LegalNoticeController(this).shouldShowOnFirstInstall(prefs)) {
            startActivity(MainActivity.profileSelectorIntent(this))
            finish()
            return
        }
        if (routeSystemEntry(initialCreate = true)) return
        PerfProbe.attachFrames(this, "Home") // PerfProbe (temporary diagnostic)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.binding.start")
        val tipo = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        dashboardActual = tipo

        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )

        ui = when (tipo) {
            "card" -> Binding.Card(ActivityHomeCardBinding.inflate(layoutInflater).also { setContentView(it.root) })
            "performance" -> Binding.Performance(ActivityHomePerformanceBinding.inflate(layoutInflater).also { setContentView(it.root) })
            else -> Binding.Classic(ActivityHomeBinding.inflate(layoutInflater).also { setContentView(it.root) })
        }
        diagnosticHomeToken = DiagnosticGraphicsContext.home.register(when (ui) {
            is Binding.Card -> "card"
            is Binding.Performance -> "performance"
            is Binding.Classic -> "classic"
        })
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.contentView.ready:$tipo")

        // PERF: el windowBackground (@color/home_launch_bg) solo sirve para evitar
        // el flash blanco durante el arranque en frío. Una vez inflado el contenido
        // (raíz opaca a pantalla completa) queda tapado al 100%, así que dibujarlo
        // por frame es overdraw puro. Lo limpiamos para quitar una capa global.
        window.setBackgroundDrawable(null)

        initViews()
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.views.ready")
        applyShellPresentation()
        applyGraphicsQualityPresentation(allowEntryFeedback = false)

        scheduleMapInitializationAfterFirstFrame(savedInstanceState)

        limpiarFondoArranqueTrasPrimerFrame()
        PerfProbe.startupMilestone(StartupMilestone.DASHBOARD_READY)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.shell.ready")
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeSystemEntry(initialCreate = false)
    }

    /** Routes only public HOME/LAUNCHER intents; internal Home intents keep their state. */
    private fun routeSystemEntry(initialCreate: Boolean): Boolean {
        val launchIntent = intent ?: return false
        if (launchIntent.action != Intent.ACTION_MAIN) return false

        val hasHomeCategory = launchIntent.hasCategory(Intent.CATEGORY_HOME)
        val openedFromDrawer = launchIntent.hasCategory(Intent.CATEGORY_LAUNCHER) && !hasHomeCategory
        if (!hasHomeCategory && !openedFromDrawer) return false

        when (
            val action = profileSessionCoordinator.resolveStartup(
                openedFromDrawer = openedFromDrawer,
                hasHomeCategory = hasHomeCategory,
                defaultProfile = prefs.getString(
                    Prefs.Key.PERFIL_POR_DEFECTO,
                    Prefs.Default.PERFIL_POR_DEFECTO
                ).orEmpty()
            )
        ) {
            ProfileSessionCoordinator.StartupAction.ShowSelector -> {
                startActivity(MainActivity.profileSelectorIntent(this))
                finish()
                return true
            }
            is ProfileSessionCoordinator.StartupAction.LaunchProfile -> {
                profilePrefs.setActiveProfile(action.profile)
                val configuredPackage = prefs.getString(
                    MainProfileLaunchPolicy.packagePreferenceKey(action.profile),
                    null
                )
                if (
                    MainProfileLaunchPolicy.resolveTarget(configuredPackage, packageName) is
                    MainProfileLaunchTarget.ExternalApp
                ) {
                    startActivity(MainActivity.launchProfileIntent(this, action.profile))
                    finish()
                    return true
                }
                if (!initialCreate) {
                    resumeCoordinator.markProfileRefreshPending()
                }
            }
        }
        return false
    }

    private fun scheduleMapInitializationAfterFirstFrame(savedInstanceState: Bundle?) {
        mapInitializationPending = true
        pendingMapSavedState = savedInstanceState
        publishStartupMapPhase(StartupMapPhase.DEFERRED)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.deferred")
        window.decorView.doOnPreDraw {
            mapFirstFrameReached = true
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.shell.preDraw")
            window.decorView.post(postMapStartupRunnable)
        }
    }

    private fun publishStartupMapPhase(
        phase: StartupMapPhase,
        failureClass: String? = null
    ) {
        PerfProbe.mapPhase(applicationContext, phase, failureClass)
        HomeStartupPhasePolicy.releaseReason(phase)
            ?.let(stagedStartupController::onMapSignal)
    }

    private fun runStartupEssentials() {
        startupOperations.runEssentials(
            HomeEssentialStartupActions(
                startMark = { PerfProbe.mark("Home.startup.essentials.start") },
                claimPresentation = {
                    startupPresentationOwner = HomeStartupPresentationOwner.ESSENTIALS
                },
                finishBindings = ::finishDeferredViewBindings,
                configureButtons = ::configurarBotones,
                startClock = {
                    iniciarRelojCoroutine()
                    iniciarVigilanciaTermicaCoroutine()
                },
                observeData = ::observarFlujosDeDatos,
                registerTelemetry = viewModel::registrarTelemetria,
                runtimeOperations = essentialRuntimeOperations("essentials"),
                installAutoResume = {
                    musicManager.onAutoResumeReady = { pkg ->
                        autoLaunchController.scheduleReturnAfterAutoResume(pkg)
                    }
                },
                scheduleAutoLaunch = autoLaunchController::schedulePostStartup,
                scheduleHealth = startupHealthController::scheduleCheck,
                publishMilestone = {
                    PerfProbe.startupMilestone(StartupMilestone.HOME_ESSENTIALS_READY)
                },
                endMark = { PerfProbe.mark("Home.startup.essentials.end") }
            )
        )
    }

    private fun runStartupSecondary(reason: HomeSecondaryReleaseReason) {
        startupOperations.runSecondary(
            HomeSecondaryStartupActions(
                startMark = {
                    PerfProbe.mark("Home.startup.secondary.start:${reason.reportName}")
                },
                refreshWeatherPreferences =
                    viewModel.weatherManager::refrescarPreferencias,
                requestWeather = viewModel.weatherManager::pedirConPrefs,
                startMapFusion = mapFusionController::start,
                startPhoneCard = { phoneCardController.start(lifecycleScope) },
                startDeferredClients = {
                    (application as BlackBirdApplication)
                        .startDeferredClientsAfterHomeFrame()
                },
                publishMilestone = {
                    PerfProbe.startupMilestone(StartupMilestone.SECONDARY_STARTUP_RELEASED)
                },
                endMark = {
                    PerfProbe.mark("Home.startup.secondary.end:${reason.reportName}")
                }
            )
        )
    }

    private fun runStartupPermissions() {
        startupOperations.runPermissions(
            flow = {
                if (!startupPermissionsController.requestIfNeeded()) {
                    val followUpAllowed =
                        startupPermissionsController.canContinueWithFollowUpPrompts()
                    startupPermissionFollowUpGate.restoreFollowUpAllowed(followUpAllowed)
                    if (followUpAllowed) solicitarPermisoSiNecesario()
                }
            },
            milestone = {
                PerfProbe.startupMilestone(StartupMilestone.PERMISSION_FLOW_READY)
            }
        )
    }

    private fun runStartupDecorative() {
        startupOperations.runDecorative(
            HomeDecorativeStartupActions(
                claimPresentation = {
                    startupPresentationOwner = HomeStartupPresentationOwner.DECORATIVE
                },
                applyThermalMotion = thermalBudgetController::reaplicar,
                applyThemeMotion = {
                    themeMotionController.applyTheme(
                        prefsCache.uiTheme,
                        reason = HomeThemeApplyReason.COLD_DECORATIVE
                    )
                },
                applyAlbumArt = albumArtController::reaplicarFondoMusicalActual,
                applyEffects = ::aplicarWowModeEfectos,
                startNeedleSweep = {
                    if (!performanceSafetyController.isActive) needleSweepController.start()
                },
                syncLeds = { sincronizarLedsFisicos(null) },
                publishMilestone = {
                    PerfProbe.startupMilestone(StartupMilestone.DECORATIVE_STARTUP_READY)
                }
            )
        )
    }

    private fun startupOperation(
        name: String,
        action: () -> Unit
    ) = StartupOperation(name, action)

    private fun isStartupMotionAllowed(): Boolean =
        HomeStartupPresentationPolicy.allowsMotion(startupPresentationOwner)

    private fun essentialRuntimeOperations(prefix: String): List<StartupOperation> = listOf(
        startupOperation("$prefix.functional_state") { refreshFunctionalHomeState() },
        startupOperation("$prefix.thermal_budget") {
            thermalBudgetController.reaplicarSinMovimiento()
        },
        startupOperation("$prefix.music_start") { musicManager.iniciar() },
        startupOperation("$prefix.music_presentation") {
            viewModel.refreshMusicPresentation()
        },
        startupOperation("$prefix.music_foreground") {
            musicManager.onHomeForegroundChanged(true)
        },
        startupOperation("$prefix.radar_runtime") { ensureRadarRuntime() },
        startupOperation("$prefix.gps") { iniciarGPS() },
        startupOperation("$prefix.status_icons") { actualizarIconosEstado() }
    )

    private fun ensureRadarRuntime() {
        if (radarRuntimeController != null) return
        val runtime = RadarRuntimeController(
            cacheStore = RadarCacheStore(filesDir),
            repository = RadarRepository(),
            canonicalizer = RadarCanonicalizer(),
            relevancePolicy = RadarRelevancePolicy(),
            postToMain = { action -> runOnUiThread { action() } },
            wallClockMs = System::currentTimeMillis,
            elapsedClockMs = SystemClock::elapsedRealtime,
            diagnosticGate = RadarRuntimeDiagnosticGate(
                isActive = { CanBusDiagnosticLogger.isAcceptingEvents },
                sessionToken = { CanBusDiagnosticLogger.activeSessionToken },
                emit = CanBusDiagnosticLogger::log,
            ),
        )
        radarRuntimeController = runtime
        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            runtime.state.collectLatest(::onRadarRuntimeStateChanged)
        }
        applyRadarPreference()
    }

    private fun applyRadarPreference() {
        val runtime = radarRuntimeController ?: return
        val enabled = profilePrefs.getBoolean(Prefs.Key.RADAR_ON, Prefs.Default.RADAR_ON)
        runtime.setEnabled(enabled)
        if (!enabled) return
        mapManager?.updateRadarRecords(
            radarRecordDeliveryGate.replayCurrent(runtime.state.value)
        )
    }

    private fun forwardRadarLocation(location: android.location.Location) {
        val vehicleSpeedKmh = viewModel.carManager.resolvedSpeedSnapshot()?.speedKmh?.toFloat()
        val sample = RadarMotionSampleResolver.resolve(location, vehicleSpeedKmh)
        MapSafetyState.setRadarPositionFresh(true)
        radarRuntimeController?.onLocation(
            location,
            sample.bearingDegrees,
            sample.speedKmh,
        )
        mapManager?.animateNearbyRadar(location)
    }

    private fun onRadarRuntimeStateChanged(snapshot: RadarRuntimeSnapshot) {
        MapSafetyState.updateRadar(snapshot.records, snapshot.selection, snapshot.status)
        radarRecordDeliveryGate.onSnapshot(snapshot)?.let { records ->
            mapManager?.updateRadarRecords(records)
        }
    }

    private fun initializePendingMapIfSafe(): Boolean {
        val canInitialize = HomeMapStartupGate.canInitialize(
            firstFrameReached = mapFirstFrameReached,
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
            finishing = isFinishing,
            destroyed = isDestroyed,
            alreadyInitialized = mapManager != null || !mapInitializationPending
        )
        if (!canInitialize) return false

        mapInitializationPending = false
        if (HomeMapSurfacePolicy.requiresMap(dashboardActual)) {
            MapDiagnostics.beginMapAttempt()
            mapPresentationController.onMapAttemptStarting()
            publishStartupMapPhase(StartupMapPhase.INFLATE_START)
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.inflate.start")
            val inflationSucceeded = try {
                if (dashboardActual == "card") {
                    inflarComponentesPesados()
                } else {
                    val stub = views.stubMapView
                    if (stub != null) {
                        stub.inflate()
                        mapInflated = true
                    }
                }
                true
            } catch (error: Exception) {
                val failureClass = error.javaClass.simpleName
                MapDiagnostics.markFatalError("Home map inflate: $failureClass")
                publishStartupMapPhase(StartupMapPhase.FAILED, failureClass)
                android.util.Log.e("HomeActivity", "No se pudo inflar la superficie del mapa", error)
                actualizarFallbackMapa()
                false
            }
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.inflate.end")
            val mapInitialized = inflationSucceeded && inicializarMapaPostLaunch(pendingMapSavedState)
            pendingMapSavedState = null
            // Reenvia el estado actual al mapa recien creado aunque la decision no haya cambiado.
            if (mapInitialized) nightModeController.reapplyAfterMapInflation()
        } else {
            pendingMapSavedState = null
            publishStartupMapPhase(StartupMapPhase.UNAVAILABLE)
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark(
                "Home.map.skipped:$dashboardActual"
            )
        }
        PerfProbe.startupMilestone(StartupMilestone.MAP_INITIALIZED)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.init.end")
        publishFrameMetricsSection()
        return true
    }

    /**
     * El tema Theme.LauncherRuby.Home pinta un fondo opaco durante el arranque para evitar la
     * ventana en blanco mientras onCreate infla el mapa GMS (síntoma "no aparece, de repente salta").
     * Una vez dibujado el primer frame —el dashboard/mapa ya cubre la ventana— soltamos ese fondo
     * para no pagar fill-rate de más, conservando la optimización windowBackground=@null del base.
     */
    private fun limpiarFondoArranqueTrasPrimerFrame() {
        val decor = window.decorView
        lateinit var preDrawListener: ViewTreeObserver.OnPreDrawListener
        preDrawListener = ViewTreeObserver.OnPreDrawListener {
            decor.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            window.setBackgroundDrawable(null)
            true
        }
        decor.viewTreeObserver.addOnPreDrawListener(preDrawListener)
    }

    /**
     * MapView necesita onSaveInstanceState para preservar su
     * estado (tiles, posición, zoom) ante kills del LMK del AC8257.
     * Sin este guardado, al restaurar el proceso el mapa recarga la escena desde cero y
     * puede arrancar en lat 0/0 o con tiles corruptos.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapManager?.guardarEstado(outState)
    }

    private fun inflarComponentesPesados() {
        val inflated = cardDashboard?.inflateMapContent() ?: return
        if (!inflated) return
        mapInflated = true
        locationStatusController.bindIcons(views.iconGps, views.iconBluetooth)
        navigationController.bind(
            HomeNavigationController.NavigationViews(
                card = views.navInfoCard,
                progress = views.navProgressBar,
                distance = views.txtNavDist,
                street = views.txtNavStreet,
                turn = views.imgNavTurn,
                eta = views.txtNavEta
            )
        )
        accentViews = buildAccentViews()
        applyThemeAccents()
    }

    private fun inicializarMapaPostLaunch(savedInstanceState: Bundle?): Boolean {
        // FIX-FINDVIEWBYID-ROOT: NO usar window.decorView.rootView.
        // En ROMs de head unit Android 9 el DecorView añade capas intermedias
        // (status bar, navigation bar stubs) que en algunos casos no propagan
        // correctamente el árbol de vistas de la Activity hacia el Content Frame.
        // Buscar desde la raíz del binding garantiza el árbol correcto.
        // El ViewStub ya fue inflado antes de llegar aquí (en onCreate o en
        // inflarComponentesPesados), así que R.id.mapView ya existe en el árbol.
        val bindingRoot: android.view.View = when (val u = ui) {
            is Binding.Classic    -> u.b.root
            is Binding.Card       -> u.b.root
            is Binding.Performance -> u.b.root
        }

        val mv: com.google.android.gms.maps.MapView? = bindingRoot.findViewById(R.id.mapView)
        mapPresentationController.bind(
            bindingRoot,
            cardDashboard = dashboardActual == "card",
            onMapLoadUnconfirmed = {
                bindingRoot.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE
            }
        )
        actualizarFallbackMapa()

        if (mv == null) {
            publishStartupMapPhase(StartupMapPhase.UNAVAILABLE)
            MapDiagnostics.markFatalError("Home mapView null; mapInflated=$mapInflated")
            actualizarFallbackMapa()
            android.util.Log.e("HomeActivity", "inicializarMapaPostLaunch: mapView es null — " +
                    "stub no inflado o id incorrecto. mapInflated=$mapInflated")
            return false
        }
        publishStartupMapPhase(StartupMapPhase.INFLATE_END)

        mapManager = MapManager(
            context = this,
            mapView = mv,
            onMapLoaded = {
                mapPresentationController.onMapLoaded()
                actualizarFallbackMapa()
                com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.loaded")
                val shield = bindingRoot.findViewById<View>(R.id.mapFlashbangShield)
                val allowsMotion =
                    isStartupMotionAllowed() && prefsCache.motion.transitions
                if (allowsMotion) {
                    shield?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction { shield.visibility = View.GONE }
                } else {
                    shield?.visibility = View.GONE
                }
            },
            onAutoCenterPausedChanged = { paused ->
                mapPresentationController.renderAutoCenterPaused(paused)
            },
            onStartupPhase = { phase, failureClass ->
                publishStartupMapPhase(phase, failureClass)
                when (phase) {
                    StartupMapPhase.MAP_READY_CONFIGURED -> actualizarFallbackMapa()
                    StartupMapPhase.FAILED,
                    StartupMapPhase.UNAVAILABLE -> mapPresentationController.onMapInitializationFailed()
                    else -> Unit
                }
                if (MapStartupUiPolicy.shouldRefreshFallback(phase)) {
                    bindingRoot.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE
                    actualizarFallbackMapa()
                }
            }
        ).also {
            mapPresentationController.startMapInitialization(MapDiagnostics.inspect(this))
            it.inicializar(savedInstanceState)
            val radarSnapshot = radarRuntimeController?.state?.value ?: RadarRuntimeSnapshot()
            it.updateRadarRecords(radarRecordDeliveryGate.onMapAttached(radarSnapshot))
            it.setPreferenciaEstilo(
                profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
            )
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                it.iniciar()
            }
            // This map may be created after onResume and before the MCU collector starts.
            if (
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
            ) {
                it.reanudar()
            }
        }
        actualizarFallbackMapa()
        return true
    }

    private fun actualizarFallbackMapa() {
        if (!mapPresentationController.isBound) return
        mapPresentationController.render(MapDiagnostics.inspect(this))
    }

    override fun onStart() {
        super.onStart()
        classicDashboard?.start()
        stagedStartupController.onStarted()
        val mapInitializedNow = initializePendingMapIfSafe()
        if (!mapInitializedNow) mapManager?.iniciar()
        resumeCoordinator.registerTelemetryIfReady(stagedStartupController.hasCompletedEssentials)
    }

    override fun onStop() {
        stagedStartupController.onStopped()
        // FIX-PROGRESS-BG: el loop de progreso (1 Hz) vivía en lifecycleScope y
        // seguía despertando el Main Thread con la Activity invisible (música en
        // otra app encima). Se cancela aquí; al volver, repeatOnLifecycle re-colecta
        // musicManager.state → onMusicStateChanged → actualizarProgreso lo relanza.
        musicProgressController.detener()
        viewModel.desregistrarTelemetria()
        mapManager?.detener()
        musicTextController.onStop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Si el usuario volvió a Home tras la primera app, el segundo auto-launch
        // pendiente ya no debe quitarle el foco al vencer su temporizador.
        if (::ui.isInitialized && !isFinishing) {
            autoLaunchController.cancelPendingSecondLaunch()
            autoLaunchController.cancelPendingBackgroundResumeChecks()
        }
        prefsRefreshedDuringResume = false
        resumeCoordinatorInProgress = true
        val result = try {
            resumeCoordinator.resume()
        } finally {
            resumeCoordinatorInProgress = false
        }
        // onStart may already have scheduled cold stages; a failed profile preflight must
        // not let those stages run when Android subsequently reports RESUMED.
        if (result == HomeResumeResult.RESUMED) {
            miniEqualizerHostResumed = true
            DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, true)
            views.tachoViewCard?.setMotionActive(true)
            if (!prefsRefreshedDuringResume) prefsCache.refresh()
            updateMiniEqualizerMotion()
            radioWaveController.onResume()
            vinylController.onResume()
            themeMotionController.onResume()
            phoneCardController.onResume()
            applyGraphicsQualityPresentation(allowEntryFeedback = true)
        } else {
            miniEqualizerHostResumed = false
            updateMiniEqualizerMotion()
            DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
            views.tachoViewCard?.setMotionActive(false)
            classicDashboard?.pause()
            radioWaveController.detener()
            vinylController.onPause()
            themeMotionController.onPause()
            phoneCardController.stop()
            stagedStartupController.onPaused()
        }
        if (result == HomeResumeResult.RECREATE) recreate()
    }

    private fun applyShellPresentation() {
        shellPresentationController.apply()
    }

    private fun applyGraphicsQualityPresentation(allowEntryFeedback: Boolean) {
        if (!::ui.isInitialized || graphicsPresentationInProgress) return
        graphicsPresentationInProgress = true
        try {
            applyGraphicsQualityPresentationNow(allowEntryFeedback)
        } finally {
            graphicsPresentationInProgress = false
        }
    }

    private fun applyGraphicsQualityPresentationNow(allowEntryFeedback: Boolean) {
        if (!::ui.isInitialized) return
        val root = when (val current = ui) {
            is Binding.Classic -> current.b.root
            is Binding.Card -> current.b.root
            is Binding.Performance -> current.b.root
        }
        val quality = profilePrefs.getString(
            Prefs.Key.GRAPHICS_QUALITY,
            Prefs.Default.GRAPHICS_QUALITY
        )
        val normalizedQuality = if (quality == "enhanced") "enhanced" else "standard"
        val artworkAccentAllowed = normalizedQuality == "enhanced" &&
            prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC
        if (!artworkAccentAllowed &&
            (artworkDominantColor != null || artworkVibrantColor != null)
        ) {
            artworkDominantColor = null
            artworkVibrantColor = null
            albumArtController.clearArtworkThemeColor()
        }
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        synchronizeArtworkAccentSelection(theme)
        val themeColors = ThemeManager.getThemeColors(theme)
        val artworkColor = artworkDominantColor.takeIf { artworkAccentAllowed }
        val artworkVibrant = artworkVibrantColor.takeIf { artworkAccentAllowed }
        val surfaceAccent = artworkColor?.let {
            HomeArtworkAccentPolicy.resolve(it, themeColors.accent, artworkVibrant)
        } ?: themeColors.accent
        activeArtworkSurfaceAccentColor = surfaceAccent.takeIf { artworkColor != null }
        artworkMusicModeAccentColor = if (artworkColor != null) {
            HomeArtworkAccentPolicy.decorativeTextColor(surfaceAccent)
        } else {
            null
        }
        val transitionsAllowed = MotionSettingsManager.config(profilePrefs).transitions
        val reduceMotionWhileDriving = profilePrefs.getBoolean(
            Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
            Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        )
        HomeGraphicsQualityStyler.apply(
            root = root,
            dashboardType = dashboardActual ?: Prefs.Default.DASHBOARD_TIPO,
            quality = normalizedQuality,
            accentColor = themeColors.accent,
            artworkAccentColor = artworkColor,
            artworkVibrantColor = artworkVibrant,
            artworkAccentViews = artworkAccentViews(),
            allowEntryFeedback = allowEntryFeedback &&
                normalizedQuality == "enhanced" &&
                (!hasResumedGraphicsPresentation || graphicsQualityAtLastResume != normalizedQuality) &&
                transitionsAllowed &&
                !reduceMotionWhileDriving
        )
        currentWeatherUiState?.let(::applyCardWeatherSurface)
        val isDynamicArtworkAccent = artworkColor != null
        classicDashboard?.applyThemeColors(
            primary = if (isDynamicArtworkAccent) {
                androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, surfaceAccent, 0.24f)
            } else {
                themeColors.primary
            },
            secondary = if (isDynamicArtworkAccent) {
                androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, surfaceAccent, 0.12f)
            } else {
                themeColors.secondary
            },
            accent = surfaceAccent
        )
        actualizarShuffleRepeat(musicManager.state.value)
        DiagnosticGraphicsContext.home.apply(diagnosticHomeToken, linkedMapOf(
            "profile" to profilePrefs.activeProfile,
            "dashboard" to DiagnosticGraphicsContext.home.current.dashboard,
            "quality" to normalizedQuality, "theme" to theme,
            "motion" to prefsCache.motionMode,
            "touch" to prefsCache.motion.touch.toString(), "transitions" to transitionsAllowed.toString(),
            "ambient" to prefsCache.motion.ambient.toString(), "canvas" to prefsCache.motion.canvas.toString(),
            "mapMotion" to prefsCache.motion.map.toString(), "reduceDriving" to reduceMotionWhileDriving.toString(),
            "vinyl" to prefsCache.vinylEffect.toString(), "waveMode" to prefsCache.waveMode,
            "animatedBg" to prefsCache.animatedBgMode.toString(), "dynamicBg" to prefsCache.globalDynamicBackground.toString(),
            "musicCanvas" to prefsCache.musicCanvasBackground.toString(), "canvasIntensity" to prefsCache.musicCanvasIntensity,
            "musicBackground" to prefsCache.musicBackgroundStyle, "progress" to prefsCache.musicProgressStyle,
            "neonGlow" to prefsCache.neonGlowOn.toString(), "thermalGlow" to prefsCache.thermalGlowOn.toString(),
            "metalGlow" to prefsCache.metalGlowOn.toString(), "fusion" to prefsCache.mapFusionOn.toString()
        ))
        if (allowEntryFeedback) {
            graphicsQualityAtLastResume = normalizedQuality
            hasResumedGraphicsPresentation = true
        }
    }

    private fun onArtworkThemeColorsChanged(dominantColor: Int?, vibrantColor: Int?) {
        if (artworkDominantColor == dominantColor && artworkVibrantColor == vibrantColor) return
        artworkDominantColor = dominantColor
        artworkVibrantColor = vibrantColor
        if (::ui.isInitialized) applyGraphicsQualityPresentation(allowEntryFeedback = false)
    }

    private fun artworkAccentViews(): List<View> = accentViews.filter { view ->
        view !== views.btnHome &&
            view !== views.navProgressBar &&
            view !== views.musicProgress &&
            view !== views.musicProgressBlock &&
            view !== views.musicProgressRing &&
            (ui !is Binding.Performance ||
                (view !== views.txtVelocidad && view !== views.txtKmh))
    }

    private fun synchronizeArtworkAccentSelection(
        theme: String = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
    ) {
        val profile = profilePrefs.activeProfile
        val selectionChanged = (lastArtworkAccentTheme != null && lastArtworkAccentTheme != theme) ||
            (lastArtworkAccentProfile != null && lastArtworkAccentProfile != profile)
        lastArtworkAccentTheme = theme
        lastArtworkAccentProfile = profile
        if (selectionChanged) albumArtController.suppressArtworkThemeColorForCurrentArtwork()
    }

    private fun refreshFunctionalHomeState() {
        // Cachear preferencias para evitar lectura en Main Thread en paths calientes
        // FIX-PREFSCACHE: snapshot único de las prefs de hot-path (antes ~11 asignaciones cached*).
        if (!resumeCoordinatorInProgress || !prefsRefreshedDuringResume) {
            prefsCache.refresh()
            if (resumeCoordinatorInProgress) prefsRefreshedDuringResume = true
        }
        applyRadarPreference()
        applyStaticProfileState()
    }

    private fun applyStaticProfileState() {
        val isClassic = classicDashboard != null
        val safetyActive = (prefsCache.performanceTachoWidget == "safety") || isClassic
        performanceSafetyController.applyMode(
            safety = safetyActive,
            showSpeed = prefsCache.velocimetroVisible
        )
        val showSpeed = prefsCache.velocimetroVisible &&
            !(performanceUi != null && performanceSafetyController.isActive)
        classicDashboard?.setSpeedVisible(showSpeed)
        views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        views.txtKmh?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )
        window.ocultarBarrasSistema()
        // Re-evaluar día/noche al volver a Home o completar Essentials. Es no-op
        // cuando el estado no cambió y actualiza Maps si ya terminó su inflate.
        nightModeController.apply()
    }

    private fun restoreStartupEssentialsState() {
        startupOperations.runRestoreEssentials(
            scheduleAutoLaunch = autoLaunchController::schedulePostStartup,
            runtimeOperations = essentialRuntimeOperations("resume.essentials")
        )
    }

    private fun restoreStartupSecondaryState() {
        startupOperations.runRestoreSecondary(
            refreshWeatherPreferences =
                viewModel.weatherManager::refrescarPreferencias,
            requestWeather = viewModel.weatherManager::pedirConPrefs,
            startMapFusion = mapFusionController::start,
            startPhoneCard = { phoneCardController.start(lifecycleScope) }
        )
    }

    private fun applyWarmResumeState() {
        if (!prefsRefreshedDuringResume) {
            prefsCache.refresh()
            prefsRefreshedDuringResume = resumeCoordinatorInProgress
        }
        synchronizeArtworkAccentSelection()
        publishFrameMetricsSection()
        actualizarFallbackMapa()
        thermalBudgetController.reaplicar()
        themeMotionController.applyTheme(prefsCache.uiTheme)
        aplicarWowModeEfectos()
        val musicState = musicStateCoordinator.currentState ?: musicManager.state.value
        // INSTRUMENTACIÓN BUG #2/#3: marca el momento del refresco SÍNCRONO de controles en onResume,
        // que corre ANTES de que iniciar() resincronice la sesión activa. Si aquí la fuente sigue
        // siendo la radio/proxy (esRadio=true) tras abrir Spotify, confirma la condición de carrera.
        CanBusDiagnosticLogger.log("MUSIC_RESUME statePkg=${musicState.paqueteApp} [${musicManager.diagnosticoFuente()}]")
        actualizarVisibilidadControles(musicState)
        musicProgressController.actualizarSeekProgreso(musicState)
        vinylController.onPreferenceChanged()

        navigationController.render(NavigationState.state.value)

        sincronizarLedsFisicos(null)
    }

    override fun onPause() {
        miniEqualizerHostResumed = false
        updateMiniEqualizerMotion()
        DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
        if (::ui.isInitialized) views.tachoViewCard?.setMotionActive(false)
        radioWaveController.detener()
        vinylController.onPause()
        themeMotionController.onPause()
        phoneCardController.stop()
        stagedStartupController.onPaused()
        musicManager.onHomeForegroundChanged(false)
        classicDashboard?.pause()
        albumArtController.onPause()
        super.onPause()
        FrameMetricsLogger.setSection(FrameMetricsLogger.SECTION_DASHBOARD)
        // FIX-A4: Pausar/cancelar animators INFINITE para que no mantengan
        // referencias fuertes a views de la Activity mientras está en background.
        // Sin esto, el LMK del AC8257 no puede reclamar la Activity.
        mapFusionController.stop()
        detenerGPS()
        mapManager?.pausar()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        mapManager?.bajaMemoria()
        // Liberar recursos regenerables con UI oculta y bajo presión severa también en foreground.
        // Los RUNNING_* siguen siendo señales necesarias para Android 9/AC8257.
        // La view sigue reteniendo el icono visible aunque se vacíe la caché regenerable.
        if (HomeMemoryPressurePolicy.shouldReleaseUiResources(level)) {
            AppIconCache.trim()
            albumArtController.onTrimMemory()
        }
    }

    override fun onDestroy() {
        DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
        if (!::ui.isInitialized) {
            // La redirección al selector ocurre antes de inflar Home. No crear
            // controladores ni ViewModel solo para destruirlos.
            PerfProbe.cancelStartupMapTrace()
            super.onDestroy()
            return
        }
        phoneCardController.onDestroy()
        themeMotionController.onDestroy()
        stagedStartupController.onDestroyed()
        radarRuntimeController?.let { runtime ->
            runtime.release()
            onRadarRuntimeStateChanged(runtime.state.value)
        }
        radarRuntimeController = null
        window.decorView.removeCallbacks(mapInitializationRunnable)
        window.decorView.removeCallbacks(postMapStartupRunnable)
        mapInitializationPending = false
        pendingMapSavedState = null
        PerfProbe.cancelStartupMapTrace()
        needleSweepController.cancel()
        musicTextController.clear()
        navigationController.clear()
        performanceSafetyController.clear()
        profileSwitchController.close()
        nightModeController.clear()
        classicDashboard?.destroy()
        classicDashboard = null
        super.onDestroy()
        // FIX-A4+M1: Cancelar animators INFINITE para liberar referencias a views.
        vinylController.onDestroy()
        albumArtController.onDestroy()
        musicProgressController.detener()
        radioWaveController.detener()
        musicAppIconController.onDestroy()
        mapFusionController.stop()
        detenerGPS()
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MAP_RELEASE home_start managerPresent=${mapManager != null}")
        }
        mapManager?.liberar()
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MAP_RELEASE home_done")
        }
        mapPresentationController.clear()
        // FIX: cerrar selector de música para que coroutines pendientes no
        // accedan a un PopupWindow ya dismissed.
        musicAppSelectorController.dismiss()
        // FIX-AUDIT-4: cerrar diálogos modales de los controllers para no filtrar
        // ventanas si la Activity se destruye/recrea con uno abierto.
        appFallbackController.dismissDialogs()
        startupPermissionsController.dismissDialogs()
        musicManager.onAutoResumeReady = null
        // La marca de auto-launch pertenece al arranque de la radio, no a esta Activity.
        // También se llega aquí al abrir el selector de perfiles con finish().
        autoLaunchController.destroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapManager?.bajaMemoria()
        // En presión severa también soltamos cachés regenerables aunque Home siga visible.
        // No reciclamos drawables ni bitmaps asignados a las Views actuales.
        AppIconCache.trim()
        albumArtController.onLowMemory()
    }

    private fun initViews() {
        cruisePanel = null   // solo se construye en el binding Performance (abajo)
        when (val u = ui) {
            is Binding.Classic -> {
                cardDashboard = null
                val b = u.b
                classicDashboard = HomeClassicDashboardController(
                    context = this,
                    lifecycleScope = lifecycleScope,
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) }
                ).also { it.bindShell() }
                views.txtVelocidad = null
                views.txtTiempoDock = null
                views.stubMapView = null
                views.btnModoNoche = null
            }
            is Binding.Card -> {
                classicDashboard = null
                val b = u.b
                cardDashboard = HomeCardDashboardController(
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) },
                    onMapZoomIn = { mapManager?.zoomIn() },
                    onMapZoomOut = { mapManager?.zoomOut() },
                    onMapVolume = {
                        (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            android.media.AudioManager.ADJUST_SAME,
                            android.media.AudioManager.FLAG_SHOW_UI
                        )
                    },
                    onMapCenter = { mapManager?.centrarEnMiUbicacion() }
                ).also { it.bindShell() }
            }
            is Binding.Performance -> {
                classicDashboard = null
                cardDashboard = null
                val b = u.b
                views.txtClock = b.txtWeatherTimeCruise; views.txtVelocidad = b.txtVelocidadPerf; views.txtTiempoDock = null
                views.txtSongName = null; views.txtArtistAndAlbum = null; views.imgAppActual = null
                views.txtNextTrack = null
                views.btnPlayPause = null; views.imgAlbum = b.albumArtCruise; views.albumCard = b.cardAlbumCruise; views.musicWidget = null
                views.musicAlbumBackdrop = null
                views.musicProgress = null; views.musicProgressBlock = null; views.musicProgressRing = null; views.btnSelectorMusica = null
                views.musicProgressTouch = null

                views.iconGps = b.root.findViewById(R.id.iconGps)
                views.iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                views.txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                views.btnHome = b.bottomDock.btnHome; views.btnPhone = b.bottomDock.btnPhone; views.btnApps = b.bottomDock.btnApps; views.btnMusic = b.bottomDock.btnMusic
                views.btnNav = b.bottomDock.btnNav; views.btnWeb = b.bottomDock.btnWeb; views.btnSettings = b.bottomDock.btnSettings
                views.btnProfile = b.bottomDock.btnProfile
                views.btnProfileTouchTarget = b.bottomDock.profileCell
                views.animatedBackground = b.animatedBackground; views.radioWaveView = null

                perfDashboard = HomePerformanceDashboardController(b, views, tripComputer).also {
                    it.bindGauges()
                    it.bindTripReset()
                }
                views.safeRouteViewPerformance = b.safeRouteViewPerformance
                cruisePanel = com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController(b, musicManager, applicationContext).also { it.bind() }

                views.txtKmh = b.root.findViewById(R.id.txtKmh)
            }
        }
    }

    /** Presentation-only bindings intentionally wait until the dashboard is visible. */
    private fun finishDeferredViewBindings() {
        nativeRadioPresentationController.cacheDefaults()
        locationStatusController.bindIcons(views.iconGps, views.iconBluetooth)
        musicUiController.bindViews(
            HomeMusicUiController.MusicViews(
                views.musicProgress,
                views.musicProgressBlock,
                views.musicProgressRing,
                views.musicProgressContainer,
                views.albumCard,
                views.txtTimeCurrent,
                views.txtTimeTotal,
                views.btnPlayPause,
                views.controlsLayout,
                views.btnPrev,
                views.btnNext,
                views.btnSelectorMusica
            ),
            ui is Binding.Card
        )
        musicTextController.bindViews(views.txtSongName, views.txtArtistAndAlbum)
        accentViews = buildAccentViews()
        applyThemeAccents()
    }

    private fun applyThemeAccents() {
        accentViews = buildAccentViews()
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val colors = ThemeManager.getThemeColors(theme)
        val accentTextColor = ThemeManager.getSafeAccentTextColor(theme, colors.accent)
        ThemeManager.applyAccentColor(accentViews, colors.accent, accentTextColor, colors.accentStateList)
        aplicarColorProgreso(colors.accent)
    }

    private fun buildAccentViews(): List<View> = buildList {
        add(views.btnHome)
        classicUi?.let { b -> add(b.txtClockMap); add(b.imgWeatherIcon) }
        views.navProgressBar?.let { add(it) }
        views.musicProgress?.let { add(it) }
        views.musicProgressBlock?.let { add(it) }
        views.musicProgressRing?.let { add(it) }
        views.txtTiempoDock?.let { add(it) }

        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (theme != "Sport Red") {
            views.txtVelocidad?.let { add(it) }
            views.txtKmh?.let { add(it) }
        } else {
            // HMI Safety: Restore default highly visible color (white) for speed in Sport Red
            (views.txtVelocidad as? android.widget.TextView)?.setTextColor(android.graphics.Color.WHITE)
            (views.txtKmh as? android.widget.TextView)?.setTextColor(android.graphics.Color.WHITE)
        }
    }

    private fun aplicarWowModeEfectos() {
        // AUDIT Codex #5: glow ahora perfilado (PROFILE_KEYS). Debe leerse por
        // profilePrefs, no por el store global, o reaparece el split-store de MAP_FUSION.
        val neon = prefsCache.neonGlowOn
        val thermal = prefsCache.thermalGlowOn
        val metal = prefsCache.metalGlowOn

        views.tachoViewCard?.isNeonGlowEnabled = neon
        views.radioWaveView?.setThermalGlow(thermal)

        perfDashboard?.setMetalGlow(metal)
    }

    private fun iniciarRelojCoroutine() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    actualizarRelojYCalendario()
                    nightModeController.applyIfAutomatic()
                    actualizarFallbackMapa()
                    delay(30_000L)
                }
            }
        }
    }

    private fun iniciarVigilanciaTermicaCoroutine() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    if (prefsCache.thermalWatchdogOn) comprobarSaludTermica()
                    delay(THERMAL_WATCHDOG_INTERVAL_MS)
                }
            }
        }
    }

    private fun observarFlujosDeDatos() {
        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.musicUiState.collectLatest { onMusicUiStateChanged(it) } }
                launch { musicManager.state.collectLatest { onMusicStateChanged(it) } }
                if (views.txtNextTrack != null) {
                    launch { musicManager.nextTrack.collectLatest { onNextTrackChanged(it) } }
                }
                launch { viewModel.weatherUiState.collectLatest { onWeatherUiStateChanged(it) } }
                launch { viewModel.telemetryUiState.collectLatest { onTelemetryUiStateChanged(it) } }
                launch { musicManager.artworkPublicationFlow.collectLatest { publication ->
                    albumArtController.onMusicPublication(publication)
                    if (ui is Binding.Card) (views.btnPlayPause as? android.widget.ImageView)?.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.BLACK)
                }}
                launch { com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.collectLatest { onMcuStateChanged(it) } }
                launch { MapSafetyState.state.collectLatest { onMapSafetyStateChanged(it) } }
                launch { NavigationState.state.collectLatest { s -> navigationController.render(s) } }
                launch { CanBusDiagnosticLogger.state.collectLatest { onCanBusLoggerStateChanged(it) } }
                launch { CombinedDiagnosticRecording.state.collectLatest { performanceSafetyController.refresh() } }
            }
        }
        if (ui is Binding.Classic) {
            lifecycleScope.launch(DispatcherProvider.mainImmediate) {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (isActive) {
                        val nowMs = SystemClock.elapsedRealtime()
                        val reading = viewModel.carManager.resolvedInstantConsumption(nowMs, LauncherEventBus.consumptionGpsSpeed)
                        classicDashboard?.renderVehicleReadings(viewModel.carManager.state.value.rangeKm, reading)
                        delay(1_000L)
                    }
                }
            }
        }
        if (ui is Binding.Performance) {
            lifecycleScope.launch(DispatcherProvider.mainImmediate) {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    try {
                        while (isActive) {
                            val nowMs = SystemClock.elapsedRealtime()
                            val speed = viewModel.carManager.resolvedTripSpeedSnapshot(nowMs)
                            perfDashboard?.onTripTick(speed?.speedKmh, speed?.sampledAtMs, nowMs)
                            delay(1_000L)
                        }
                    } finally {
                        perfDashboard?.pauseTrip()
                    }
                }
            }
        }
    }

    private fun onMapSafetyStateChanged(state: MapSafetyState.State) {
        performanceSafetyController.onMapSafetyState(state)
    }

    private fun onCanBusLoggerStateChanged(state: CanBusDiagnosticLogger.SessionState) {
        performanceSafetyController.onCanLog(state.active)
    }

    private fun onMcuStateChanged(state: McuState) {
        // El flush del log en ACC OFF se dispara desde JancarMcuEventMonitor (monitor de proceso),
        // no aquí: este collector usa repeatOnLifecycle(STARTED) y no corre con Home en background.

        // FIX-MCU-TRANSITION: McuState también emite por freno, ACC y key events —
        // sin esta guardia, cada pisada de freno re-ejecutaba mapView.onResume(),
        // radioWaveController.gestionar() y la preferencia de movimiento en Main Thread.
        // Solo nos interesa la TRANSICIÓN de marcha atrás.
        if (state.reverseActive == ultimoReverseActive) return
        ultimoReverseActive = state.reverseActive
        aplicarEstadoMarchaAtras(state.reverseActive)
    }

    /**
     * Aplica (idempotente) el efecto de marcha atrás. Se invoca tanto en la TRANSICIÓN
     * (onMcuStateChanged) como al volver a Home con la marcha atrás aún activa (onResume),
     * donde el collector descarta el estado por repetido: sin re-aplicarlo, el mapa y las
     * animaciones que onResume reanudó quedarían vivos con la marcha atrás puesta.
     */
    private fun aplicarEstadoMarchaAtras(reverseActive: Boolean) {
        updateMiniEqualizerMotion()
        vinylController.onMotionPolicyChanged()
        albumArtController.reevaluateBackdropTransition()
        if (reverseActive) {
            phoneCardController.onMotionPolicyChanged()
            views.animatedBackground?.pausarAnimador()
            radioWaveController.ocultar()
            mapManager?.pausar()
        } else {
            themeMotionController.applyMotionPreference()
            if (isStartupMotionAllowed()) {
                radioWaveController.gestionar(musicManager.state.value)
            }
            // FIX-MCU-LIFECYCLE: el collector sigue vivo entre onPause y onStop
            // (repeatOnLifecycle STARTED). Sin esta guardia podíamos hacer
            // mapView.onResume() con la Activity pausada — violación de ciclo de
            // vida del MapView (contexto GL) en el GE8300. onResume() de la
            // Activity ya llama a mapManager.reanudar() cuando toca.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                mapManager?.reanudar()
            }
        }
    }

    private fun onTelemetryUiStateChanged(state: TelemetryUiState) {
        LauncherEventBus.updateTelemetry(state.status, state.statusDetail)
        viewModel.carManager.resolvedTripSpeedSnapshot(SystemClock.elapsedRealtime())?.let { speed ->
            com.ruben.launcherruby.core.safety.DrivingActionSignals.updateVehicle(
                speed.speedKmh, speed.sampledAtMs
            )
        }
        perfDashboard?.onStatus(state.status)
        performanceSafetyController.onRange(state.rangeKm)

        if (state.requiresWeatherFallback) {
            viewModel.weatherManager.actualizarTemperaturaCanbus(null)
        } else {
            actualizarTemperaturaVisual(state.rawState)
        }

        if (needleSweepController.isActive) {
            cacheRealTelemetryState = state
        } else {
            actualizarRpmVisual(state)
            perfDashboard?.onTelemetry(state)
        }

        nightModeController.onLightsChanged(
            HomeTelemetryFormatter.telemetryBooleanOrNull(state.rawState.lucesEncendidas)
        )
        actualizarIconosEstadoSiProcede()
        thermalBudgetController.onSpeedChanged(state.speed)
    }

    private fun actualizarRpmVisual(state: TelemetryUiState) {
        val ahora = android.os.SystemClock.uptimeMillis()
        val telemetrySpeed = state.speed
        classicSpeedSource.onTelemetry(telemetrySpeed).let { update ->
            if (update.shouldRender) {
                classicDashboard?.renderSpeed(update.speedKmh)
            }
        }

        if (state.rpmText != cacheUltimasRpm) {
            cacheUltimasRpm = state.rpmText
        }

        if (state.rpmBorderColor != cacheUltimoColorBordeRpm) {
            cacheUltimoColorBordeRpm = state.rpmBorderColor
        }

        cardDashboard?.renderTelemetry(state, ahora)

        if (ahora - ultimoUpdateVisualTacho >= GATING_TACHO_MS) {
            performanceUi?.tachoViewPerformance?.setRpm(state.rpm)
            ultimoUpdateVisualTacho = ahora
        }
    }

    private fun aplicarValoresSweep(rpm: Int, speed: Int?) {
        val rpmText = rpm.toString()
        val speedText = speed?.toString() ?: "--"

        classicDashboard?.renderSpeed(speed)
        if (cardDashboard != null) cardDashboard?.renderSweep(rpm, speed)
        else views.txtVelocidad?.text = speedText
        performanceUi?.tachoViewPerformance?.setRpm(rpm)

        if (ui is Binding.Performance) {
            val b = (ui as Binding.Performance).b
            b.txtRpmPerf.text = rpmText
            b.txtVelocidadPerf.text = speedText
        }
    }

    private fun actualizarEstadoTermicoPerformance(level: ThermalLevel, tempC: Int?) {
        thermalBudgetController.onThermalUpdate(level, tempC)
    }

    private fun comprobarSaludTermica() {
        hmiSafetyController.checkThermalHealth()
    }

    private fun actualizarTemperaturaVisual(state: CarTelemetryManager.CarState) {
        val tempCan = state.temperaturaExterior.takeIf { HomeTelemetryFormatter.isKnownTelemetry(it) }
        // Fuente única de verdad del dock de Card: alimentamos SIEMPRE a WeatherManager.
        // Con dato CAN válido emite un estado fuenteCanbus (temperatura ya convertida a la
        // unidad del usuario, °C/°F); con null revierte a la última lectura de API. El dock
        // (txtTiempoDock) se pinta SOLO en onWeatherUiStateChanged, que ya distingue CAN vs
        // API por state.fuenteCanbus. Así se elimina el doble dueño del mismo widget (y el
        // bug de que el path CAN directo escribía "$temp°" en Celsius ignorando °F).
        // actualizarTemperaturaCanbus() ya hace dirty-check, así que llamarlo por tick es barato.
        viewModel.weatherManager.actualizarTemperaturaCanbus(tempCan)
    }

    private fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        val esRadio = state.esRadio
        val esRadioNativa = state.esRadioNativaSinCaratula
        val usaSkip = state.radioUsesSkip
        val style = prefsCache.musicProgressStyle
        // INSTRUMENTACIÓN BUG #3 (controles play/prev/next desaparecen al volver de Spotify) y BUG #2:
        // registra la decisión de visibilidad de controles + la fuente que la dicta. Si tras volver
        // de Spotify los controles quedan GONE, esperamos ver aquí esRadio=true (fuente proxy obsoleta)
        // mientras statePkg ya es Spotify. No-op sin sesión de log activa.
        val diagnostic = "esRadio=$esRadio esRadioNativa=$esRadioNativa usaSkip=$usaSkip " +
            "playing=${state.reproduciendo} statePkg=${state.paqueteApp} " +
            "[${musicManager.diagnosticoFuente()}]"
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val signature = "${CanBusDiagnosticLogger.activeSessionToken}|$diagnostic"
            val decision = musicControlsLogGate.evaluate(signature, SystemClock.elapsedRealtime())
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_CONTROLS $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
        musicUiController.updateControls(
            esRadio,
            esRadioNativa,
            usaSkip,
            style,
            state.duracion,
            state.reproduciendo,
            state.radioSeeking
        )
    }
    private fun onWeatherUiStateChanged(state: WeatherUiState) {
        currentWeatherUiState = state
        cruisePanel?.onWeatherUi(state)   // strip de tiempo del cruise panel (Performance)
        classicDashboard?.renderWeather(state)
        cardUi?.let {
            // El dock sigue exclusivamente al estado de WeatherManager: state.textoCorto ya
            // contiene la temperatura CAN (convertida) cuando fuenteCanbus, o la de API si no.
            // Sin el viejo guard cacheUltimaTempCan, no hay dos escritores compitiendo por él.
            views.txtTiempoDock?.text = state.textoCorto
            it.txtTiempoDock.alpha = state.staleAlpha
            it.txtWeatherDesc.text = state.weatherDesc
            it.txtWeatherDesc.alpha = state.staleAlpha
            it.txtTempSourceLabel.text = state.sourceLabel
            it.txtTempSourceLabel.setTextColor(state.sourceColor)
            it.txtWeatherCity.text = state.cityName
        }

        applyCardWeatherSurface(state)
    }

    private fun applyCardWeatherSurface(state: WeatherUiState) {
        views.cardWeather?.setCardBackgroundColor(
            HomeArtworkAccentPolicy.weatherBackgroundColor(
                weatherColor = state.backgroundColor,
                artworkAccentColor = activeArtworkSurfaceAccentColor
            )
        )
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        musicStateCoordinator.onMusicStateChanged(
            state = state,
            timestampMs = SystemClock.elapsedRealtime(),
            allowRadioWave = isStartupMotionAllowed() &&
                thermalBudgetController.level != ThermalLevel.HOT &&
                !thermalBudgetController.motionSuppressedBySpeed
        )
    }

    private fun onNextTrackChanged(nextTrack: com.ruben.launcherruby.features.music.queue.NextTrack?) {
        val view = views.txtNextTrack ?: return
        val text = NextTrackTextFormatter.format(nextTrack)
        view.text = text.orEmpty()
        view.visibility = if (text != null) View.VISIBLE else View.GONE
    }

    /**
     * INSTRUMENTACIÓN BUG #1 (al cambiar de canción la fila de controles "se va para abajo" y deja
     * de responder). Tras el layout pass posterior al cambio de estado, registra la Y en pantalla,
     * la altura y la visibilidad de la fila de controles y de las vistas de la cadena vertical que
     * podrían empujarla. Si la Y crece canción a canción, confirma un push-down acumulativo.
     * Guardado por isAcceptingEvents: sin sesión de log no se postea runnable ni se leen vistas.
     */
    private fun registrarPosicionControles(state: MusicManager.MusicState) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val controles = views.controlsLayout ?: return
        controles.post {
            if (isDestroyed) return@post
            val loc = IntArray(2)
            controles.getLocationOnScreen(loc)
            val song = views.txtSongName
            val wave = views.radioWaveView
            val diagnostic = "controlsY=${loc[1]} controlsH=${controles.height} " +
                "controlsVis=${controles.visibility} btnPlayVis=${views.btnPlayPause?.visibility ?: -1} " +
                "songH=${song?.height ?: -1} songLines=${song?.lineCount ?: -1} " +
                "waveVis=${wave?.visibility ?: -1} waveH=${wave?.height ?: -1} " +
                "rootH=${(controles.parent as? View)?.height ?: -1} pkg=${state.paqueteApp}"
            val signature = "${CanBusDiagnosticLogger.activeSessionToken}|$diagnostic"
            val decision = musicLayoutLogGate.evaluate(signature, SystemClock.elapsedRealtime())
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_LAYOUT $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
    }

    /**
     * Fija el apartado del FrameMetricsLogger = estado de pantalla completa actual (modo de Home +
     * overlay de phone card). NO se atribuye por sub-elemento (mapa/música/fondo co-renderizan en el
     * mismo frame); ver FrameSectionPolicy. Se llama al inflar, al volver a Home y al cambiar la card.
     */
    private fun publishFrameMetricsSection() {
        if (!::ui.isInitialized) return
        val homeSection = when (ui) {
            is Binding.Performance -> FrameSectionPolicy.SECTION_PERFORMANCE
            is Binding.Classic -> FrameSectionPolicy.SECTION_CLASSIC
            else -> FrameSectionPolicy.SECTION_DASHBOARD
        }
        FrameMetricsLogger.setSection(
            FrameSectionPolicy.resolve(
                phoneCardVisible = views.phoneWidget?.visibility == View.VISIBLE,
                homeSection = homeSection
            )
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (startupPermissionsController.onRequestPermissionsResult(requestCode, grantResults)) return
        when (requestCode) {
            REQ_RECORD_AUDIO -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (granted && isStartupMotionAllowed()) {
                    radioWaveController.gestionar(musicManager.state.value)
                }
            }
            REQ_CAN_LOG_WRITE_STORAGE -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (pendingCombinedStopAfterPermission) {
                    pendingCombinedStopAfterPermission = false
                    logHandoffInProgress = false
                    if (granted) CombinedDiagnosticRecording.stop()
                    else AlertUtils.show(this, "Registro activo: concede permiso o elige una carpeta para guardar")
                    performanceSafetyController.refresh()
                    return
                }
                if (granted && pendingCanToPerfAfterPermission) {
                    pendingCanToPerfAfterPermission = false
                    stopCanThenStartPerformance()
                } else {
                    pendingCanToPerfAfterPermission = false
                    logHandoffInProgress = false
                    AlertUtils.show(this, "No se pudo guardar el registro. Usa Elegir carpeta para guardar.")
                }
            }
        }
    }

    private fun onMusicUiStateChanged(uiState: MusicUiState) {
        cruisePanel?.onMusicUi(uiState)   // mini-player del cruise panel (Performance)
        musicTextController.render(
            title = uiState.tituloMostrable,
            subtitle = uiState.subtituloMostrable,
            motionAllowed = isStartupMotionAllowed(),
            isPlaying = uiState.isPlaying
        )
    }


    private fun themeMotionEnvironment() = HomeThemeMotionController.Environment(
        animatedBackgroundEnabled = prefsCache.animatedBgMode != Prefs.BG_MODE_OFF,
        canvasIntensity = prefsCache.musicCanvasIntensity,
        musicCanvasActive = albumArtController.isMusicCanvasActivo(),
        startupMotionAllowed = isStartupMotionAllowed(),
        ambientMotionEnabled = prefsCache.motion.ambient,
        musicPlaying = musicManager.estaReproduciendo(),
        mapMotionEnabled = prefsCache.motion.map,
        thermalHot = thermalBudgetController.level == ThermalLevel.HOT,
        suppressedBySpeed = thermalBudgetController.motionSuppressedBySpeed,
        reverseActive = JancarMcuEventMonitor.state.value.reverseActive
    ).also {
        DiagnosticGraphicsContext.home.motion(diagnosticHomeToken, it.musicCanvasActive,
            it.musicPlaying, it.startupMotionAllowed, it.suppressedBySpeed)
    }

    private fun actualizarShuffleRepeat(state: MusicManager.MusicState) {
        val useClassicPresentation = classicDashboard != null
        musicModeControlsController.render(
            state = state,
            isRadio = musicManager.esRadioActiva(),
            useClassicPresentation = useClassicPresentation,
            accent = artworkMusicModeAccentColor ?: colorAcentoActual()
        )
    }

    private fun colorAcentoActual(): Int {
        val themeName = prefsCache.uiTheme
        return ThemeManager.getThemeColors(themeName).accent
    }

    private fun aplicarColorProgreso(color: Int) {
        musicModeControlsController.applyProgressColor(color)
    }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        locationStatusController.startGps(prefsCache.velocidadEsKm, prefsCache.velocimetroVisible)
    }

    private fun detenerGPS() {
        locationStatusController.stopGpsForScreenStop()
    }

    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        locationStatusController.updateStatusIcons()
    }

    private fun actualizarIconosEstadoSiProcede() {
        locationStatusController.updateStatusIconsIfNeeded()
    }

    private fun actualizarRelojYCalendario() {
        // FIX HOT-PATH: antes leía profilePrefs.getString() en Main Thread cada 30 s
        // dentro de repeatOnLifecycle. Ahora usa caché de onResume().
        val clock = clockFormatter.snapshot(prefsCache.formatoHora)

        if (clock.time != cacheUltimoReloj) {
            views.txtClock?.text = clock.time
            cacheUltimoReloj = clock.time
            // Cruise panel (Performance): fecha bajo la hora del strip de tiempo.
            performanceUi?.txtWeatherDateCruise?.text =
                "${clock.dayName}, ${clock.dayNumber} ${clock.month}"
        }
    }

    // FIX-AUDIT-8: antes lanzaba los ajustes del sistema en CADA arranque sin el
    // permiso de notification listener — invasivo. Ahora se auto-abre una sola vez;
    // después el usuario lo concede desde Settings → General → Permisos (que abre
    // el mismo ACTION_NOTIFICATION_LISTENER_SETTINGS). No bloquea Home.
    private fun solicitarPermisoSiNecesario() {
        if (musicManager.tienePermisoNotificaciones()) return
        if (prefs.getBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, false)) return
        prefs.edit { putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true) }
        runCatching { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
    }

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            if (!prefsCache.motion.touch) {
                action(v)
                return@setOnClickListener
            }
            // WOW Factor: Bounce animation on click
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withLayer().withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).withLayer().start()
            }.start()
            action(v)
        }
    }

    private fun configurarBotones() {
        views.btnHome.setBounceClickListener { memoryOptimizerController.optimize() }
        views.btnPhone.setBounceClickListener {
            appFallbackController.launchOrSelect(
                title = "Seleccionar teléfono",
                currentPackage = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                saveSelection = { prefs.edit { putString(Prefs.Key.PKG_PHONE, it) } }
            )
        }
        views.btnApps.setBounceClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        views.btnMusic.setBounceClickListener { musicAppSelectorController.openActiveOrSelector(it) }
        views.btnNav.setBounceClickListener {
            val p = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            appFallbackController.launchOrSelect(
                title = "Seleccionar navegación",
                currentPackage = p,
                saveSelection = { profilePrefs.putString(Prefs.Key.PKG_NAV, it) }
            )
        }
        views.btnWeb.setBounceClickListener {
            val p = prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            appFallbackController.launchOrSelect("Seleccionar buscador", p, {
                prefs.edit { putString(Prefs.Key.PKG_SEARCH, it) }
            }, fallbackUrl = "https://www.google.com")
        }
        views.btnSettings.setBounceClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        views.btnProfile?.let { profileBtn ->
            profileSwitchController.bind(profileBtn, views.btnProfileTouchTarget ?: profileBtn)
        }
        views.btnSelectorMusica?.setOnClickListener { musicAppSelectorController.showSelector(it) }
        views.btnPlayPause?.setOnClickListener { musicManager.togglePlayPause() }
        views.btnNext?.setOnClickListener { musicManager.siguiente() }; views.btnPrev?.setOnClickListener { musicManager.anterior() }
        views.btnShuffle?.setOnClickListener { musicManager.toggleShuffle() }
        views.btnRepeat?.setOnClickListener { musicManager.cicloRepeat() }
        musicProgressController.configurarSeekProgreso()
        configurarCanBusLogToggle()
        // Tocar la tarjeta de radio nativa solo REANUDA si está pausada; nunca pausa una emisora en
        // marcha. El botón Play se oculta en radio nativa sin carátula, así que un toque en cualquier
        // parte de la tarjeta no debe enviar pause() a la sesión activa.
        views.musicWidget?.setOnClickListener {
            val musicState = musicManager.state.value
            val showAccessGuidance = MusicAccessPolicy.shouldShowGuidance(
                notificationAccessEnabled = musicManager.tienePermisoNotificaciones(),
                hasActiveMedia = musicState.paqueteApp.isNotBlank() ||
                    musicState.playbackStatus != PlaybackStatus.IDLE
            )
            if (showAccessGuidance) {
                runCatching {
                    startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                }
            } else if (musicManager.esRadioActiva() && !musicManager.estaReproduciendo()) {
                musicManager.togglePlayPause()
            }
        }
    }

    private fun memoryOptimizationProtectedPackages(): Set<String> =
        HomeMemoryProtectedPackages.collect(
            dynamicPackages = listOf(
                packageName,
                musicManager.state.value.paqueteApp,
                musicManager.paquetePreferido.orEmpty(),
                profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, ""),
                profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV),
                prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH),
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, ""),
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, ""),
                JancarSystemClient.memoryAppPackage.value.orEmpty()
            ),
            oemPackages = JancarAppCatalog.memoryProtectedPackages
        )

    private fun configurarCanBusLogToggle() {
        views.safeRouteViewCard?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
        views.safeRouteViewClassic?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
        views.safeRouteViewPerformance?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
    }

    private fun alternarRegistroCanBusDesdeHome() {
        // FrameMetricsLogger (claude_proposal 2026-06-26): si hay una sesión FPS en curso, NO
        // arranques CAN aquí — su I/O de disco contaminaría la medición de frames (son excluyentes).
        if (com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger.isActive) {
            AlertUtils.show(applicationContext, "Registro FPS en curso — páralo en Ajustes antes de grabar CAN")
            return
        }
        when (DiagnosticRecordingPolicy.next(
            canActive = CanBusDiagnosticLogger.isAcceptingEvents,
            perfActive = com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.isActive,
            handoffInProgress = logHandoffInProgress || PerfProbe.isExporting || FrameMetricsLogger.isExporting,
            combinedOwned = CombinedDiagnosticRecording.ownsSession
        )) {
            DiagnosticRecordingPolicy.Action.START_CAN -> {
                CanBusDiagnosticLogger.startSession(this)
                performanceSafetyController.onCanLog(true)
                performanceSafetyController.refresh()
            }
            DiagnosticRecordingPolicy.Action.STOP_CAN_THEN_START_PERF -> requestCanToPerformanceHandoff()
            DiagnosticRecordingPolicy.Action.STOP_PERF -> stopPerformanceFromHome()
            DiagnosticRecordingPolicy.Action.STOP_COMBINED -> requestCombinedStopFromHome()
            DiagnosticRecordingPolicy.Action.IGNORE -> Unit
        }
    }

    private fun requestCombinedStopFromHome() {
        if (CanBusDiagnosticLogger.requiresLegacyWritePermission(applicationContext)) {
            logHandoffInProgress = true
            pendingCombinedStopAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_CAN_LOG_WRITE_STORAGE)
        } else {
            CombinedDiagnosticRecording.stop()
            performanceSafetyController.refresh()
        }
    }

    private fun requestCanToPerformanceHandoff() {
        logHandoffInProgress = true
        if (CanBusDiagnosticLogger.requiresLegacyWritePermission(applicationContext)) {
            pendingCanToPerfAfterPermission = true
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQ_CAN_LOG_WRITE_STORAGE
            )
            return
        }
        stopCanThenStartPerformance()
    }

    private fun stopCanThenStartPerformance() {
        val appCtx = applicationContext
        CanBusDiagnosticLogger.stopSession(silent = true, reason = "performance_handoff", onExport = { canSaved ->
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.start(appCtx)
            logHandoffInProgress = false
            if (!isDestroyed) performanceSafetyController.refresh()
            AlertUtils.show(
                appCtx,
                if (canSaved) "CAN guardado — registro Performance iniciado"
                else "CAN con error al guardar — registro Performance iniciado"
            )
        })
    }

    private fun stopPerformanceFromHome() {
        val appCtx = applicationContext
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.stop(this) { saved ->
            AlertUtils.show(appCtx, if (saved) "Performance guardado" else "No se pudo guardar Performance")
        }
        performanceSafetyController.refresh()
    }

    private fun sincronizarLedsFisicos(c: Int?) {
        val f = if (prefsCache.ledMode == "static") prefsCache.ledStaticColor else (c ?: Color.RED)
        ThemeManager.updatePhysicalButtonsColor(applicationContext, f)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    companion object {

        private val COLOR_TEXT_WARNING  = "#FFFF7043".toColorInt()
        private val COLOR_TEXT_MUTED    = "#66FFFFFF".toColorInt()

        private const val REQ_RECORD_AUDIO = 1001
        private const val REQ_CAN_LOG_WRITE_STORAGE = 1002
        private const val GATING_TACHO_MS = 25L
        private const val MUSIC_DIAGNOSTIC_HEARTBEAT_MS = 60_000L
        private const val THERMAL_WATCHDOG_INTERVAL_MS = 10_000L
        // Pasado este margen sin fix GPS nuevo, no se reduce el movimiento decorativo con una
        // velocidad antigua.


        // Movido a funciones de instancia
    }
}
