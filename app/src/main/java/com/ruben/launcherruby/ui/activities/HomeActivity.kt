package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.core.theme.ScreenBrightnessPolicy
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.dashboard.HomeDashboardCoordinator
import com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator
import com.ruben.launcherruby.ui.home.startup.HomeStartupTasks
import com.ruben.launcherruby.ui.home.startup.HomeAutoLaunchController
import com.ruben.launcherruby.ui.home.startup.StartupPermissionFollowUpGate
import com.ruben.launcherruby.ui.legal.LegalNoticeController
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchPolicy
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchTarget
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import android.content.pm.PackageManager
import android.view.View
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.ui.home.HomePeriodicTasksController
import com.ruben.launcherruby.BlackBirdApplication
import com.ruben.launcherruby.ui.home.HomeAppFallbackController
import com.ruben.launcherruby.ui.home.profile.HomeProfileSwitchController
import com.ruben.launcherruby.ui.home.HomeMemoryPressurePolicy
import com.ruben.launcherruby.ui.home.startup.HomeResumeResult
import com.ruben.launcherruby.ui.home.startup.HomeStartupPermissionsController
import com.ruben.launcherruby.ui.home.startup.HomeStartupHealthController
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.home.telemetry.HomeThermalBudgetController
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.location.GpsFixAdmissionGate
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.features.spotify.SpotifyServices
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.hardware.obd.ObdLiveStage
import com.ruben.launcherruby.hardware.obd.ObdLiveState
import com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
import com.ruben.launcherruby.ui.home.navigation.HomeNavigationController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.home.dashboard.*
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner

class HomeActivity : AppCompatActivity() {
    internal val views = HomeViews()

