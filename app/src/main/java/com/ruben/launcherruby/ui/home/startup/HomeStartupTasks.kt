package com.ruben.launcherruby.ui.home.startup

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import com.ruben.launcherruby.BlackBirdApplication
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy

/** Runs Home's cold stages and warm restoration against the same Android host. */
internal class HomeStartupTasks(activity: HomeActivity) {
    private var host: HomeActivity? = activity
    private val activity get() = checkNotNull(host)
    private var stopped = false
    private var stagesRef: HomeStagedStartupController? = null
    private var resumeRef: HomeResumeCoordinator? = null
    // Null outside a resume, so each cold stage reads its own snapshot.
    private var preferencesRefreshedDuringResume: Boolean? = null

    fun beginResumePreferences() {
        preferencesRefreshedDuringResume = false
    }

    fun endResumePreferences() {
        preferencesRefreshedDuringResume = null
    }

    fun refreshPreferenceSnapshot() {
        if (preferencesRefreshedDuringResume == true) return
        activity.prefsCache.refresh()
        if (preferencesRefreshedDuringResume != null) preferencesRefreshedDuringResume = true
    }

    private fun refreshFunctionalState() {
        refreshPreferenceSnapshot()
        activity.dashboardCoordinator.applyFunctionalHomeState()
    }

