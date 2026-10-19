package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.core.content.edit
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.ui.home.HomePeriodicTasksController
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.BlackBirdApplication
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeAppFallbackController
import com.ruben.launcherruby.ui.home.HomeClockFormatter
import com.ruben.launcherruby.ui.home.telemetry.HomeNeedleSweepController
import com.ruben.launcherruby.ui.home.telemetry.NeedleSweepReading
import com.ruben.launcherruby.ui.home.map.HomeMapStartupGate
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy
import com.ruben.launcherruby.ui.home.memory.AndroidHomeMemoryOptimizationBackend
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizer
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizerController
import com.ruben.launcherruby.ui.home.memory.HomeMemoryProtectedPackages
import com.ruben.launcherruby.ui.home.HomePhoneCardController
import com.ruben.launcherruby.ui.home.profile.HomeProfileSwitchController
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeMemoryPressurePolicy
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.theme.HomeNightModeController
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.ui.home.theme.HomeArtworkAccentPolicy
import com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort
import com.ruben.launcherruby.ui.home.theme.HomeThemeMotionController
import com.ruben.launcherruby.ui.home.theme.HomeTransitionMotionPolicy
import com.ruben.launcherruby.ui.home.startup.HomeSecondaryReleaseReason
import com.ruben.launcherruby.ui.home.startup.HomeStagedStartupController
import com.ruben.launcherruby.ui.home.startup.HomeStartupPhasePolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationOwner
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationPolicy
import com.ruben.launcherruby.ui.home.startup.HomeShellPresentationController
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.home.startup.HomeStartupResumePolicy
import com.ruben.launcherruby.ui.home.startup.HomeResumeCoordinator
import com.ruben.launcherruby.ui.home.startup.HomeResumePort
import com.ruben.launcherruby.ui.home.startup.HomeResumeResult
import com.ruben.launcherruby.ui.home.startup.HomeStartupScheduler
import com.ruben.launcherruby.ui.home.startup.StartupOperation
import com.ruben.launcherruby.ui.home.startup.StartupOperationRunner
import com.ruben.launcherruby.ui.home.startup.HomeStartupPermissionsController
import com.ruben.launcherruby.ui.home.startup.StartupPermissionResultPolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupHealthController
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.home.telemetry.HomeThermalBudgetController
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingPolicy
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions
import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator
import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.MapStartupUiPolicy
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
import com.ruben.launcherruby.ui.home.navigation.HomeNavigationController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.activities.AppsActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity

/** Owns Home presentation; MapManager continues to own the map engine. */
internal class HomeDashboardCoordinator {
    private var activity: HomeActivity? = null
    private var detached = false
    private var viewRefs: HomeViews? = null
    private val host get() = checkNotNull(activity)
    private val views get() = checkNotNull(viewRefs)
    private var presentationScope: CoroutineScope? = null
    private val lifecycleScope: CoroutineScope
        get() = presentationScope ?: host.lifecycleScope.let { parent ->
            CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
        }.also { presentationScope = it }
    private val prefs get() = host.prefs
    private val profilePrefs get() = host.profilePrefs
    private val prefsCache get() = host.prefsCache
    private val profileSessionCoordinator get() = host.profileSessionCoordinator
    private val viewModel get() = host.viewModel
    private val telemetryCoordinator get() = host.telemetryCoordinator
    private val mediaCoordinator get() = host.mediaCoordinator
    private val autoLaunchController get() = host.autoLaunchController
    private val startupPermissionFollowUpGate get() = host.startupPermissionFollowUpGate

    val isAttached: Boolean get() = activity != null

    fun attach(activity: HomeActivity) {
        check(!detached && (this.activity == null || this.activity === activity))
        this.activity = activity
        viewRefs = activity.views
    }

    fun markProfileRefreshPending() { if (!detached) resumeCoordinator.markProfileRefreshPending() }

    private fun cancelPendingMapWork() {
        if (ui != null) activity?.window?.decorView?.let {
            it.removeCallbacks(mapInitializationRunnable)
            it.removeCallbacks(postMapStartupRunnable)
        }
        mapPreDraw?.removeListener()
        mapPreDraw = null
        backgroundPreDraw?.removeListener()
        backgroundPreDraw = null
        mapInitializationPending = false
        pendingMapSavedState = null
    }

    private fun activeRoot(): View? = when (val binding = ui) {
        is Binding.Classic -> binding.b.root
        is Binding.Card -> binding.b.root
        is Binding.Performance -> binding.b.root
        null -> null
    }