    internal val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }

    internal val profilePrefs by lazy { ProfilePrefsManager(this) }

    internal val profileSessionCoordinator by lazy {
        ProfileSessionCoordinator(SharedPreferencesProfileSessionStore(prefs))
    }

    private val autoLaunchDelegate = lazy {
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
            isLauncherForeground = {
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            },
            isUserBusyInSettings = { SettingsActivity.enPrimerPlano },
            isStartupUiReady = {
                dashboardCoordinator.isAttached && !dashboardCoordinator.destructionPrepared &&
                    hasWindowFocus() && startupPermissionsControllerRef?.isPending != true && startupTasks.stages.isSettled
            },
            onStartupLaunchSettled = { window.decorView.post { restoreCardFreeformIfReady() } }
        )
    }

    internal val autoLaunchController by autoLaunchDelegate
    internal fun cancelAutoLaunch() { if (autoLaunchDelegate?.isInitialized() == true) autoLaunchController.destroy() }

    internal val viewModel: HomeViewModel by lazy {
        ViewModelProvider(this)[HomeViewModel::class.java]
    }

    internal val startupPermissionFollowUpGate = StartupPermissionFollowUpGate()

    internal val telemetryCoordinator = HomeTelemetryCoordinator()

    internal val prefsCache by lazy { HomePrefsCache(profilePrefs, prefs) }

    internal var mediaCoordinator = HomeMediaCoordinator()
    private val musicManager: MusicManager get() = viewModel.musicManager
    internal val dashboardCoordinator = HomeDashboardCoordinator()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PerfProbe.startupMilestone(StartupMilestone.HOME_STARTED)
        if (LegalNoticeController(this).shouldShowOnFirstInstall(prefs)) {
            HomeFreeformController.clearPendingDismissAfterRecreate()
            startActivity(MainActivity.profileSelectorIntent(this))
            finish()
            return
        }
        if (routeSystemEntry(initialCreate = true)) {
            HomeFreeformController.clearPendingDismissAfterRecreate()
            return
        }
        attachDashboard()
        initializeHome(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (dashboardCoordinator.isAttached && !FreeformMapWindowLauncher.isDismissFreeformIntent(intent)) {
            dashboardCoordinator.freeformController.markNeedsRestore()
        }
        routeSystemEntry(initialCreate = false)
    }

    override fun startActivity(intent: Intent) {
        super.startActivity(intent)
        if (dashboardCoordinator.isAttached &&
            dashboardCoordinator.isCardFreeformActive &&
            !FreeformMapWindowLauncher.isDismissFreeformIntent(intent)
        ) {
            dashboardCoordinator.freeformController.markNeedsRestore()
        }
    }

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
                val configuredPackage = prefs.getString(
                    MainProfileLaunchPolicy.packagePreferenceKey(action.profile),
                    null
                )
                if (
                    action.profile != profilePrefs.activeProfile ||
                    MainProfileLaunchPolicy.resolveTarget(configuredPackage, packageName) is
                    MainProfileLaunchTarget.ExternalApp
                ) {
                    startActivity(MainActivity.launchProfileIntent(this, action.profile))
                    finish()
                    return true
                }
                if (!initialCreate && !action.reuseHome) {
                    startupTasks.resume.markProfileRefreshPending()
                }
            }
        }
        return false
    }

    private fun attachDashboard() {
        dashboardCoordinator.attach(this, HomeDashboardCoordinator.Output(
            onDetach = ::detachHomeRuntime,
            applyProgressColor = mediaCoordinator::aplicarColorProgreso,
            refreshMusicIconTheme = mediaCoordinator::refreshIconTheme,
            clearDynamicPalette = { mediaCoordinator.albumArtController.clearDynamicPalette() },
            reapplyMusicPalette = { mediaCoordinator.albumArtController.reaplicarFondoMusicalActual() },
            reevaluateBackdrop = { mediaCoordinator.albumArtController.reevaluateBackdropTransition() },
            updateMiniEqualizer = mediaCoordinator::updateMiniEqualizerMotion,
            updateVinylMotion = { mediaCoordinator.vinylController.onMotionPolicyChanged() },
            manageWave = { mediaCoordinator.radioWaveController.gestionar(musicManager.state.value) },
            hideWave = { mediaCoordinator.radioWaveController.ocultar() },
            clearArtworkTheme = { mediaCoordinator.albumArtController.clearArtworkThemeColor() },
            renderMusicModes = { mediaCoordinator.actualizarShuffleRepeat(musicManager.state.value) },
            suppressArtworkTheme = { mediaCoordinator.albumArtController.suppressArtworkThemeColorForCurrentArtwork() },
            onBackdropVisibilityChanged = { mediaCoordinator.albumArtController.onBackdropHostVisibilityChanged() },
            onMusicVisibilityChanged = mediaCoordinator::onMusicVisibilityChanged,
            onDrivingStateChanged = mediaCoordinator::onDrivingStateChanged,
            stopMusicText = { mediaCoordinator.musicTextController.onStop() },
            onDrivingSpeedChanged = { telemetryCoordinator.thermalBudget.onSpeedChanged(viewModel.carManager.resolvedSpeedSnapshot()?.speedKmh) },
            onTelemetryPreferencesChanged = { telemetryCoordinator.setWatchdogEnabled(prefsCache.thermalWatchdogOn) },
            updateStatusIcons = telemetryCoordinator::updateStatusIconsIfNeeded,
            bindDeferredMedia = {
                mediaCoordinator.nativeRadioPresentationController.cacheDefaults()
                telemetryCoordinator.bindIcons(views.iconGps, views.iconBluetooth, dashboardCoordinator.cruisePanel?.let { it::renderStatusIcons })
                mediaCoordinator.bindViews()
            },
            hostResumed = { mediaCoordinator.hostResumed },
            musicCanvasActive = { mediaCoordinator.albumArtController.isMusicCanvasActivo() },
            motionSuppressedBySpeed = { telemetryCoordinator.thermalBudget.motionSuppressedBySpeed },
            thermalLevel = { telemetryCoordinator.thermalBudget.level }))
    }

    internal val startupTasks by lazy { HomeStartupTasks(this) }
    internal val dock by lazy { com.ruben.launcherruby.ui.home.HomeDockController(this) }

    private fun initializeHome(savedInstanceState: Bundle?) {
        telemetryCoordinator.attach(this, HomeTelemetryCoordinator.Output(
            createThermalBudget = ::createTelemetryThermalBudget,
            onTelemetryStateChanged = dashboardCoordinator::renderTelemetryState,
            onRealLocation = {
                if (mapPresentationController.requiresMap || views.btnModoNoche != null) {
                    dashboardCoordinator.nightModeController.onLocation(it)
                }
                mapPresentationController.updateRealPosition(it)
            },
            onPredictedLocation = { mapManager?.actualizarPosicion(it, isReal = false) },
            onMapPositionExpired = { mapPresentationController.expirePosition() },
            onGpsSpeedChanged = dashboardCoordinator::onGpsSpeedChanged,
            onGpsLocationChanged = dashboardCoordinator::onGpsLocationChanged,
            onGnssSignalChanged = dashboardCoordinator::onGnssSignalChanged,
            onGpsStatusChanged = {
                mapPresentationController.updateGpsStatus(it)
                dashboardCoordinator.onGpsStatusChanged(it)
            },
            onRadarRecordsUpdated = { mapManager?.updateRadarRecords(it) },
            onRadarLocation = { mapManager?.animateNearbyRadar(it) },
            onPowerChanged = { awake ->
                if (!awake) {
                    com.ruben.launcherruby.features.maps.BestEffortCleanupRunner.run(
                        { mapPresentationController.releaseParkedMap() },
                        { dashboardCoordinator.cancelDecorativeTransitions() },
                        { mediaCoordinator.pauseLibrary() },
                        { mediaCoordinator.dismissSelector() },
                        { mediaCoordinator.hideRadioWaveIfBound() },
                        { mediaCoordinator.pauseVinylIfBound() },
                        { mediaCoordinator.stopProgressIfBound() },
                        { mediaCoordinator.pauseArtworkIfBound() },
                        { views.animatedBackground?.pausarAnimador() },
                        { views.musicAnimatedBackground?.pausarAnimador() },
                        { views.phoneAnimatedBackground?.pausarAnimador() },
                        { (views.btnSelectorMusica as? com.ruben.launcherruby.ui.views.MiniEqualizerView)?.setAnimationBudget(null) },
                        { views.tachoViewCard?.setMotionActive(false) },
                        { views.activeSafeRouteView?.setMotionActive(false) },
                        { dashboardCoordinator.activeDashboard?.pause() }
                    )?.let { throw it }
                } else if (
                    dashboardCoordinator.isCardFreeformActive &&
                    dashboardCoordinator.hasFreeformTapExclusion &&
                    lifecycle.currentState == Lifecycle.State.STARTED
                ) {
                    dashboardCoordinator.themeMotionController.applyMotionPreference()
                    mediaCoordinator.updateMiniEqualizerMotion()
                    mediaCoordinator.resumeVinylIfBound()
                    mediaCoordinator.resumeArtworkIfBound()
                    mediaCoordinator.syncProgressIfBound(musicManager.state.value)
                    mediaCoordinator.radioWaveController.gestionar(musicManager.state.value)
                } else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && mediaCoordinator.hostResumed) {
                    // Same gate as onResume(): a DEFERRED resume must not restart dashboard motion.
                    views.tachoViewCard?.setMotionActive(true)
                    views.activeSafeRouteView?.setMotionActive(true)
                    dashboardCoordinator.activeDashboard?.resume()
                    dashboardCoordinator.renderTelemetryState(viewModel.telemetryUiState.value)
                    dashboardCoordinator.themeMotionController.applyMotionPreference()
                    mediaCoordinator.updateMiniEqualizerMotion()
                    mediaCoordinator.resumeVinylIfBound()
                    mediaCoordinator.resumeArtworkIfBound()
                    mediaCoordinator.syncProgressIfBound(musicManager.state.value)
                    mediaCoordinator.radioWaveController.gestionar(musicManager.state.value)
                    restoreCardFreeformIfReady()
                }
            },
            onReverseChanged = { reverse ->
                dashboardCoordinator.aplicarEstadoMarchaAtras(reverse)
                if (!reverse) restoreCardFreeformIfReady()
            }))
        bindDashboardPresentation(savedInstanceState)
    }

    private fun bindDashboardPresentation(savedInstanceState: Bundle?) {
        dashboardCoordinator.inflate()
        mediaCoordinator.attach(this, HomeMediaCoordinator.Output(
            dashboardType = { dashboardCoordinator.dashboardActual }, applyTheme = { dashboardCoordinator.themeMotionController.applyTheme(it) },
            applyCanvasMode = { dashboardCoordinator.themeMotionController.applyCanvasMode() }, syncLeds = dashboardCoordinator::sincronizarLedsFisicos,
            accentColor = dashboardCoordinator::colorAcentoActual, onArtworkThemeColorsChanged = dashboardCoordinator::onArtworkThemeColorsChanged,
            startupMotionAllowed = dashboardCoordinator::isStartupMotionAllowed, transitionMotionAllowed = dashboardCoordinator::isTransitionMotionAllowed,
            updateCruiseMusicState = { dashboardCoordinator.cruisePanel?.onMusicState(it) }, updateCruiseMusicUi = { dashboardCoordinator.cruisePanel?.onMusicUi(it) },
            clearCruiseListener = { dashboardCoordinator.cruisePanel?.setMusicStripVisibilityListener(null) },
            updateAnimatedBackground = {
                dashboardCoordinator.themeMotionController.updateAnimatedBackground()
                dashboardCoordinator.phoneCardControllerRef?.onMotionPolicyChanged()
            },
            classicPresentation = { dashboardCoordinator.classicDashboard != null }, artworkAccent = { dashboardCoordinator.artworkMusicModeAccentColor },
            thermalLevel = { telemetryCoordinator.thermalBudget.level }, motionSuppressedBySpeed = { telemetryCoordinator.thermalBudget.motionSuppressedBySpeed },
            restoreGlobalBackground = { dashboardCoordinator.themeMotionController.restoreGlobalBackground(it) }))
        dashboardCoordinator.initViews()
        mediaCoordinator.bindMusicMotion()
        diagnosticHomeToken = DiagnosticGraphicsContext.home.register(dashboardCoordinator.dashboardActual ?: "classic")
        PerfProbe.attachFrames(this, "Home")
        window.setBackgroundDrawable(null)
        dashboardCoordinator.applyShellPresentation()
        dashboardCoordinator.applyGraphicsQualityPresentation(false)
        mapPresentationController.attach(this, dashboardCoordinator.root,
            dashboardCoordinator.dashboardActual ?: "classic", cardMapEnabled = dashboardCoordinator.cardMapEnabledActual,
            inflateCardMap = { dashboardCoordinator.cardDashboardForMap?.inflateMapContent() == true },
            onPanelBound = ::bindCardMapPanel,
            onMapSubmitted = startupTasks.stages::onMapSubmitted,
            onPhase = { phase, _ -> startupTasks.publishStartupMapPhase(phase) },
            onInitialized = { if (mapManager != null) dashboardCoordinator.nightModeController.reapplyAfterMapInflation(); dashboardCoordinator.publishFrameMetricsSection() },
            motionAllowed = { dashboardCoordinator.isStartupMotionAllowed() && prefsCache.motion.transitions },
            thermalLevel = { telemetryCoordinator.thermalBudget.level },
            radarRecords = telemetryCoordinator::onMapAttached,
            applyMotion = { dashboardCoordinator.themeMotionController.applyMapMotionPreference() },
            isRealPositionFresh = telemetryCoordinator::isGpsFixFresh)
        mapPresentationController.scheduleAfterFirstFrame(savedInstanceState?.takeIf {
            canRestoreDashboardState(it) && mapPresentationController.requiresMap
        })
        PerfProbe.startupMilestone(StartupMilestone.DASHBOARD_READY)
        PerfProbe.mark("Home.shell.ready")
    }

    internal var mapPresentationController = HomeMapPresentationController()
    internal val mapManager get() = mapPresentationController.manager

    internal fun replaceDashboardPresentation(): Boolean {
        if (!startupTasks.stages.isSettled) return false
        PerfProbe.mark("Home.dashboard.replace.start")
        return try {
            val hadFreeform = dashboardCoordinator.isCardFreeformActive || dashboardCoordinator.hasFreeformTapExclusion
            dashboardCoordinator.freeformController.cancelPendingRestore()
            observersJob?.cancel()
            observersJob = null
            obdObserverJob?.cancel()
            obdObserverJob = null
            telemetryCoordinator.stopFusion()
            val reuseMapPresentation = mapPresentationController.parkForDashboardReplacement()
            if (!reuseMapPresentation) mapPresentationController.detach()
            PerfProbe.cancelStartupMapTrace()
            dashboardCoordinator.prepareDestroy()
            mediaCoordinator.detach()
            navigationController.clear()
            dashboardCoordinator.clearPresentation()
            mediaCoordinator = HomeMediaCoordinator()
            if (!reuseMapPresentation) mapPresentationController = HomeMapPresentationController()
            attachDashboard()
            bindDashboardPresentation(null)
            if (dashboardCoordinator.isCardFreeformActive) dashboardCoordinator.freeformController.markNeedsRestore()
            else if (hadFreeform && dashboardCoordinator.cardDashboard == null) {
                dashboardCoordinator.freeformController.dismissInPlace(this, true)
            }
            telemetryCoordinator.applyRadarPreference()
            dashboardCoordinator.finishDeferredViewBindings()
            dock.bind()
            mediaCoordinator.bindManagerCallbacks()
            dashboardCoordinator.activeDashboard?.start()
            dashboardCoordinator.actualizarRelojYCalendario()
            dashboardCoordinator.renderTelemetryState(viewModel.telemetryUiState.value)
            val gps = telemetryCoordinator.speedSnapshot
            val gpsAgeMs = android.os.SystemClock.elapsedRealtime() - gps.lastFixAtMs
            dashboardCoordinator.activeDashboard?.onGpsSpeed(gps.speedKmh.takeIf {
                it >= 0 && gps.lastFixAtMs > 0 && gpsAgeMs in 0..GpsFixAdmissionGate.MAX_FIX_AGE_MS
            })
            dashboardCoordinator.onWeatherUiStateChanged(viewModel.weatherUiState.value)
            telemetryCoordinator.thermalBudget.reapplyStatus()
            observarFlujosDeDatos()
            PerfProbe.mark("Home.dashboard.replace.end")
            true
        } catch (error: Exception) {
            // Retire a partial tree before the fallback Activity lifecycle can use it.
            runCatching { dashboardCoordinator.prepareDestroy() }
            android.util.Log.e("HomeActivity", "Dashboard replacement failed", error)
            PerfProbe.mark("Home.dashboard.replace.failed:${error.javaClass.simpleName}")
            false
        }
    }

    internal var presentationScope: CoroutineScope? = null

    internal val homeScope: CoroutineScope
        get() = presentationScope ?: lifecycleScope.let { parent ->
            CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
        }.also { presentationScope = it }

    internal val navigationController = HomeNavigationController()

    internal var periodicTasksControllerRef: HomePeriodicTasksController? = null

    internal val periodicTasksController: HomePeriodicTasksController
        get() = periodicTasksControllerRef ?: run {
            HomePeriodicTasksController(this, object : HomePeriodicTasksController.Port {
                override fun updateClockNightModeAndMap() {
                    dashboardCoordinator.actualizarRelojYCalendario()
                    if (mapManager != null || views.btnModoNoche != null) {
                        dashboardCoordinator.nightModeController.applyIfAutomatic()
                    }
                    mapPresentationController.refreshFallback()
                }
                override suspend fun checkThermalHealth() {
                    if (!JancarMcuEventMonitor.state.value.powerAwake) return
                    val showTemperature = dashboardCoordinator.perfDashboard != null &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    telemetryCoordinator.checkThermalHealth(showTemperature)
                }
                override fun updateClassic(nowMillis: Long) {
                    val dashboard = dashboardCoordinator.classicDashboard ?: return
                    val car = viewModel.carManager
                    dashboard.renderVehicleReadings(car.state.value.rangeKm, updateFuel(nowMillis), car.averageConsumption)
                }
                override fun shouldUpdateCard(): Boolean = dashboardCoordinator.isCardFreeformActive
                override fun updateCard(nowMillis: Long) {
                    val card = dashboardCoordinator.cardDashboard ?: return
                    if (!card.isWazeFuelPanelVisible) return
                    val car = viewModel.carManager
                    card.renderVehicleReadings(car.state.value.rangeKm, updateFuel(nowMillis), car.averageConsumption)
                }
                private fun updateFuel(nowMs: Long): InstantConsumptionReading? {
                    val car = viewModel.carManager
                    val gps = telemetryCoordinator.speedSnapshot
                    val gpsSpeed = gps.speedKmh?.toDouble()
                    val obdSpeed = ObdDashboardTelemetry.freshSpeedKmh(prefs, nowMs)
                    car.sampleAverageConsumption(nowMs, gpsSpeed, gps.lastFixAtMs, obdSpeed)
                    return car.displayedInstantConsumption(nowMs, gpsSpeed, gps.lastFixAtMs, obdSpeed).reading
                }
                override fun updatePerformanceTrip(nowMillis: Long) {
                    val speed = viewModel.carManager.resolvedTripSpeedSnapshot(nowMillis)
                    dashboardCoordinator.perfDashboard?.onTripTick(speed?.speedKmh, speed?.sampledAtMs, nowMillis)
                }
                override fun pausePerformanceTrip() { dashboardCoordinator.tripComputer.pause() }
                override fun refreshWeather() { viewModel.weatherManager.pedirConPrefs() }
            })

        }.also { periodicTasksControllerRef = it }

    internal var appFallbackControllerRef: HomeAppFallbackController? = null

    internal val appFallbackController: HomeAppFallbackController
        get() = appFallbackControllerRef ?: run {
            HomeAppFallbackController(this, homeScope, profilePrefs) {
                if (dashboardCoordinator.isCardFreeformActive && dashboardCoordinator.hasFreeformTapExclusion) {
                    views.musicWidget?.width?.takeIf { it > 0 }
                } else null
            }

        }.also { appFallbackControllerRef = it }

    internal var profileSwitchControllerRef: HomeProfileSwitchController? = null

    internal val profileSwitchController: HomeProfileSwitchController
        get() = profileSwitchControllerRef ?: run {
            HomeProfileSwitchController(
                activity = this,
                profilePrefs = profilePrefs,
                scope = homeScope,
                onProfileSwitched = {
                    startupTasks.resume.markProfileRefreshPending()
                    // A storage commit may finish after onPause. Let the next resume consume it.
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        restoreForegroundPresentation()
                    }
                }
            )

        }.also { profileSwitchControllerRef = it }

    internal fun recreateForProfileOrDashboardChange() {
        dashboardCoordinator.freeformController.dismissBeforeRecreate(this, dashboardCoordinator.isCardFreeformActive)
        recreate()
    }

    internal var startupPermissionsControllerRef: HomeStartupPermissionsController? = null

    internal val startupPermissionsController: HomeStartupPermissionsController
        get() = startupPermissionsControllerRef ?: run {
            HomeStartupPermissionsController(this, prefs, onRuntimePermissionsHandled = { result ->
                telemetryCoordinator.startSensors()
                telemetryCoordinator.updateStatusIcons()
                startupPermissionFollowUpGate.onPermissionResult(result)
                if (dashboardCoordinator.isStartupMotionAllowed()) {
                    mediaCoordinator.radioWaveController.gestionar(dashboardCoordinator.musicManager.state.value)
                } else {
                    mediaCoordinator.radioWaveController.ocultar()
                }
                if (result != com.ruben.launcherruby.ui.home.startup.StartupPermissionResult.SKIPPED) {
                    solicitarPermisoSiNecesario()
                }
            }, onPromptStateChanged = ::refreshStartupAutoLaunchFocus)

        }.also { startupPermissionsControllerRef = it }

    internal var startupHealthControllerRef: HomeStartupHealthController? = null

    internal val startupHealthController: HomeStartupHealthController
        get() = startupHealthControllerRef ?: run {
            HomeStartupHealthController(this, homeScope, dashboardCoordinator.musicManager)

        }.also { startupHealthControllerRef = it }

    internal var observersJob: Job? = null
    internal var obdObserverJob: Job? = null

    internal var diagnosticHomeToken = 0L

    internal fun observarFlujosDeDatos() {
        observersJob = homeScope.launch(DispatcherProvider.mainImmediate) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                mediaCoordinator.observeMusic(this)
                launch { viewModel.weatherUiState.collectLatest { dashboardCoordinator.onWeatherUiStateChanged(it) } }
                telemetryCoordinator.observeTelemetry(this)
                mediaCoordinator.observeArtwork(this)
                telemetryCoordinator.observeMcu(this)
                launch { MapSafetyState.state.collectLatest { onMapSafetyStateChanged(it) } }
                launch { NavigationState.state.collectLatest { s -> navigationController.render(s) } }
                launch { com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.status.collectLatest { onRecordingStatusChanged(it) } }
            }
        }
        obdObserverJob?.cancel()
        obdObserverJob = dashboardCoordinator.perfDashboard?.let { performance ->
            homeScope.launch(DispatcherProvider.mainImmediate) {
                performance.obdActiveState.collectLatest { active ->
                    if (active) {
                        val telemetry = ObdDashboardTelemetry.live(applicationContext)
                        coroutineScope {
                            launch {
                                telemetry.fap.readings.collect { reading ->
                                    if (performance.obdActiveState.value) performance.onC4FapReading(reading)
                                }
                            }
                            launch {
                                telemetry.states.collect {
                                    performance.onObdReading(it.reading, it.stage == ObdLiveStage.READING_FAP)
                                }
                            }
                        }
                    } else {
                        performance.onObdReading(null)
                    }
                }
            }
        } ?: dashboardCoordinator.classicDashboard?.let { classic ->
            homeScope.launch(DispatcherProvider.mainImmediate) {
                classic.obdActiveState.collectLatest { active ->
                    if (!active) {
                        classic.onObdState(ObdLiveState.unavailable)
                        return@collectLatest
                    }
                    ObdDashboardTelemetry.live(applicationContext).states.collect(classic::onObdState)
                }
            }
        }
        periodicTasksController.startDashboard(when (dashboardCoordinator.dashboardActual) {
            "classic" -> HomePeriodicTasksController.Dashboard.CLASSIC
            "performance" -> HomePeriodicTasksController.Dashboard.PERFORMANCE
            else -> HomePeriodicTasksController.Dashboard.CARD
        })
    }

    internal fun onMapSafetyStateChanged(state: MapSafetyState.State) {
        dashboardCoordinator.performanceSafetyController.onMapSafetyState(state)
    }

    internal fun onRecordingStatusChanged(status: com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingStatus) {
        val badge = com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState.resolve(status)
        dashboardCoordinator.performanceSafetyController.onRecordingBadge(badge)
        dashboardCoordinator.cardDashboard?.renderRecordingState(badge)
    }

    internal fun refreshRecordingStateUi() {
        onRecordingStatusChanged(com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.current())
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (requestCode == REQ_CAN_LOG_WRITE_STORAGE) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            DiagnosticRecordingTransitions.permissionResult(granted)
            if (dashboardCoordinator.isAttached) {
                refreshRecordingStateUi()
            }
            return
        }
        if (!dashboardCoordinator.isAttached) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (startupPermissionsController.onRequestPermissionsResult(requestCode, grantResults)) return
        when (requestCode) {
            REQ_RECORD_AUDIO -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (granted && dashboardCoordinator.isStartupMotionAllowed()) {
                    mediaCoordinator.radioWaveController.gestionar(dashboardCoordinator.musicManager.state.value)
                }
            }
        }
    }

    internal fun solicitarPermisoSiNecesario() {
        if (dashboardCoordinator.musicManager.tienePermisoNotificaciones()) return
        if (prefs.getBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, false)) return
        runCatching { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
            .onSuccess { prefs.edit { putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true) } }
    }

    internal fun createTelemetryThermalBudget(): HomeThermalBudgetController {
        return HomeThermalBudgetController(
            renderStatus = { texto, hot, tempC, hasCpuTemperature ->
                dashboardCoordinator.perfDashboard?.renderThermalStatus(texto, hot, hasCpuTemperature)
                views.txtThermalWarningGlobal?.visibility = if (hot) View.VISIBLE else View.GONE
                views.txtThermalWarningGlobal?.text =
                    if (hot) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
            },
            aplicarNivelesTermicos = { level ->
                dashboardCoordinator.cancelNeedleSweepIfRestricted()
                dashboardCoordinator.classicDashboard?.setThermalLevel(level)
                dashboardCoordinator.perfDashboard?.setThermalLevel(level)
                views.tachoViewCard?.setThermalLevel(level)
                views.activeSafeRouteView?.setThermalLevel(level)
                mediaCoordinator.vinylController.setThermalLevel(level)
                mediaCoordinator.updateMiniEqualizerMotion()
                mediaCoordinator.radioWaveController.setThermalLevel(level)
                mapManager?.setCamaraCalmada(level != ThermalLevel.NORMAL)
                if (level == ThermalLevel.HOT) {
                    views.phoneAnimatedBackground?.pausarAnimador()
                }
                dashboardCoordinator.phoneCardController.onMotionPolicyChanged()
            },
            calmarDecoraciones = {
                dashboardCoordinator.cancelDecorativeTransitions()
                mediaCoordinator.updateMiniEqualizerMotion()
                mediaCoordinator.vinylController.onMotionPolicyChanged()
                mediaCoordinator.albumArtController.reevaluateBackdropTransition()
                views.animatedBackground?.pausarAnimador()
                views.musicAnimatedBackground
                    ?.takeIf { it !== views.animatedBackground }
                    ?.pausarAnimador()
                views.phoneAnimatedBackground?.pausarAnimador()
                mediaCoordinator.radioWaveController.ocultar()
                mapManager?.setAnimacionesDecorativas(false)
            },
            restaurarPreferenciaMovimiento = { dashboardCoordinator.themeMotionController.applyMotionPreference() },
            refrescarDecoracionesMusica = {
                mediaCoordinator.vinylController.onPreferenceChanged()
            },
            isReverseActive = { telemetryCoordinator.reverseActive == true },
            reduceMotionWhileDriving = { prefsCache.reduceMotionWhileDriving },
            currentGpsSpeed = { telemetryCoordinator.speedSnapshot }
        )
    }

    internal fun bindCardMapPanel() {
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
        navigationController.render(NavigationState.state.value)
        dashboardCoordinator.applyThemeAccents()
        dashboardCoordinator.applyGraphicsQualityPresentation(allowEntryFeedback = false)
    }
    override fun onStart() {
        super.onStart()
        dashboardCoordinator.freeformController.markNeedsRestore()
        if (!dashboardCoordinator.isAttached) return
        dashboardCoordinator.activeDashboard?.start()
        startupTasks.stages.onStarted()
        val mapInitializedNow = mapPresentationController.initializeIfSafe()
        if (!mapInitializedNow) mapManager?.iniciar()
        startupTasks.resume.registerTelemetryIfReady(startupTasks.stages.hasCompletedEssentials)
    }

    override fun onResume() {
        super.onResume()
        restoreForegroundPresentation()
    }

    private fun restoreForegroundPresentation() {
        if (dashboardCoordinator.isAttached && dashboardCoordinator.isCardFreeformActive) {
            dashboardCoordinator.freeformController.markNeedsRestore()
        }
        ScreenBrightnessPolicy.apply(window, profilePrefs)
        if (!dashboardCoordinator.isAttached) return
        if (!isFinishing) {
            autoLaunchController.onHomeResumed()
            dashboardCoordinator.musicManager.cancelAutoResumeReturn()
        }
        startupTasks.beginResumePreferences()
        try {
            val result = startupTasks.resume.resume()
            if (result == HomeResumeResult.RECREATE) {
                recreateForProfileOrDashboardChange()
                return
            }
            if (result == HomeResumeResult.RESUMED) {
                (application as BlackBirdApplication).retryDeferredClientsAfterOutage()
                DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, true)
                val powerAwake = JancarMcuEventMonitor.state.value.powerAwake
                views.tachoViewCard?.setMotionActive(powerAwake)
                views.activeSafeRouteView?.setMotionActive(powerAwake)
                startupTasks.refreshPreferenceSnapshot()
                mediaCoordinator.setPresentationVisibility(hostResumed = true, visibleFreeformMusic = false)
                mediaCoordinator.startAnimatorScaleObserver()
                mediaCoordinator.updateMiniEqualizerMotion()
                mediaCoordinator.radioWaveController.onResume()
                mediaCoordinator.vinylController.onResume()
                dashboardCoordinator.themeMotionController.onResume()
                dashboardCoordinator.phoneCardController.onResume()
                dashboardCoordinator.applyGraphicsQualityPresentation(allowEntryFeedback = true)
                refreshRecordingStateUi()
                dashboardCoordinator.renderTelemetryState(viewModel.telemetryUiState.value)
                dashboardCoordinator.freeformController.consumePendingDismissAfterRecreate(
                    this,
                    dashboardCoordinator.isCardFreeformActive
                )
                restoreCardFreeformIfReady()
            } else {
                mediaCoordinator.setPresentationVisibility(hostResumed = false, visibleFreeformMusic = false)
                mediaCoordinator.stopAnimatorScaleObserver()
                mediaCoordinator.updateMiniEqualizerMotion()
                DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
                views.tachoViewCard?.setMotionActive(false)
                views.activeSafeRouteView?.setMotionActive(false)
                dashboardCoordinator.activeDashboard?.pause()
                mediaCoordinator.radioWaveController.detener()
                mediaCoordinator.vinylController.onPause()
                dashboardCoordinator.themeMotionController.onPause()
                dashboardCoordinator.phoneCardController.stop()
                startupTasks.stages.onPaused()
                pauseSensorsAndMap()
            }
        } finally {
            startupTasks.endResumePreferences()
        }
    }

    internal fun restoreCardFreeformIfReady() {
        dashboardCoordinator.restoreCardFreeformMap(::canRestoreCardFreeform)
    }

    private fun canRestoreCardFreeform(): Boolean =
        dashboardCoordinator.isAttached &&
            !dashboardCoordinator.destructionPrepared &&
            dashboardCoordinator.isCardFreeformActive &&
            startupTasks.stages.isSettled &&
            startupPermissionsControllerRef?.isPending != true &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            hasWindowFocus() &&
            !autoLaunchController.isStartupLaunchPending &&
            !SettingsActivity.enPrimerPlano

    override fun onPause() {
        if (!dashboardCoordinator.isAttached || dashboardCoordinator.destructionPrepared) { super.onPause(); return }
        dashboardCoordinator.freeformController.cancelPendingRestore()
        val keepVisibleCardMusic = dashboardCoordinator.isCardFreeformActive &&
            dashboardCoordinator.hasFreeformTapExclusion
        if (!keepVisibleCardMusic) mediaCoordinator.pauseLibrary()
        mediaCoordinator.setPresentationVisibility(hostResumed = false, visibleFreeformMusic = keepVisibleCardMusic)
        dashboardCoordinator.cancelDecorativeTransitions()
        mediaCoordinator.updateMiniEqualizerMotion()
        DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false)
        if (dashboardCoordinator.isAttached) views.tachoViewCard?.setMotionActive(false)
        views.activeSafeRouteView?.setMotionActive(false)
        if (!keepVisibleCardMusic) mediaCoordinator.radioWaveController.detener()
        if (!keepVisibleCardMusic) {
            mediaCoordinator.vinylController.onPause()
            dashboardCoordinator.themeMotionController.onPause()
        }
        dashboardCoordinator.phoneCardController.stop()
        startupTasks.stages.onPaused()
        musicManager.onHomeForegroundChanged(false)
        dashboardCoordinator.activeDashboard?.pause()
        if (!keepVisibleCardMusic) mediaCoordinator.albumArtController.onPause()
        super.onPause()

        if (!dashboardCoordinator.isAttached) return
        dashboardCoordinator.publishFrameMetricsSection()
        if (dashboardCoordinator.isCardFreeformActive || isInMultiWindowMode) {
            mapPresentationController.pauseTransientWork()
            mapManager?.pausar()
        } else {
            pauseSensorsAndMap()
        }
    }

    private fun pauseSensorsAndMap() {
        telemetryCoordinator.stopSensors()
        mapPresentationController.pauseTransientWork()
        mapManager?.pausar()
    }

    override fun onStop() {
        if (!dashboardCoordinator.isAttached || dashboardCoordinator.destructionPrepared) { super.onStop(); return }
        mediaCoordinator.setPresentationVisibility(hostResumed = false, visibleFreeformMusic = false)
        mediaCoordinator.stopAnimatorScaleObserver()
        mediaCoordinator.updateMiniEqualizerMotion()
        mediaCoordinator.radioWaveController.detener()
        mediaCoordinator.vinylController.onPause()
        dashboardCoordinator.themeMotionController.onPause()
        dashboardCoordinator.freeformController.cancelPendingRestore()
        dashboardCoordinator.clearFreeformTapExclusion()
        mediaCoordinator.pauseLibrary()
        musicManager.onHomeForegroundChanged(false)
        mediaCoordinator.albumArtController.onPause()
        startupTasks.stages.onStopped()
        telemetryCoordinator.stopSensors()
        telemetryCoordinator.unregisterTelemetry()
        mapPresentationController.pauseTransientWork()
        mapManager?.detener()
        mediaCoordinator.musicTextController.onStop()
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!dashboardCoordinator.isAttached) return
        if (HomeMemoryPressurePolicy.shouldReleaseUiResources(level)) {
            if (HomeMemoryPressurePolicy.shouldTrimMapMemory(level)) {
                mapPresentationController.releaseParkedMap()
                mapManager?.bajaMemoria()
                AppIconCache.trim()
                SpotifyServices.trimArtworkMemoryIfInitialized()
            }
            mediaCoordinator.trimArtworkMemoryIfInitialized(
                HomeMemoryPressurePolicy.shouldReleaseLowMemory(level)
            )
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapPresentationController.releaseParkedMap()
        if (!dashboardCoordinator.isAttached) return
        mapManager?.bajaMemoria()
        AppIconCache.trim()
        SpotifyServices.trimArtworkMemoryIfInitialized()
        mediaCoordinator.trimArtworkMemoryIfInitialized(lowMemory = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!dashboardCoordinator.isAttached) return
        outState.putString(KEY_SAVED_DASHBOARD_TYPE, dashboardCoordinator.dashboardActual)
        mapManager?.guardarEstado(outState)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        // Shared view IDs do not make different dashboard hierarchies compatible.
        if (canRestoreDashboardState(savedInstanceState)) super.onRestoreInstanceState(savedInstanceState)
    }

    private fun canRestoreDashboardState(savedInstanceState: Bundle): Boolean =
        dashboardCoordinator.isAttached &&
            savedInstanceState.getString(KEY_SAVED_DASHBOARD_TYPE) == dashboardCoordinator.dashboardActual

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!dashboardCoordinator.isAttached) return
        if (hasFocus) window.ocultarBarrasSistema()
        refreshStartupAutoLaunchFocus()
    }

    private fun refreshStartupAutoLaunchFocus() {
        if (!dashboardCoordinator.isAttached || dashboardCoordinator.destructionPrepared) return
        if (hasWindowFocus()) restoreCardFreeformIfReady()
        if (!autoLaunchDelegate.isInitialized()) return
        autoLaunchController.onStartupFocusChanged(hasWindowFocus() && startupPermissionsControllerRef?.isPending != true)
    }

    private var homeDestroyPrepared = false

    private fun prepareHomeDestroy() {
        if (!dashboardCoordinator.isAttached || homeDestroyPrepared) return
        homeDestroyPrepared = true
        BestEffortCleanupRunner.run(
            { mediaCoordinator.destroyLibrary() },
            { DiagnosticGraphicsContext.home.setForeground(diagnosticHomeToken, false) },
            { dashboardCoordinator.prepareDestroy() },
            { startupTasks.stages.onDestroyed() },
            { telemetryCoordinator.releaseRadar() },
            { mapPresentationController.cancelPendingMapWork() },
            { PerfProbe.cancelStartupMapTrace() },
            { mediaCoordinator.musicTextController.clear() },
            { navigationController.clear() },
            {
                profileSwitchControllerRef?.close()
                profileSwitchControllerRef = null
            }
        )?.let { throw it }
    }
    private var runtimeDetached = false
    internal fun detachHomeRuntime() {
        if (runtimeDetached) return
        runtimeDetached = true
        try { BestEffortCleanupRunner.run(
            { presentationScope?.cancel() },
            { mediaCoordinator.releasePlaybackUi() },
            { telemetryCoordinator.detach() },
            { mapPresentationController.detach() },
            { mediaCoordinator.dismissSelector() },
            { appFallbackControllerRef?.dismissDialogs() },
            { startupPermissionsControllerRef?.dismissDialogs() },
            { mediaCoordinator.detach() },
            { cancelAutoLaunch() },
            { startupTasks.stop() },
            { periodicTasksControllerRef?.detach() },
            { navigationController.clear() },
            { profileSwitchControllerRef?.close() },
            { dock.detach() }
        )?.let { throw it } } finally {
            presentationScope = null
            observersJob = null
            obdObserverJob = null
            appFallbackControllerRef = null
            startupPermissionsControllerRef = null
            profileSwitchControllerRef = null
            periodicTasksControllerRef = null
            startupHealthControllerRef = null
        }
    }

    override fun onDestroy() {
        BestEffortCleanupRunner.run(
            { if (isFinishing) DiagnosticRecordingTransitions.cancelIfAwaitingPermission() },
            { if (!dashboardCoordinator.isAttached) PerfProbe.cancelStartupMapTrace() },
            { prepareHomeDestroy() },
            { dashboardCoordinator.detach() },
            { super.onDestroy() }
        )?.let { throw it }
    }

    companion object {
        private const val KEY_SAVED_DASHBOARD_TYPE = "home.saved_dashboard_type"
        internal const val REQ_RECORD_AUDIO = 1001
        internal const val REQ_CAN_LOG_WRITE_STORAGE = 1002
    }
}