    val resume: HomeResumeCoordinator
        get() {
            check(!stopped)
            return resumeRef ?: HomeResumeCoordinator(object : HomeResumePort {
                override fun isHostAvailable() = host?.let {
                    !stopped && it.dashboardCoordinator.isAttached && !it.isFinishing && !it.isDestroyed
                } == true
                override fun hasDashboardChanged() = HomeMapSurfacePolicy.requiresRecreation(
                    currentDashboard = activity.dashboardCoordinator.dashboardActual,
                    requestedDashboard = activity.profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO),
                    appliedCardMapEnabled = activity.dashboardCoordinator.cardMapEnabledActual,
                    requestedCardMapEnabled = activity.profilePrefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)
                )
                override fun replaceDashboard() = activity.replaceDashboardPresentation()
                override fun synchronizeManagerProfile() { activity.viewModel.synchronizeActiveProfile() }
                override fun registerTelemetry() = activity.telemetryCoordinator.registerTelemetry()
                override fun resumeMode() = HomeStartupResumePolicy.resolve(
                    isSettled = stages.isSettled,
                    essentialsCompleted = stages.hasCompletedEssentials,
                    secondaryCompleted = stages.hasCompletedSecondary
                )
                override fun readReverseState(): Boolean =
                    com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive.also {
                        activity.telemetryCoordinator.updateReverseSnapshot(it)
                    }
                override fun isPowerAwake(): Boolean =
                    com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake
                override fun beginResume() {
                    activity.mediaCoordinator.musicStateCoordinator.invalidatePresentation()
                    activity.dashboardCoordinator.activeDashboard?.resume()
                    stages.onResumed()
                }
                override fun resumeMap() { activity.mapManager?.reanudar() }
                override fun restoreEssentials() = restoreStartupEssentialsState()
                override fun restoreSecondary() = restoreStartupSecondaryState()
                override fun applyWarmPresentation() = applyWarmResumeState()
                override fun refreshTelemetrySource() = activity.telemetryCoordinator.refreshTelemetrySource()
                override fun refreshPreferences() = refreshFunctionalState()
                override fun applyTheme() = activity.dashboardCoordinator.themeMotionController.applyTheme(activity.prefsCache.uiTheme)
                override fun notifyAlbumProfile() = activity.mediaCoordinator.albumArtController.onActiveProfileChanged()
                override fun resumeAlbum() {
                    activity.mediaCoordinator.albumArtController.onResume()
                }
                override fun reapplyAlbum() = activity.mediaCoordinator.albumArtController.reaplicarFondoMusicalActual()
                override fun suppressForReverse() = activity.dashboardCoordinator.aplicarEstadoMarchaAtras(true)
                override fun cancelPartialResume() {
                    BestEffortCleanupRunner.run(
                        { activity.dashboardCoordinator.musicManager.onHomeForegroundChanged(false) },
                        { activity.mediaCoordinator.pauseArtworkIfBound() }
                    )?.let { throw it }
                }
                override fun onFailure(operation: String, error: Exception) {
                    PerfProbe.mark("Home.resume.$operation.failed:${error.javaClass.simpleName}")
                    Log.e("HomeActivity", "Home resume $operation failed", error)
                }
            }).also { resumeRef = it }
        }

    val stages: HomeStagedStartupController
        get() {
            check(!stopped)
            return stagesRef ?: HomeStagedStartupController(
                scheduler = object : HomeStartupScheduler {
                    override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
                        host?.window?.decorView?.postOnAnimationDelayed(runnable, delayMs)
                    }
                    override fun remove(runnable: Runnable) {
                        host?.window?.decorView?.removeCallbacks(runnable)
                    }
                    override fun nowMs(): Long = SystemClock.elapsedRealtime()
                },
                canRun = {
                    host?.let {
                        !stopped && it.dashboardCoordinator.isAttached &&
                            !it.dashboardCoordinator.destructionPrepared &&
                            it.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                            !it.isFinishing && !it.isDestroyed
                    } == true
                },
                runEssentials = ::runStartupEssentials,
                runSecondary = ::runStartupSecondary,
                runPermissions = ::runStartupPermissions,
                runDecorative = ::runStartupDecorative,
                onStageFailed = { stage, error ->
                    PerfProbe.mark("Home.startup.${stage.name.lowercase()}.failed:${error.javaClass.simpleName}")
                    Log.e("HomeActivity", "Startup stage $stage failed", error)
                },
                onCompleted = {
                    PerfProbe.startupMilestone(StartupMilestone.POST_FRAME_WORK_READY)
                    PerfProbe.mark("Home.startup.complete")
                    activity.autoLaunchController.schedulePostStartup()
                }
            ).also { stagesRef = it }
        }

    private val startupOperationRunner = StartupOperationRunner { name, error ->
        PerfProbe.mark("Home.startup.operation.failed:$name:${error.javaClass.simpleName}")
        Log.e("HomeActivity", "Startup operation $name failed", error)
    }

    fun stop() {
        if (stopped) return
        stopped = true
        try { stagesRef?.onDestroyed() } finally {
            stagesRef = null
            resumeRef = null
            host = null
        }
    }

    fun publishStartupMapPhase(phase: StartupMapPhase, failureClass: String? = null) {
        if (stopped) return
        HomeStartupPhasePolicy.releaseReason(phase)?.let(stages::onMapSignal)
    }

    private fun runStartupEssentials() {
        startupOperationRunner.run("essentials.start_mark") { PerfProbe.mark("Home.startup.essentials.start") }
        startupOperationRunner.run("essentials.presentation_owner") { activity.dashboardCoordinator.startupPresentationOwner = HomeStartupPresentationOwner.ESSENTIALS }
        startupOperationRunner.run("essentials.deferred_bindings", activity.dashboardCoordinator::finishDeferredViewBindings)
        startupOperationRunner.run("essentials.buttons", activity.dock::bind)
        startupOperationRunner.run("essentials.clock") {
            activity.periodicTasksController.startClock()
            activity.periodicTasksController.startThermalWatchdog()
        }
        startupOperationRunner.run("essentials.observers", activity::observarFlujosDeDatos)
        startupOperationRunner.run("essentials.telemetry", activity.telemetryCoordinator::registerTelemetry)
        startupOperationRunner.run(essentialRuntimeOperations("essentials"))
        startupOperationRunner.run("essentials.auto_resume_callback") {
            activity.mediaCoordinator.bindManagerCallbacks()
        }
        startupOperationRunner.run("essentials.health", activity.startupHealthController::scheduleCheck)
        startupOperationRunner.run("essentials.milestone") { PerfProbe.startupMilestone(StartupMilestone.HOME_ESSENTIALS_READY) }
        startupOperationRunner.run("essentials.end_mark") { PerfProbe.mark("Home.startup.essentials.end") }
    }

    private fun runStartupSecondary(reason: HomeSecondaryReleaseReason) {
        startupOperationRunner.run("secondary.start_mark") { PerfProbe.mark("Home.startup.secondary.start:${reason.reportName}") }
        startupOperationRunner.run("secondary.weather_request") {
            activity.viewModel.weatherManager.pedirConPrefs()
            activity.periodicTasksController.startWeather()
        }
        startupOperationRunner.run("secondary.map_fusion", activity.telemetryCoordinator::startFusion)
        startupOperationRunner.run("secondary.phone_card") { activity.dashboardCoordinator.phoneCardController.start(activity.homeScope) }
        startupOperationRunner.run("secondary.deferred_clients") { (activity.application as BlackBirdApplication).startDeferredClientsAfterHomeFrame() }
        startupOperationRunner.run("secondary.ota") {
            (activity.application as BlackBirdApplication).prepareUpdatesAfterHomeFrame()
        }
        startupOperationRunner.run("secondary.milestone") { PerfProbe.startupMilestone(StartupMilestone.SECONDARY_STARTUP_RELEASED) }
        startupOperationRunner.run("secondary.end_mark") { PerfProbe.mark("Home.startup.secondary.end:${reason.reportName}") }
    }

    private fun runStartupPermissions() {
        startupOperationRunner.run("permissions.flow") {
            if (!activity.startupPermissionsController.requestIfNeeded()) {
                val allowed = activity.startupPermissionsController.canContinueWithFollowUpPrompts()
                activity.startupPermissionFollowUpGate.restoreFollowUpAllowed(allowed)
                if (allowed) activity.solicitarPermisoSiNecesario()
            }
        }
        startupOperationRunner.run("permissions.milestone") { PerfProbe.startupMilestone(StartupMilestone.PERMISSION_FLOW_READY) }
    }

    private fun runStartupDecorative() {
        startupOperationRunner.run("decorative.presentation_owner") { activity.dashboardCoordinator.startupPresentationOwner = HomeStartupPresentationOwner.DECORATIVE }
        startupOperationRunner.run("decorative.thermal_motion", activity.telemetryCoordinator.thermalBudget::reaplicar)
        startupOperationRunner.run("decorative.theme_motion") {
            activity.dashboardCoordinator.themeMotionController.applyTheme(activity.prefsCache.uiTheme, reason = HomeThemeApplyReason.COLD_DECORATIVE)
        }
        startupOperationRunner.run("decorative.album_art", activity.mediaCoordinator.albumArtController::reaplicarFondoMusicalActual)
        startupOperationRunner.run("decorative.effects", activity.dashboardCoordinator::aplicarWowModeEfectos)
        startupOperationRunner.run("decorative.needle_sweep") { if (!activity.dashboardCoordinator.performanceSafetyController.isActive) activity.dashboardCoordinator.needleSweepController.start() }
        startupOperationRunner.run("decorative.leds") { activity.dashboardCoordinator.sincronizarLedsFisicos(null) }
        startupOperationRunner.run("decorative.milestone") { PerfProbe.startupMilestone(StartupMilestone.DECORATIVE_STARTUP_READY) }
    }

    private fun startupOperation(
        name: String,
        action: () -> Unit
    ) = StartupOperation(name, action)

    private fun essentialRuntimeOperations(prefix: String): List<StartupOperation> = listOf(
        startupOperation("$prefix.functional_state", ::refreshFunctionalState),
        startupOperation("$prefix.thermal_budget") {
            activity.telemetryCoordinator.thermalBudget.reaplicarSinMovimiento()
        },
        startupOperation("$prefix.music_start") { activity.dashboardCoordinator.musicManager.iniciar() },
        startupOperation("$prefix.music_presentation") {
            activity.mediaCoordinator.onMusicStateChanged(activity.dashboardCoordinator.musicManager.state.value)
        },
        startupOperation("$prefix.music_foreground") {
            activity.dashboardCoordinator.musicManager.onHomeForegroundChanged(true)
        },
        startupOperation("$prefix.radar_runtime") { activity.telemetryCoordinator.ensureRadarRuntime() },
        startupOperation("$prefix.gps") { activity.telemetryCoordinator.startSensors() },
        startupOperation("$prefix.status_icons") { activity.telemetryCoordinator.updateStatusIcons() }
    )

    private fun restoreStartupEssentialsState() {
        startupOperationRunner.run("resume.essentials.auto_launch", activity.autoLaunchController::schedulePostStartup)
        startupOperationRunner.run(essentialRuntimeOperations("resume.essentials"))
    }

    private fun restoreStartupSecondaryState() {
        startupOperationRunner.run("resume.secondary.weather_request") {
            activity.viewModel.weatherManager.pedirConPrefs()
            activity.periodicTasksController.startWeather()
        }
        startupOperationRunner.run("resume.secondary.map_fusion", activity.telemetryCoordinator::startFusion)
        startupOperationRunner.run("resume.secondary.phone_card") { activity.dashboardCoordinator.phoneCardController.start(activity.homeScope) }
    }

    private fun applyWarmResumeState() {
        refreshPreferenceSnapshot()
        activity.telemetryCoordinator.setWatchdogEnabled(activity.prefsCache.thermalWatchdogOn)
        activity.dashboardCoordinator.synchronizeArtworkAccentSelection()
        activity.dashboardCoordinator.publishFrameMetricsSection()
        activity.mapPresentationController.refreshFallback()
        activity.telemetryCoordinator.thermalBudget.reaplicar()
        activity.dashboardCoordinator.themeMotionController.applyTheme(activity.prefsCache.uiTheme, onlyIfChanged = true)
        activity.mediaCoordinator.refreshIconTheme(activity.prefsCache.uiTheme)
        activity.views.btnProfile?.let(activity.profileSwitchController::renderAvatar)
        activity.dashboardCoordinator.aplicarWowModeEfectos()
        val musicState = activity.mediaCoordinator.musicStateCoordinator.currentState ?: activity.dashboardCoordinator.musicManager.state.value
        // INSTRUMENTACIÓN BUG #2/#3: marca el momento del refresco SÍNCRONO de controles en onResume,
        // que corre ANTES de que iniciar() resincronice la sesión activa. Si aquí la fuente sigue
        // siendo la radio/proxy (esRadio=true) tras abrir Spotify, confirma la condición de carrera.
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MUSIC_RESUME statePkg=${musicState.paqueteApp} [${activity.dashboardCoordinator.musicManager.diagnosticoFuente()}]")
        }
        activity.mediaCoordinator.vinylController.onPreferenceChanged()

        activity.navigationController.render(NavigationState.state.value)

        activity.dashboardCoordinator.sincronizarLedsFisicos(null)
    }

}