    private fun clearPresentationTree(view: View) {
        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        view.setOnTouchListener(null)
        view.animate().withEndAction(null).setListener(null).cancel()
        view.clearAnimation()
        view.isSelected = false
        when (view) {
            is com.ruben.launcherruby.ui.views.CircularGaugeView -> view.stopMotion()
            is com.ruben.launcherruby.ui.views.AngularTachoView -> view.setMotionActive(false)
            is com.ruben.launcherruby.ui.views.AnimatedGradientView -> view.pausarAnimador()
            is android.view.ViewStub -> view.setOnInflateListener(null)
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) clearPresentationTree(view.getChildAt(index))
        }
    }

    fun detach() {
        if (detached) return
        detached = true
        // Standalone teardown must disconnect producers before clearing their visual targets.
        if (ui != null) {
            PerfProbe.cancelStartupMapTrace()
            telemetryCoordinator.detach()
            mediaCoordinator.detach()
        }
        cancelPendingMapWork()
        presentationScope?.cancel()
        presentationScope = null
        observersJob?.cancel()
        observersJob = null
        recordingJob?.cancel()
        recordingJob = null
        periodicTasksControllerRef?.detach()
        needleSweepControllerRef?.cancel()
        stagedStartupControllerRef?.onDestroyed()
        phoneCardControllerRef?.onDestroy()
        themeMotionControllerRef?.onDestroy()
        activeDashboard?.destroy()
        activeDashboard = null
        navigationController.clear()
        performanceSafetyControllerRef?.clear()
        profileSwitchControllerRef?.close()
        nightModeControllerRef?.clear()
        appFallbackControllerRef?.dismissDialogs()
        startupPermissionsControllerRef?.dismissDialogs()
        mapManager?.liberar()
        mapManager = null
        mapPresentationControllerRef?.clear()
        mapPresentationControllerRef = null
        cruisePanel?.setMusicStripVisibilityListener(null)
        cruisePanel = null
        accentViews = emptyList()
        activeRoot()?.let(::clearPresentationTree)
        viewRefs?.clearDashboardViews()
        ui = null
        resumeCoordinatorRef = null
        clockFormatterRef = null
        stagedStartupControllerRef = null
        shellPresentationControllerRef = null
        performanceSafetyControllerRef = null
        periodicTasksControllerRef = null
        nightModeControllerRef = null
        appFallbackControllerRef = null
        memoryOptimizerControllerRef = null
        profileSwitchControllerRef = null
        phoneCardControllerRef = null
        startupPermissionsControllerRef = null
        startupHealthControllerRef = null
        needleSweepControllerRef = null
        themeMotionControllerRef = null
        viewRefs = null
        activity = null
    }

    // ── Layouts ───────────────────────────────────────────────────────────
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
        class Performance(val b: ActivityHomePerformanceBinding) : Binding()
    }
    private var ui: Binding? = null
    private val classicUi     get() = (ui as? Binding.Classic)?.b
    private val performanceUi get() = (ui as? Binding.Performance)?.b

    // ── ViewStubs para Instant Launch (v5.0) ──────────────────────────────
    private var mapPreDraw: androidx.core.view.OneShotPreDrawListener? = null
    private var backgroundPreDraw: androidx.core.view.OneShotPreDrawListener? = null
    private var observersJob: Job? = null
    private var recordingJob: Job? = null
    private var destructionPrepared = false
    private var mapInflated = false

    // ── Vistas resueltas (paso 1 del troceado: migrándose a HomeViews por grupos) ──

    private var graphicsQualityAtLastResume: String? = null
    private var hasResumedGraphicsPresentation = false
    private var artworkDominantColor: Int? = null
    private var artworkVibrantColor: Int? = null
    internal var artworkMusicModeAccentColor: Int? = null
    private var lastArtworkAccentTheme: String? = null
    private var lastArtworkAccentProfile: String? = null
    private var resumeCoordinatorInProgress = false
    private var prefsRefreshedDuringResume = false
    private var graphicsPresentationInProgress = false
    internal val classicDashboard get() = activeDashboard as? HomeClassicDashboardController
    private var activeDashboard: HomeDashboardPresentation? = null


    private var resumeCoordinatorRef: HomeResumeCoordinator? = null
    private val resumeCoordinator: HomeResumeCoordinator
        get() = resumeCoordinatorRef ?: run {
            HomeResumeCoordinator(object : HomeResumePort {
                override fun isHostAvailable() = activity != null && !host.isFinishing && !host.isDestroyed && ui != null
                override fun cancelPendingReturn() = autoLaunchController.cancelPendingReturn()
                override fun synchronizeActivityProfile() { profilePrefs.activeProfile }
                override fun hasDashboardChanged() = HomeMapSurfacePolicy.requiresRecreation(
                    currentDashboard = dashboardActual,
                    requestedDashboard = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO),
                    appliedCardMapEnabled = cardMapEnabledActual,
                    requestedCardMapEnabled = profilePrefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)
                )
                override fun synchronizeManagerProfile() { viewModel.synchronizeActiveProfile() }
                override fun registerTelemetry() = telemetryCoordinator.registerTelemetry()
                override fun resumeMode() = HomeStartupResumePolicy.resolve(
                    isSettled = stagedStartupController.isSettled,
                    essentialsCompleted = stagedStartupController.hasCompletedEssentials,
                    secondaryCompleted = stagedStartupController.hasCompletedSecondary
                )
                override fun readReverseState(): Boolean =
                    com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive.also {
                        telemetryCoordinator.updateReverseSnapshot(it)
                    }
                override fun beginResume() {
                    mediaCoordinator.musicStateCoordinator.invalidatePresentation()
                    activeDashboard?.resume()
                    stagedStartupController.onResumed()
                }
                override fun resumeMap() { mapManager?.reanudar() }
                override fun restoreEssentials() = restoreStartupEssentialsState()
                override fun restoreSecondary() = restoreStartupSecondaryState()
                override fun applyWarmPresentation() = applyWarmResumeState()
                override fun refreshTelemetrySource() = telemetryCoordinator.refreshTelemetrySource()
                override fun refreshPreferences() = refreshFunctionalHomeState()
                override fun applyTheme() = themeMotionController.applyTheme(prefsCache.uiTheme)
                override fun notifyAlbumProfile() = mediaCoordinator.albumArtController.onActiveProfileChanged()
                override fun resumeAlbum() {
                    mediaCoordinator.albumArtController.onResume()
                }
                override fun reapplyAlbum() = mediaCoordinator.albumArtController.reaplicarFondoMusicalActual()
                override fun suppressForReverse() = aplicarEstadoMarchaAtras(true)
                override fun onFailure(operation: String, error: Exception) {
                    PerfProbe.mark("Home.resume.$operation.failed:${error.javaClass.simpleName}")
                    Log.e("HomeActivity", "Home resume $operation failed", error)
                }
            })

        }.also { resumeCoordinatorRef = it }
    private var clockFormatterRef: HomeClockFormatter? = null
    private val clockFormatter: HomeClockFormatter
        get() = clockFormatterRef ?: run { HomeClockFormatter()
        }.also { clockFormatterRef = it }

    private val musicManager: MusicManager get() = viewModel.musicManager

    internal var mapManager: MapManager? = null
    private var mapPresentationControllerRef: HomeMapPresentationController? = null
    internal val mapPresentationController: HomeMapPresentationController
        get() = mapPresentationControllerRef ?: HomeMapPresentationController().also { mapPresentationControllerRef = it }
    private val navigationController = HomeNavigationController()
    private var mapFirstFrameReached = false
    private var mapInitializationPending = false
    private var startupPresentationOwner = HomeStartupPresentationOwner.SHELL
    private var pendingMapSavedState: Bundle? = null

    private var stagedStartupControllerRef: HomeStagedStartupController? = null
    private val stagedStartupController: HomeStagedStartupController
        get() = stagedStartupControllerRef ?: run {
            HomeStagedStartupController(
                scheduler = object : HomeStartupScheduler {
                    override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
                        host.window.decorView.postOnAnimationDelayed(runnable, delayMs)
                    }

                    override fun remove(runnable: Runnable) {
                        host.window.decorView.removeCallbacks(runnable)
                    }

                    override fun nowMs(): Long = SystemClock.elapsedRealtime()
                },
                canRun = {
                    activity != null && !detached && !destructionPrepared && host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        !host.isFinishing && !host.isDestroyed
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

        }.also { stagedStartupControllerRef = it }
    private val startupOperationRunner = StartupOperationRunner { name, error ->
        PerfProbe.mark(
            "Home.startup.operation.failed:$name:${error.javaClass.simpleName}"
        )
        Log.e("HomeActivity", "Startup operation $name failed", error)
    }
    private var shellPresentationControllerRef: HomeShellPresentationController? = null
    private val shellPresentationController: HomeShellPresentationController
        get() = shellPresentationControllerRef ?: run {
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

        }.also { shellPresentationControllerRef = it }
    private val mapInitializationRunnable = Runnable { initializePendingMapIfSafe() }
    private val postMapStartupRunnable = Runnable {
        if (activity != null && !detached && !destructionPrepared) {
            stagedStartupController.onMapSubmitted()
            mapInitializationRunnable.run()
        }
    }

    // ── Estado interno y Caché de UI (v4.4 Efficiency) ─────────────────────
    private var cacheUltimoReloj:     String? = null
    // Rendering del dashboard "performance" (gauges + textos de estado). Null salvo
    // cuando el binding activo es Performance. Ver HomePerformanceDashboardController.
    private val perfDashboard get() = activeDashboard as? HomePerformanceDashboardController
    private val cardDashboard get() = activeDashboard as? HomeCardDashboardController
    private val tripComputer = com.ruben.launcherruby.ui.home.telemetry.TripComputer()
    // Cruise panel (mini-player de música del modo safety en Performance). Null salvo
    // cuando el binding activo es Performance. Ver HomeCruisePanelController.
    internal var cruisePanel: com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController? = null
    private var diagnosticHomeToken = 0L
    private var performanceSafetyControllerRef: HomePerformanceSafetyController? = null
    private val performanceSafetyController: HomePerformanceSafetyController
        get() = performanceSafetyControllerRef ?: run {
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

        }.also { performanceSafetyControllerRef = it }

    private var periodicTasksControllerRef: HomePeriodicTasksController? = null
    private val periodicTasksController: HomePeriodicTasksController
        get() = periodicTasksControllerRef ?: run {
            HomePeriodicTasksController(host, object : HomePeriodicTasksController.Port {
                override fun updateClockNightModeAndMap() {
                    actualizarRelojYCalendario()
                    nightModeController.applyIfAutomatic()
                    actualizarFallbackMapa()
                }
                override fun isThermalWatchdogEnabled() = prefsCache.thermalWatchdogOn
                override suspend fun checkThermalHealth() = comprobarSaludTermica()
                override fun updateClassic(nowMillis: Long) {
                    val reading = viewModel.carManager.resolvedInstantConsumption(nowMillis)
                    classicDashboard?.renderVehicleReadings(viewModel.carManager.state.value.rangeKm, reading.reading)
                }
                override fun updatePerformanceTrip(nowMillis: Long) {
                    val speed = viewModel.carManager.resolvedTripSpeedSnapshot(nowMillis)
                    perfDashboard?.onTripTick(speed?.speedKmh, speed?.sampledAtMs, nowMillis)
                }
                override fun pausePerformanceTrip() { perfDashboard?.pauseTrip() }
                override fun refreshWeather() { viewModel.weatherManager.pedirConPrefs() }
            })

        }.also { periodicTasksControllerRef = it }

    private var nightModeControllerRef: HomeNightModeController? = null
    internal val nightModeController: HomeNightModeController
        get() = nightModeControllerRef ?: run {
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

        }.also { nightModeControllerRef = it }

    private var appFallbackControllerRef: HomeAppFallbackController? = null
    private val appFallbackController: HomeAppFallbackController
        get() = appFallbackControllerRef ?: run {
            // FIX BUG 4: profilePrefs compartido
            HomeAppFallbackController(host, lifecycleScope, profilePrefs)

        }.also { appFallbackControllerRef = it }

    // Presupuesto térmico/movimiento extraído de esta Activity (refactor 2026-07-06).
    // Las lambdas conservan EXACTAMENTE los efectos previos sobre views/controllers.
    internal fun createTelemetryThermalBudget(): HomeThermalBudgetController {
        return HomeThermalBudgetController(
            renderStatus = { texto, hot, tempC ->
                perfDashboard?.renderThermalStatus(texto, hot)
                views.txtThermalWarningGlobal?.visibility = if (hot) View.VISIBLE else View.GONE
                views.txtThermalWarningGlobal?.text =
                    if (hot) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
            },
            aplicarNivelesTermicos = { level ->
                classicDashboard?.setThermalLevel(level)
                mediaCoordinator.vinylController.setThermalLevel(level)
                mediaCoordinator.updateMiniEqualizerMotion()
                mediaCoordinator.radioWaveController.setThermalLevel(level)
                // THERMAL-CAM: cámara del mapa calmada (~5 Hz, umbral mayor) desde WARM.
                mapManager?.setCamaraCalmada(level != ThermalLevel.NORMAL)
                if (level == ThermalLevel.HOT) {
                    views.phoneAnimatedBackground?.pausarAnimador()
                }
                phoneCardController.onMotionPolicyChanged()
            },
            calmarDecoraciones = {
                cancelDecorativeTransitions()
                mediaCoordinator.updateMiniEqualizerMotion()
                mediaCoordinator.vinylController.onMotionPolicyChanged()
                mediaCoordinator.albumArtController.reevaluateBackdropTransition()
                views.animatedBackground?.pausarAnimador()
                views.musicAnimatedBackground
                    ?.takeIf { it !== views.animatedBackground }
                    ?.pausarAnimador()
                views.phoneAnimatedBackground?.pausarAnimador()
                mediaCoordinator.radioWaveController.ocultar()
                // FIX-RIPPLE-HMI: el ripple INFINITE de radares también es motion decorativo.
                mapManager?.setAnimacionesDecorativas(false)
            },
            restaurarPreferenciaMovimiento = themeMotionController::applyMotionPreference,
            refrescarDecoracionesMusica = {
                mediaCoordinator.vinylController.onPreferenceChanged()
            },
            isReverseActive = { telemetryCoordinator.reverseActive == true },
            reduceMotionWhileDriving = { prefsCache.reduceMotionWhileDriving },
            currentGpsSpeed = { telemetryCoordinator.speedSnapshot }
        )
    }

    private var memoryOptimizerControllerRef: HomeMemoryOptimizerController? = null
    private val memoryOptimizerController: HomeMemoryOptimizerController
        get() = memoryOptimizerControllerRef ?: run {
            val optimizer = HomeMemoryOptimizer(
                AndroidHomeMemoryOptimizationBackend(host.applicationContext)
            )
            HomeMemoryOptimizerController(
                scope = lifecycleScope,
                optimizeAction = optimizer::optimize,
                protectedPackages = ::memoryOptimizationProtectedPackages,
                inactivityOption = {
                    prefs.getSafeString(Prefs.Key.MEMORY_INACTIVITY, Prefs.Default.MEMORY_INACTIVITY)
                },
                beforeOptimize = AppIconCache::trim,
                feedback = { message -> AlertUtils.show(host.applicationContext, message) }
            )

        }.also { memoryOptimizerControllerRef = it }
    private var profileSwitchControllerRef: HomeProfileSwitchController? = null
    private val profileSwitchController: HomeProfileSwitchController
        get() = profileSwitchControllerRef ?: run {
            HomeProfileSwitchController(
                activity = host,
                profilePrefs = profilePrefs,
                sessionCoordinator = profileSessionCoordinator,
                scope = lifecycleScope
            )

        }.also { profileSwitchControllerRef = it }

    private var phoneCardControllerRef: HomePhoneCardController? = null
    private val phoneCardController: HomePhoneCardController
        get() = phoneCardControllerRef ?: run {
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
                    telemetryCoordinator.thermalBudget.motionSuppressedBySpeed
                },
                onVisibilityChanged = { publishFrameMetricsSection() },
                isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed }
            )

        }.also { phoneCardControllerRef = it }
    private var startupPermissionsControllerRef: HomeStartupPermissionsController? = null
    private val startupPermissionsController: HomeStartupPermissionsController
        get() = startupPermissionsControllerRef ?: run {
            HomeStartupPermissionsController(host, prefs) { result ->
                iniciarGPS()
                actualizarIconosEstado()
                startupPermissionFollowUpGate.onPermissionResult(result)
                val allowsFollowUp = StartupPermissionResultPolicy.allowsFollowUpPrompt(result)
                if (isStartupMotionAllowed()) {
                    mediaCoordinator.radioWaveController.gestionar(musicManager.state.value)
                } else {
                    mediaCoordinator.radioWaveController.ocultar()
                }
                if (allowsFollowUp) {
                    solicitarPermisoSiNecesario()
                }
            }

        }.also { startupPermissionsControllerRef = it }
    private var startupHealthControllerRef: HomeStartupHealthController? = null
    private val startupHealthController: HomeStartupHealthController
        get() = startupHealthControllerRef ?: run {
            HomeStartupHealthController(host, lifecycleScope, musicManager, viewModel.carManager)

        }.also { startupHealthControllerRef = it }

    internal var dashboardActual:   String? = null
    private var cardMapEnabledActual = Prefs.Default.CARD_MAP_ENABLED
    // FIX-MCU-TRANSITION: solo reaccionar a transiciones de marcha atrás,
    // no a cada emisión de McuState (freno/ACC/keys).

    private var cacheRealTelemetryState: TelemetryUiState? = null
    private var needleSweepControllerRef: HomeNeedleSweepController? = null
    private val needleSweepController: HomeNeedleSweepController
        get() = needleSweepControllerRef ?: run {
            HomeNeedleSweepController(
                applyValues = ::aplicarValoresSweep,
                currentReading = { cacheRealTelemetryState?.let { NeedleSweepReading(it.rpm, it.speed ?: 0) } },
                isHostDestroyed = { host.isDestroyed || host.isFinishing },
                onCompleted = {
                    activeDashboard?.invalidateTelemetryCache()
                    cacheRealTelemetryState?.let {
                        actualizarRpmVisual(it)
                    } ?: aplicarValoresSweep(0, null)
                }
            )

        }.also { needleSweepControllerRef = it }
    // FIX-PREFSCACHE: los ~11 campos cached* (tema, motion, wave, vinyl, formato hora,
    // dynamic background y unidades...) se centralizan en HomePrefsCache.
    // Se rellena en el constructor y se re-lee con refresh() en onResume(); los hot-paths

    private var themeMotionControllerRef: HomeThemeMotionController? = null
    internal val themeMotionController: HomeThemeMotionController
        get() = themeMotionControllerRef ?: run {
            HomeThemeMotionController(
                port = AndroidHomeThemeMotionPort(
                    scope = lifecycleScope,
                    views = views,
                    profilePrefs = profilePrefs,
                    accentViews = { accentViews },
                    classicDashboard = { classicDashboard },
                    applyProgressColor = mediaCoordinator::aplicarColorProgreso,
                    notifyMapThemeChanged = { mapManager?.notificarCambioTemaLauncher() },
                    isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed },
                    clearDynamicPaletteAction = { mediaCoordinator.albumArtController.clearDynamicPalette() },
                    reapplyMusicPaletteAction = { mediaCoordinator.albumArtController.reaplicarFondoMusicalActual() },
                    reevaluateBackdropAction = {
                        mediaCoordinator.albumArtController.reevaluateBackdropTransition()
                    },
                    phoneMotionAction = {
                        mediaCoordinator.updateMiniEqualizerMotion()
                        phoneCardController.onMotionPolicyChanged()
                        mediaCoordinator.vinylController.onMotionPolicyChanged()
                    },
                    manageRadioWaveAction = {
                        mediaCoordinator.radioWaveController.gestionar(musicManager.state.value)
                    },
                    hideRadioWaveAction = { mediaCoordinator.radioWaveController.ocultar() },
                    mapDecorativeMotionAction = { mapManager?.setAnimacionesDecorativas(it) }
                ),
                environment = ::themeMotionEnvironment,
                animatedBackgroundEnabled = {
                    prefsCache.animatedBgMode != Prefs.BG_MODE_OFF
                },
                isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed }
            )

        }.also { themeMotionControllerRef = it }

    private var accentViews: List<View> = emptyList()

    // FIX v3.4.5: Gating de Telemetría.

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

    fun onCreate(savedInstanceState: Bundle?) {
        PerfProbe.attachFrames(host, "Home") // PerfProbe (temporary diagnostic)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.binding.start")
        telemetryCoordinator.attach(host)
        val tipo = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        dashboardActual = tipo
        cardMapEnabledActual = profilePrefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)

        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )

        ui = when (tipo) {
            "card" -> Binding.Card(ActivityHomeCardBinding.inflate(host.layoutInflater).also { host.setContentView(it.root) })
            "performance" -> Binding.Performance(ActivityHomePerformanceBinding.inflate(host.layoutInflater).also { host.setContentView(it.root) })
            else -> Binding.Classic(ActivityHomeBinding.inflate(host.layoutInflater).also { host.setContentView(it.root) })
        }
        mediaCoordinator.attach(host)
        diagnosticHomeToken = DiagnosticGraphicsContext.home.register(when (requireNotNull(ui)) {
            is Binding.Card -> "card"
            is Binding.Performance -> "performance"
            is Binding.Classic -> "classic"
        })
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.contentView.ready:$tipo")

        // PERF: el windowBackground (@color/home_launch_bg) solo sirve para evitar
        // el flash blanco durante el arranque en frío. Una vez inflado el contenido
        // (raíz opaca a pantalla completa) queda tapado al 100%, así que dibujarlo
        // por frame es overdraw puro. Lo limpiamos para quitar una capa global.
        host.window.setBackgroundDrawable(null)

        initViews()
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.views.ready")
        applyShellPresentation()
        applyGraphicsQualityPresentation(allowEntryFeedback = false)

        scheduleMapInitializationAfterFirstFrame(savedInstanceState)

        limpiarFondoArranqueTrasPrimerFrame()
        PerfProbe.startupMilestone(StartupMilestone.DASHBOARD_READY)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.shell.ready")
    }

    /** Routes only public HOME/LAUNCHER intents; internal Home intents keep their state. */

    private fun scheduleMapInitializationAfterFirstFrame(savedInstanceState: Bundle?) {
        mapInitializationPending = true
        pendingMapSavedState = savedInstanceState
        publishStartupMapPhase(StartupMapPhase.DEFERRED)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.deferred")
        mapPreDraw = host.window.decorView.doOnPreDraw {
            mapPreDraw = null
            if (activity == null || destructionPrepared) return@doOnPreDraw
            mapFirstFrameReached = true
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.shell.preDraw")
            host.window.decorView.post(postMapStartupRunnable)
        }
    }

    private fun publishStartupMapPhase(
        phase: StartupMapPhase,
        failureClass: String? = null
    ) {
        PerfProbe.mapPhase(host.applicationContext, phase, failureClass)
        HomeStartupPhasePolicy.releaseReason(phase)
            ?.let(stagedStartupController::onMapSignal)
    }

    private fun runStartupEssentials() {
        startupOperationRunner.run("essentials.start_mark") { PerfProbe.mark("Home.startup.essentials.start") }
        startupOperationRunner.run("essentials.presentation_owner") { startupPresentationOwner = HomeStartupPresentationOwner.ESSENTIALS }
        startupOperationRunner.run("essentials.deferred_bindings", ::finishDeferredViewBindings)
        startupOperationRunner.run("essentials.buttons", ::configurarBotones)
        startupOperationRunner.run("essentials.clock") {
            periodicTasksController.startClock()
            periodicTasksController.startThermalWatchdog()
        }
        startupOperationRunner.run("essentials.observers", ::observarFlujosDeDatos)
        startupOperationRunner.run("essentials.telemetry", telemetryCoordinator::registerTelemetry)
        startupOperationRunner.run(essentialRuntimeOperations("essentials"))
        startupOperationRunner.run("essentials.auto_resume_callback") {
            mediaCoordinator.bindManagerCallbacks()
        }
        startupOperationRunner.run("essentials.auto_launch", autoLaunchController::schedulePostStartup)
        startupOperationRunner.run("essentials.health", startupHealthController::scheduleCheck)
        startupOperationRunner.run("essentials.milestone") { PerfProbe.startupMilestone(StartupMilestone.HOME_ESSENTIALS_READY) }
        startupOperationRunner.run("essentials.end_mark") { PerfProbe.mark("Home.startup.essentials.end") }
    }

    private fun runStartupSecondary(reason: HomeSecondaryReleaseReason) {
        startupOperationRunner.run("secondary.start_mark") { PerfProbe.mark("Home.startup.secondary.start:${reason.reportName}") }
        startupOperationRunner.run("secondary.weather_request") {
            viewModel.weatherManager.pedirConPrefs()
            periodicTasksController.startWeather()
        }
        startupOperationRunner.run("secondary.map_fusion", telemetryCoordinator::startFusion)
        startupOperationRunner.run("secondary.phone_card") { phoneCardController.start(lifecycleScope) }
        startupOperationRunner.run("secondary.deferred_clients") { (host.application as BlackBirdApplication).startDeferredClientsAfterHomeFrame() }
        startupOperationRunner.run("secondary.milestone") { PerfProbe.startupMilestone(StartupMilestone.SECONDARY_STARTUP_RELEASED) }
        startupOperationRunner.run("secondary.end_mark") { PerfProbe.mark("Home.startup.secondary.end:${reason.reportName}") }
    }

    private fun runStartupPermissions() {
        startupOperationRunner.run("permissions.flow") {
            if (!startupPermissionsController.requestIfNeeded()) {
                val allowed = startupPermissionsController.canContinueWithFollowUpPrompts()
                startupPermissionFollowUpGate.restoreFollowUpAllowed(allowed)
                if (allowed) solicitarPermisoSiNecesario()
            }
        }
        startupOperationRunner.run("permissions.milestone") { PerfProbe.startupMilestone(StartupMilestone.PERMISSION_FLOW_READY) }
    }

    private fun runStartupDecorative() {
        startupOperationRunner.run("decorative.presentation_owner") { startupPresentationOwner = HomeStartupPresentationOwner.DECORATIVE }
        startupOperationRunner.run("decorative.thermal_motion", telemetryCoordinator.thermalBudget::reaplicar)
        startupOperationRunner.run("decorative.theme_motion") {
            themeMotionController.applyTheme(prefsCache.uiTheme, reason = HomeThemeApplyReason.COLD_DECORATIVE)
        }
        startupOperationRunner.run("decorative.album_art", mediaCoordinator.albumArtController::reaplicarFondoMusicalActual)
        startupOperationRunner.run("decorative.effects", ::aplicarWowModeEfectos)
        startupOperationRunner.run("decorative.needle_sweep") { if (!performanceSafetyController.isActive) needleSweepController.start() }
        startupOperationRunner.run("decorative.leds") { sincronizarLedsFisicos(null) }
        startupOperationRunner.run("decorative.milestone") { PerfProbe.startupMilestone(StartupMilestone.DECORATIVE_STARTUP_READY) }
    }

    private fun startupOperation(
        name: String,
        action: () -> Unit
    ) = StartupOperation(name, action)

    internal fun isStartupMotionAllowed(): Boolean =
        !detached && !destructionPrepared && HomeStartupPresentationPolicy.allowsMotion(startupPresentationOwner)

    private fun essentialRuntimeOperations(prefix: String): List<StartupOperation> = listOf(
        startupOperation("$prefix.functional_state") { refreshFunctionalHomeState() },
        startupOperation("$prefix.thermal_budget") {
            telemetryCoordinator.thermalBudget.reaplicarSinMovimiento()
        },
        startupOperation("$prefix.music_start") { musicManager.iniciar() },
        startupOperation("$prefix.music_presentation") {
            mediaCoordinator.onMusicStateChanged(musicManager.state.value)
        },
        startupOperation("$prefix.music_foreground") {
            musicManager.onHomeForegroundChanged(true)
        },
        startupOperation("$prefix.radar_runtime") { telemetryCoordinator.ensureRadarRuntime() },
        startupOperation("$prefix.gps") { iniciarGPS() },
        startupOperation("$prefix.status_icons") { actualizarIconosEstado() }
    )

    private fun initializePendingMapIfSafe(): Boolean {
        if (activity == null || destructionPrepared) return false
        val canInitialize = HomeMapStartupGate.canInitialize(
            firstFrameReached = mapFirstFrameReached,
            lifecycleStarted = host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
            finishing = host.isFinishing,
            destroyed = host.isDestroyed,
            alreadyInitialized = mapManager != null || !mapInitializationPending
        )
        if (!canInitialize) return false

        mapInitializationPending = false
        if (HomeMapSurfacePolicy.requiresMap(dashboardActual, cardMapEnabledActual)) {
            MapDiagnostics.beginMapAttempt()
            mapPresentationController.onMapAttemptStarting()
            publishStartupMapPhase(StartupMapPhase.INFLATE_START)
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.inflate.start")
            val inflationSucceeded = try {
                inflarComponentesPesados()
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
            // Keep navigation, GPS indicators and volume alive without inflating MapView.
            if (dashboardActual == "card") bindCardMapPanel()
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
        backgroundPreDraw = host.window.decorView.doOnPreDraw {
            backgroundPreDraw = null
            if (activity != null && !destructionPrepared) host.window.setBackgroundDrawable(null)
        }
    }

    /**
     * MapView necesita onSaveInstanceState para preservar su
     * estado (tiles, posición, zoom) ante kills del LMK del AC8257.
     * Sin este guardado, al restaurar el proceso el mapa recarga la escena desde cero y
     * puede arrancar en lat 0/0 o con tiles corruptos.
     */
    fun onSaveInstanceState(outState: Bundle) {
        if (activity == null) return
        mapManager?.guardarEstado(outState)
    }

    private fun inflarComponentesPesados() {
        val inflated = cardDashboard?.inflateMapContent() ?: return
        if (!inflated) return
        mapInflated = true
        bindCardMapPanel()
    }

    private fun bindCardMapPanel() {
        telemetryCoordinator.bindIcons(views.iconGps, views.iconBluetooth)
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
        // FIX-FINDVIEWBYID-ROOT: NO usar host.window.decorView.rootView.
        // En ROMs de head unit Android 9 el DecorView añade capas intermedias
        // (status bar, navigation bar stubs) que en algunos casos no propagan
        // correctamente el árbol de vistas de la Activity hacia el Content Frame.
        // Buscar desde la raíz del binding garantiza el árbol correcto.
        // El ViewStub ya fue inflado antes de llegar aquí (en onCreate o en
        // inflarComponentesPesados), así que R.id.mapView ya existe en el árbol.
        val bindingRoot: android.view.View = when (val u = requireNotNull(ui)) {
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
            context = host,
            mapView = mv,
            onMapLoaded = loaded@{
                if (activity == null || destructionPrepared) return@loaded
                mapPresentationController.onMapLoaded()
                actualizarFallbackMapa()
                com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.loaded")
                val shield = activeRoot()?.findViewById<View>(R.id.mapFlashbangShield)
                val allowsMotion =
                    isStartupMotionAllowed() && prefsCache.motion.transitions
                if (allowsMotion) {
                    shield?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction { shield.visibility = View.GONE }
                } else {
                    shield?.visibility = View.GONE
                }
            },
            onAutoCenterPausedChanged = center@{ paused ->
                if (activity == null || destructionPrepared) return@center
                mapPresentationController.renderAutoCenterPaused(paused)
            },
            onStartupPhase = phase@{ phase, failureClass ->
                if (activity == null || destructionPrepared) return@phase
                publishStartupMapPhase(phase, failureClass)
                when (phase) {
                    StartupMapPhase.MAP_READY_CONFIGURED -> actualizarFallbackMapa()
                    StartupMapPhase.FAILED,
                    StartupMapPhase.UNAVAILABLE -> mapPresentationController.onMapInitializationFailed()
                    else -> Unit
                }
                if (MapStartupUiPolicy.shouldRefreshFallback(phase)) {
                    activeRoot()?.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE
                    actualizarFallbackMapa()
                }
            }
        ).also {
            mapPresentationController.startMapInitialization(MapDiagnostics.inspect(host))
            // The deferred map may not have existed when Home applied its thermal budget.
            it.setCamaraCalmada(telemetryCoordinator.thermalBudget.level != ThermalLevel.NORMAL)
            it.inicializar(savedInstanceState)
            it.updateRadarRecords(telemetryCoordinator.onMapAttached())
            it.setPreferenciaEstilo(
                profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
            )
            if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                it.iniciar()
            }
            // This map may be created after onResume and before the MCU collector starts.
            if (
                host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
            ) {
                it.reanudar()
            }
        }
        themeMotionController.applyMapMotionPreference()
        actualizarFallbackMapa()
        return true
    }

    private fun actualizarFallbackMapa() {
        if (!mapPresentationController.isBound) return
        mapPresentationController.render(MapDiagnostics.inspect(host))
    }

    fun onStart() {
        if (activity == null) return
        activeDashboard?.start()
        stagedStartupController.onStarted()
        val mapInitializedNow = initializePendingMapIfSafe()
        if (!mapInitializedNow) mapManager?.iniciar()
        resumeCoordinator.registerTelemetryIfReady(stagedStartupController.hasCompletedEssentials)
    }

    fun onStop() {
        if (activity == null) return
        stagedStartupController.onStopped()
        // FIX-PROGRESS-BG: el loop de progreso (1 Hz) vivía en lifecycleScope y
        // seguía despertando el Main Thread con la Activity invisible (música en
        // otra app encima). Se cancela aquí; al volver, repeatOnLifecycle re-colecta
        // musicManager.state → mediaCoordinator.onMusicStateChanged → actualizarProgreso lo relanza.
        mediaCoordinator.musicProgressController.detener()
        telemetryCoordinator.unregisterTelemetry()
        mapManager?.detener()
        mediaCoordinator.musicTextController.onStop()
    }

    fun onResume() {
        if (activity == null) return
        // Si el usuario volvió a Home tras la primera app, el segundo auto-launch
        // pendiente ya no debe quitarle el foco al vencer su temporizador.
        if ((ui != null) && !host.isFinishing) {
            autoLaunchController.onHomeResumed()
            musicManager.cancelAutoResumeReturn()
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
            (host.application as BlackBirdApplication).retryDeferredClientsAfterOutage()
            mediaCoordinator.hostResumed = true
            DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, true)
            views.tachoViewCard?.setMotionActive(true)
            if (!prefsRefreshedDuringResume) prefsCache.refresh()
            mediaCoordinator.updateMiniEqualizerMotion()
            mediaCoordinator.radioWaveController.onResume()
            mediaCoordinator.vinylController.onResume()
            themeMotionController.onResume()
            phoneCardController.onResume()
            applyGraphicsQualityPresentation(allowEntryFeedback = true)
        } else {
            mediaCoordinator.hostResumed = false
            mediaCoordinator.updateMiniEqualizerMotion()
            DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
            views.tachoViewCard?.setMotionActive(false)
            activeDashboard?.pause()
            mediaCoordinator.radioWaveController.detener()
            mediaCoordinator.vinylController.onPause()
            themeMotionController.onPause()
            phoneCardController.stop()
            stagedStartupController.onPaused()
        }
        if (result == HomeResumeResult.RECREATE) host.recreate()
    }

    private fun applyShellPresentation() {
        shellPresentationController.apply()
    }

    private fun applyGraphicsQualityPresentation(allowEntryFeedback: Boolean) {
        if ((ui == null) || graphicsPresentationInProgress) return
        graphicsPresentationInProgress = true
        try {
            applyGraphicsQualityPresentationNow(allowEntryFeedback)
        } finally {
            graphicsPresentationInProgress = false
        }
    }

    private fun applyGraphicsQualityPresentationNow(allowEntryFeedback: Boolean) {
        if (ui == null) return
        val dynamicMapZoom = profilePrefs.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM)
        mapManager?.setZoomDinamico(dynamicMapZoom)
        val root = activeDashboard?.root ?: return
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
            mediaCoordinator.albumArtController.clearArtworkThemeColor()
        }
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        synchronizeArtworkAccentSelection(theme)
        val themeColors = ThemeManager.getThemeColors(theme)
        val artworkColor = artworkDominantColor.takeIf { artworkAccentAllowed }
        val artworkVibrant = artworkVibrantColor.takeIf { artworkAccentAllowed }
        val surfaceAccent = artworkColor?.let {
            HomeArtworkAccentPolicy.resolve(it, themeColors.accent, artworkVibrant)
        } ?: themeColors.accent
        val weatherSurfaceAccent = surfaceAccent.takeIf { artworkColor != null }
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
                isTransitionMotionAllowed()
        )
        cardDashboard?.updateWeatherSurfaceAccent(weatherSurfaceAccent)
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
        mediaCoordinator.actualizarShuffleRepeat(musicManager.state.value)
        DiagnosticGraphicsContext.home.apply(diagnosticHomeToken, linkedMapOf(
            "profile" to profilePrefs.activeProfile,
            "dashboard" to DiagnosticGraphicsContext.home.current.dashboard,
            "mapSurfaceEnabled" to HomeMapSurfacePolicy.requiresMap(dashboardActual, cardMapEnabledActual).toString(),
            "mapDynamicZoom" to dynamicMapZoom.toString(),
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

    internal fun onArtworkThemeColorsChanged(dominantColor: Int?, vibrantColor: Int?) {
        if (activity == null || detached || destructionPrepared) return
        if (artworkDominantColor == dominantColor && artworkVibrantColor == vibrantColor) return
        artworkDominantColor = dominantColor
        artworkVibrantColor = vibrantColor
        if (ui != null) applyGraphicsQualityPresentation(allowEntryFeedback = false)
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
        if (selectionChanged) mediaCoordinator.albumArtController.suppressArtworkThemeColorForCurrentArtwork()
    }

    private fun refreshFunctionalHomeState() {
        // Cachear preferencias para evitar lectura en Main Thread en paths calientes
        // FIX-PREFSCACHE: snapshot único de las prefs de hot-path (antes ~11 asignaciones cached*).
        if (!resumeCoordinatorInProgress || !prefsRefreshedDuringResume) {
            prefsCache.refresh()
            if (resumeCoordinatorInProgress) prefsRefreshedDuringResume = true
        }
        telemetryCoordinator.setWatchdogEnabled(prefsCache.thermalWatchdogOn)
        telemetryCoordinator.applyRadarPreference()
        applyStaticProfileState()
        refreshDrivingMotion()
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
        activeDashboard?.setSpeedUnit(prefsCache.velocidadEsKm)
        classicDashboard?.setSpeedVisible(showSpeed)
        views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        views.txtKmh?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )
        host.window.ocultarBarrasSistema()
        // Re-evaluar día/noche al volver a Home o completar Essentials. Es no-op
        // cuando el estado no cambió y actualiza Maps si ya terminó su inflate.
        nightModeController.apply()
    }

    private fun restoreStartupEssentialsState() {
        startupOperationRunner.run("resume.essentials.auto_launch", autoLaunchController::schedulePostStartup)
        startupOperationRunner.run(essentialRuntimeOperations("resume.essentials"))
    }

    private fun restoreStartupSecondaryState() {
        startupOperationRunner.run("resume.secondary.weather_request") {
            viewModel.weatherManager.pedirConPrefs()
            periodicTasksController.startWeather()
        }
        startupOperationRunner.run("resume.secondary.map_fusion", telemetryCoordinator::startFusion)
        startupOperationRunner.run("resume.secondary.phone_card") { phoneCardController.start(lifecycleScope) }
    }

    private fun applyWarmResumeState() {
        if (!prefsRefreshedDuringResume) {
            prefsCache.refresh()
            prefsRefreshedDuringResume = resumeCoordinatorInProgress
        }
        telemetryCoordinator.setWatchdogEnabled(prefsCache.thermalWatchdogOn)
        synchronizeArtworkAccentSelection()
        publishFrameMetricsSection()
        actualizarFallbackMapa()
        telemetryCoordinator.thermalBudget.reaplicar()
        themeMotionController.applyTheme(prefsCache.uiTheme, onlyIfChanged = true)
        aplicarWowModeEfectos()
        val musicState = mediaCoordinator.musicStateCoordinator.currentState ?: musicManager.state.value
        // INSTRUMENTACIÓN BUG #2/#3: marca el momento del refresco SÍNCRONO de controles en onResume,
        // que corre ANTES de que iniciar() resincronice la sesión activa. Si aquí la fuente sigue
        // siendo la radio/proxy (esRadio=true) tras abrir Spotify, confirma la condición de carrera.
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MUSIC_RESUME statePkg=${musicState.paqueteApp} [${musicManager.diagnosticoFuente()}]")
        }
        mediaCoordinator.vinylController.onPreferenceChanged()

        navigationController.render(NavigationState.state.value)

        sincronizarLedsFisicos(null)
    }

    fun onPause() {
        if (activity == null) return
        mediaCoordinator.pauseLibrary()
        mediaCoordinator.hostResumed = false
        cancelDecorativeTransitions()
        mediaCoordinator.updateMiniEqualizerMotion()
        DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
        if (ui != null) views.tachoViewCard?.setMotionActive(false)
        mediaCoordinator.radioWaveController.detener()
        mediaCoordinator.vinylController.onPause()
        themeMotionController.onPause()
        phoneCardController.stop()
        stagedStartupController.onPaused()
        musicManager.onHomeForegroundChanged(false)
        activeDashboard?.pause()
        mediaCoordinator.albumArtController.onPause()
    }

    fun afterPause() {
        if (activity == null) return
        FrameMetricsLogger.setSection(FrameMetricsLogger.SECTION_DASHBOARD)
        // FIX-A4: Pausar/cancelar animators INFINITE para que no mantengan
        // referencias fuertes a views de la Activity mientras está en background.
        // Sin esto, el LMK del AC8257 no puede reclamar la Activity.
        telemetryCoordinator.stopFusion()
        detenerGPS()
        mapManager?.pausar()
    }

    fun onTrimMemory(level: Int) {
        if (activity == null) return
        mapManager?.bajaMemoria()
        // Liberar recursos regenerables con UI oculta y bajo presión severa también en foreground.
        // Los RUNNING_* siguen siendo señales necesarias para Android 9/AC8257.
        // La view sigue reteniendo el icono visible aunque se vacíe la caché regenerable.
        if (HomeMemoryPressurePolicy.shouldReleaseUiResources(level)) {
            AppIconCache.trim()
            mediaCoordinator.albumArtController.onTrimMemory()
        }
    }

    fun prepareDestroy() {
        if (activity == null || destructionPrepared) return
        destructionPrepared = true
        mediaCoordinator.destroyLibrary()
        DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
        if (ui == null) {
            // La redirección al selector ocurre antes de inflar Home. No crear
            // controladores ni ViewModel solo para destruirlos.
            PerfProbe.cancelStartupMapTrace()
            return
        }
        phoneCardController.onDestroy()
        phoneCardControllerRef = null
        themeMotionController.onDestroy()
        themeMotionControllerRef = null
        stagedStartupController.onDestroyed()
        stagedStartupControllerRef = null
        telemetryCoordinator.releaseRadar()
        cancelPendingMapWork()
        PerfProbe.cancelStartupMapTrace()
        needleSweepController.cancel()
        needleSweepControllerRef = null
        mediaCoordinator.musicTextController.clear()
        navigationController.clear()
        performanceSafetyController.clear()
        performanceSafetyControllerRef = null
        profileSwitchController.close()
        profileSwitchControllerRef = null
        nightModeController.clear()
        nightModeControllerRef = null
        activeDashboard?.destroy()
        activeDashboard = null
    }

    fun destroy() {
        if (activity == null || ui == null) { detach(); return }
        // FIX-A4+M1: Cancelar animators INFINITE para liberar referencias a views.
        mediaCoordinator.releasePlaybackUi()
        telemetryCoordinator.detach()
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MAP_RELEASE home_start managerPresent=${mapManager != null}")
        }
        mapManager?.liberar()
        mapManager = null
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MAP_RELEASE home_done")
        }
        mapPresentationControllerRef?.clear()
        mapPresentationControllerRef = null
        // FIX: cerrar selector de música para que coroutines pendientes no
        // accedan a un PopupWindow ya dismissed.
        mediaCoordinator.dismissSelector()
        // FIX-AUDIT-4: cerrar diálogos modales de los controllers para no filtrar
        // ventanas si la Activity se destruye/recrea con uno abierto.
        appFallbackController.dismissDialogs()
        startupPermissionsController.dismissDialogs()
        mediaCoordinator.detach()
        // La marca de auto-launch pertenece al arranque de la radio, no a esta Activity.
        // También se llega aquí al abrir el selector de perfiles con finish().
        autoLaunchController.destroy()
        detach()
    }

    fun onLowMemory() {
        if (activity == null) return
        mapManager?.bajaMemoria()
        // En presión severa también soltamos cachés regenerables aunque Home siga visible.
        // No reciclamos drawables ni bitmaps asignados a las Views actuales.
        AppIconCache.trim()
        mediaCoordinator.albumArtController.onLowMemory()
    }

    private fun initViews() {
        cruisePanel = null   // solo se construye en el binding Performance (abajo)
        activeDashboard = when (val u = requireNotNull(ui)) {
            is Binding.Classic -> {
                val b = u.b
                HomeClassicDashboardController(
                    context = host,
                    lifecycleScope = lifecycleScope,
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) }
                ).also {
                    it.bindShell()
                    views.txtVelocidad = null
                    views.txtTiempoDock = null
                    views.stubMapView = null
                    views.btnModoNoche = null
                }
            }
            is Binding.Card -> {
                val b = u.b
                HomeCardDashboardController(
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) },
                    onMapZoomIn = { mapManager?.zoomIn() },
                    onMapZoomOut = { mapManager?.zoomOut() },
                    onMapVolume = {
                        (host.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            android.media.AudioManager.ADJUST_SAME,
                            android.media.AudioManager.FLAG_SHOW_UI
                        )
                    },
                    onMapCenter = { mapManager?.centrarEnMiUbicacion() }
                ).also {
                    it.bindShell()
                    it.setMapSurfaceEnabled(cardMapEnabledActual)
                }
            }
            is Binding.Performance -> {
                val b = u.b
                HomePerformanceDashboardController(b, views, tripComputer,
                    renderCruiseWeather = { cruisePanel?.onWeatherUi(it) },
                    resolveConsumption = { viewModel.carManager.resolvedInstantConsumption(it).reading }).also {
                    it.bindShell()
                    it.bindTripReset()
                    cruisePanel = com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController(
                        b,
                        musicManager,
                        host.applicationContext
                    ).also { panel ->
                        panel.bind()
                        panel.setMusicStripVisibilityListener {
                            mediaCoordinator.albumArtController.onBackdropHostVisibilityChanged()
                        }
                    }
                }
            }
        }
    }

    /** Presentation-only bindings intentionally wait until the dashboard is visible. */
    private fun finishDeferredViewBindings() {
        mediaCoordinator.nativeRadioPresentationController.cacheDefaults()
        telemetryCoordinator.bindIcons(views.iconGps, views.iconBluetooth)
        mediaCoordinator.bindViews()
        accentViews = buildAccentViews()
        applyThemeAccents()
    }

    private fun applyThemeAccents() {
        accentViews = buildAccentViews()
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val colors = ThemeManager.getThemeColors(theme)
        val accentTextColor = ThemeManager.getSafeAccentTextColor(theme, colors.accent)
        ThemeManager.applyAccentColor(accentViews, colors.accent, accentTextColor, colors.accentStateList)
        mediaCoordinator.aplicarColorProgreso(colors.accent)
        // Keep an active Spotify mark in sync after the accent pass without creating
        // the icon controller before music UI has been initialized.
        mediaCoordinator.refreshIconTheme(theme)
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
            views.txtVelocidad?.setTextColor(android.graphics.Color.WHITE)
            views.txtKmh?.setTextColor(android.graphics.Color.WHITE)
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

    private fun observarFlujosDeDatos() {
        observersJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            host.repeatOnLifecycle(Lifecycle.State.STARTED) {
                mediaCoordinator.observeMusic(this)
                if (views.txtNextTrack != null) {
                    mediaCoordinator.observeNextTrack(this)
                }
                launch { viewModel.weatherUiState.collectLatest { onWeatherUiStateChanged(it) } }
                telemetryCoordinator.observeTelemetry(this)
                mediaCoordinator.observeArtwork(this)
                telemetryCoordinator.observeMcu(this)
                launch { MapSafetyState.state.collectLatest { onMapSafetyStateChanged(it) } }
                launch { NavigationState.state.collectLatest { s -> navigationController.render(s) } }
                launch { CanBusDiagnosticLogger.state.collectLatest { onCanBusLoggerStateChanged(it) } }
                launch { CombinedDiagnosticRecording.state.collectLatest { performanceSafetyController.refresh() } }
                launch { DiagnosticRecordingTransitions.state.collectLatest { performanceSafetyController.refresh() } }
            }
        }
        periodicTasksController.startDashboard(when (requireNotNull(ui)) {
            is Binding.Classic -> HomePeriodicTasksController.Dashboard.CLASSIC
            is Binding.Performance -> HomePeriodicTasksController.Dashboard.PERFORMANCE
            else -> HomePeriodicTasksController.Dashboard.CARD
        })
    }

    private fun onMapSafetyStateChanged(state: MapSafetyState.State) {
        performanceSafetyController.onMapSafetyState(state)
    }

    private fun onCanBusLoggerStateChanged(state: CanBusDiagnosticLogger.SessionState) {
        performanceSafetyController.onCanLog(state.active)
    }

    /**
     * Aplica (idempotente) el efecto de marcha atrás. Se invoca tanto en la TRANSICIÓN
     * (onMcuStateChanged) como al volver a Home con la marcha atrás aún activa (onResume),
     * donde el collector descarta el estado por repetido: sin re-aplicarlo, el mapa y las
     * animaciones que onResume reanudó quedarían vivos con la marcha atrás puesta.
     */
    internal fun aplicarEstadoMarchaAtras(reverseActive: Boolean) {
        if (activity == null || detached || destructionPrepared) return
        mediaCoordinator.updateMiniEqualizerMotion()
        mediaCoordinator.vinylController.onMotionPolicyChanged()
        mediaCoordinator.albumArtController.reevaluateBackdropTransition()
        if (reverseActive) {
            cancelDecorativeTransitions()
            phoneCardController.onMotionPolicyChanged()
            views.animatedBackground?.pausarAnimador()
            views.musicAnimatedBackground
                ?.takeIf { it !== views.animatedBackground }
                ?.pausarAnimador()
            mediaCoordinator.radioWaveController.ocultar()
            mapManager?.pausar()
        } else {
            themeMotionController.applyMotionPreference()
            if (isStartupMotionAllowed()) {
                mediaCoordinator.radioWaveController.gestionar(musicManager.state.value)
            }
            // FIX-MCU-LIFECYCLE: el collector sigue vivo entre onPause y onStop
            // (repeatOnLifecycle STARTED). Sin esta guardia podíamos hacer
            // mapView.onResume() con la Activity pausada — violación de ciclo de
            // vida del MapView (contexto GL) en el GE8300. onResume() de la
            // Activity ya llama a mapManager.reanudar() cuando toca.
            if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                mapManager?.reanudar()
            }
        }
    }

    internal fun renderTelemetryState(state: TelemetryUiState) {
        if (activity == null || detached || destructionPrepared) return
        mediaCoordinator.onDrivingStateChanged()
        perfDashboard?.onStatus(state.status)
        performanceSafetyController.onRange(state.rangeKm)

        if (state.requiresWeatherFallback) {
            viewModel.weatherManager.actualizarTemperaturaCanbus(null)
        } else {
            viewModel.weatherManager.actualizarTemperaturaCanbus(
                state.ambientTemp.takeIf(HomeTelemetryFormatter::isKnownTelemetry)
            )
        }

        if (needleSweepController.isActive) {
            cacheRealTelemetryState = state
        } else {
            actualizarRpmVisual(state)
        }

        nightModeController.onLightsChanged(
            HomeTelemetryFormatter.telemetryBooleanOrNull(state.lightsMask)
        )
        actualizarIconosEstadoSiProcede()
        refreshDrivingMotion()
    }

    private fun actualizarRpmVisual(state: TelemetryUiState) {
        activeDashboard?.renderTelemetry(state, SystemClock.uptimeMillis())
    }

    private fun aplicarValoresSweep(rpm: Int, speed: Int?) {
        activeDashboard?.renderSweep(rpm, speed)
    }

    private suspend fun comprobarSaludTermica() {
        telemetryCoordinator.checkThermalHealth()
    }

    private fun onWeatherUiStateChanged(state: WeatherUiState) {
        activeDashboard?.renderWeather(state)
    }

    /**
     * Fija el apartado del FrameMetricsLogger = estado de pantalla completa actual (modo de Home +
     * overlay de phone card). NO se atribuye por sub-elemento (mapa/música/fondo co-renderizan en el
     * mismo frame); ver FrameSectionPolicy. Se llama al inflar, al volver a Home y al cambiar la card.
     */
    private fun publishFrameMetricsSection() {
        if (ui == null) return
        val homeSection = when (requireNotNull(ui)) {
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

    fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (activity == null) return
        if (startupPermissionsController.onRequestPermissionsResult(requestCode, grantResults)) return
        when (requestCode) {
            REQ_RECORD_AUDIO -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (granted && isStartupMotionAllowed()) {
                    mediaCoordinator.radioWaveController.gestionar(musicManager.state.value)
                }
            }
            REQ_CAN_LOG_WRITE_STORAGE -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                DiagnosticRecordingTransitions.permissionResult(granted)
                performanceSafetyController.refresh()
            }
        }
    }

    private val decorativeMotionGate = com.ruben.launcherruby.ui.home.telemetry.HomeDrivingMotionGate()

    private fun refreshDrivingMotion() {
        telemetryCoordinator.thermalBudget.onSpeedChanged(viewModel.carManager.resolvedSpeedSnapshot()?.speedKmh)
        val allowed = isTransitionMotionAllowed()
        if (decorativeMotionGate.shouldCancel(allowed)) cancelDecorativeTransitions()
    }

    internal fun isTransitionMotionAllowed(): Boolean = !detached && activity != null && mediaCoordinator.hostResumed &&
        HomeTransitionMotionPolicy.allowsTransition(
            startupMotionAllowed = isStartupMotionAllowed(),
            transitionsEnabled = prefsCache.motion.transitions,
            thermalHot = telemetryCoordinator.thermalBudget.level == ThermalLevel.HOT,
            suppressedBySpeed = telemetryCoordinator.thermalBudget.motionSuppressedBySpeed,
            reverseActive = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
        )

    private fun cancelDecorativeTransitions() {
        decorativeMotionGate.forceCancel()
        mediaCoordinator.musicTextController.onStop()
        activeDashboard?.root?.let {
            HomeGraphicsQualityStyler.cancelEntryFeedback(it, dashboardActual ?: Prefs.Default.DASHBOARD_TIPO)
        }
    }

    private fun themeMotionEnvironment() = HomeThemeMotionController.Environment(
        animatedBackgroundEnabled = prefsCache.animatedBgMode != Prefs.BG_MODE_OFF,
        canvasIntensity = prefsCache.musicCanvasIntensity,
        musicCanvasActive = mediaCoordinator.albumArtController.isMusicCanvasActivo(),
        startupMotionAllowed = isStartupMotionAllowed(),
        ambientMotionEnabled = prefsCache.motion.ambient,
        musicPlaying = musicManager.estaReproduciendo(),
        mapMotionEnabled = prefsCache.motion.map,
        thermalHot = telemetryCoordinator.thermalBudget.level == ThermalLevel.HOT,
        suppressedBySpeed = telemetryCoordinator.thermalBudget.motionSuppressedBySpeed,
        reverseActive = JancarMcuEventMonitor.state.value.reverseActive
    ).also {
        DiagnosticGraphicsContext.home.motion(diagnosticHomeToken, it.musicCanvasActive,
            it.musicPlaying, it.startupMotionAllowed, it.suppressedBySpeed)
    }

    internal fun colorAcentoActual(): Int {
        val themeName = prefsCache.uiTheme
        return ThemeManager.getThemeColors(themeName).accent
    }

    internal fun onGpsSpeedChanged(speedKmh: Int?) {
        if (activity == null || detached || destructionPrepared) return
        activeDashboard?.onGpsSpeed(speedKmh)
        refreshDrivingMotion()
    }

    internal fun onGpsLocationChanged(location: android.location.Location) {
        if (activity == null || detached || destructionPrepared) return
        mediaCoordinator.onDrivingStateChanged()
        if (location.hasBearing()) classicDashboard?.renderBearing(location.bearing)
    }

    internal fun onGnssSignalChanged(signal: com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot) {
        if (activity == null || detached || destructionPrepared) return
        classicDashboard?.onGnssSignal(signal)
    }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        telemetryCoordinator.startGps()
    }

    private fun detenerGPS() {
        telemetryCoordinator.stopGps()
    }

    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        telemetryCoordinator.updateStatusIcons()
    }

    private fun actualizarIconosEstadoSiProcede() {
        telemetryCoordinator.updateStatusIconsIfNeeded()
    }

    private fun actualizarRelojYCalendario() {
        // FIX HOT-PATH: antes leía profilePrefs.getString() en Main Thread cada 30 s
        // dentro de repeatOnLifecycle. Ahora usa caché de onResume().
        val clock = clockFormatter.snapshot(prefsCache.formatoHora)

        if (clock.time != cacheUltimoReloj) {
            views.txtClock?.text = clock.time
            cacheUltimoReloj = clock.time
            // Cruise panel (Performance): fecha bajo la hora del strip de tiempo.
            perfDashboard?.renderDate("${clock.dayName}, ${clock.dayNumber} ${clock.month}")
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
        runCatching { host.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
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
        views.btnApps.setBounceClickListener { host.startActivity(Intent(host, AppsActivity::class.java)) }
        views.btnMusic.setBounceClickListener { mediaCoordinator.musicAppSelectorController.openActiveOrSelector(it) }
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
        views.btnSettings.setBounceClickListener { host.startActivity(Intent(host, SettingsActivity::class.java)) }
        views.btnProfile?.let { profileBtn ->
            profileSwitchController.bind(profileBtn, views.btnProfileTouchTarget ?: profileBtn)
        }
        mediaCoordinator.bindControls()
        configurarCanBusLogToggle()
        mediaCoordinator.bindWidgetAccess()
    }

    private fun memoryOptimizationProtectedPackages(): Set<String> =
        HomeMemoryProtectedPackages.collect(
            dynamicPackages = listOf(
                host.packageName,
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
            AlertUtils.show(host.applicationContext, "Registro FPS en curso — páralo en Ajustes antes de grabar CAN")
            return
        }
        when (DiagnosticRecordingPolicy.next(
            canActive = CanBusDiagnosticLogger.isAcceptingEvents,
            perfActive = com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.isActive,
            handoffInProgress = DiagnosticRecordingTransitions.isBusy ||
                (CanBusDiagnosticLogger.state.value.active && !CanBusDiagnosticLogger.isAcceptingEvents) ||
                PerfProbe.isExporting || FrameMetricsLogger.isExporting,
            combinedOwned = CombinedDiagnosticRecording.ownsSession
        )) {
            DiagnosticRecordingPolicy.Action.START_CAN -> {
                CanBusDiagnosticLogger.startSession(host)
                performanceSafetyController.onCanLog(true)
                performanceSafetyController.refresh()
            }
            DiagnosticRecordingPolicy.Action.STOP_CAN_THEN_START_PERF -> requestRecordingTransition(RecordingTransitionCoordinator.Target.PERFORMANCE)
            DiagnosticRecordingPolicy.Action.STOP_PERF -> {
                DiagnosticRecordingTransitions.stopPerformance(host.applicationContext)
                performanceSafetyController.refresh()
            }
            DiagnosticRecordingPolicy.Action.STOP_COMBINED -> requestRecordingTransition(RecordingTransitionCoordinator.Target.STOP_COMBINED)
            DiagnosticRecordingPolicy.Action.IGNORE -> Unit
        }
    }

    private fun requestRecordingTransition(target: RecordingTransitionCoordinator.Target) {
        recordingJob = lifecycleScope.launch {
            if (DiagnosticRecordingTransitions.request(host.applicationContext, target) ==
                RecordingTransitionCoordinator.Result.REQUEST_PERMISSION) {
                host.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_CAN_LOG_WRITE_STORAGE)
            }
            performanceSafetyController.refresh()
        }
    }

    internal fun sincronizarLedsFisicos(c: Int?) {
        val f = if (prefsCache.ledMode == "static") prefsCache.ledStaticColor else (c ?: Color.RED)
        ThemeManager.updatePhysicalButtonsColor(host.applicationContext, f)
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (activity == null) return
        if (hasFocus) host.window.ocultarBarrasSistema()
    }

    companion object {

        internal const val REQ_RECORD_AUDIO = 1001
        private const val REQ_CAN_LOG_WRITE_STORAGE = 1002
        // Pasado este margen sin fix GPS nuevo, no se reduce el movimiento decorativo con una
        // velocidad antigua.

        // Movido a funciones de instancia
    }
}
