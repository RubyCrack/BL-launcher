package com.ruben.launcherruby.ui.home

import android.content.Context
import android.content.Intent
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import android.Manifest
import android.view.View
import androidx.core.content.edit
import com.ruben.launcherruby.ui.home.memory.AndroidHomeMemoryOptimizationBackend
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizer
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizerController
import com.ruben.launcherruby.ui.home.memory.HomeMemoryProtectedPackages
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingPolicy
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions
import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.*
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.activities.AppsActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.home.dashboard.*


/** Binds Home dock gestures, app choices and diagnostic recording actions. */
internal class HomeDockController(activity: HomeActivity) {
    @Volatile
    private var host: HomeActivity? = activity
    private val appContext: Context = activity.applicationContext
    private val activity get() = checkNotNull(host)
    fun detach() {
        recordingJob?.cancel()
        recordingJob = null
        memoryOptimizerControllerRef = null
        host = null
    }
    internal var memoryOptimizerControllerRef: HomeMemoryOptimizerController? = null

    internal val memoryOptimizerController: HomeMemoryOptimizerController
        get() = memoryOptimizerControllerRef ?: run {
            val currentHost = activity
            val optimizer = HomeMemoryOptimizer(
                AndroidHomeMemoryOptimizationBackend(appContext)
            )
            HomeMemoryOptimizerController(
                scope = currentHost.homeScope,
                optimizeAction = optimizer::optimize,
                protectedPackages = ::memoryOptimizationProtectedPackages,
                inactivityOption = {
                    host?.prefs?.getSafeString(Prefs.Key.MEMORY_INACTIVITY, Prefs.Default.MEMORY_INACTIVITY)
                        ?: Prefs.Default.MEMORY_INACTIVITY
                },
                beforeOptimize = AppIconCache::trim,
                feedback = { message -> AlertUtils.show(appContext, message) }
            )

        }.also { memoryOptimizerControllerRef = it }

    fun bind() {
        activity.views.btnHome.setBounceClickListener { memoryOptimizerController.optimize() }
        activity.views.btnPhone.setBounceClickListener {
            activity.appFallbackController.launchOrSelect(
                title = "Seleccionar teléfono",
                currentPackage = activity.prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                saveSelection = { activity.prefs.edit { putString(Prefs.Key.PKG_PHONE, it) } }
            )
        }
        activity.views.btnApps.setBounceClickListener {
            activity.viewModel.musicManager.cancelPendingAutoResume()
            activity.startActivity(Intent(activity, AppsActivity::class.java))
        }
        activity.views.btnMusic.setBounceClickListener { activity.mediaCoordinator.musicAppSelectorController.openActiveOrSelector(it) }
        activity.views.btnNav.setBounceClickListener {
            if (activity.dashboardCoordinator.isCardFreeformActive) {
                activity.dashboardCoordinator.restoreCardFreeformMap()
                return@setBounceClickListener
            }
            val p = activity.profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            activity.appFallbackController.launchOrSelect(
                title = "Seleccionar navegación",
                currentPackage = p,
                saveSelection = { activity.profilePrefs.putString(Prefs.Key.PKG_NAV, it) }
            )
        }
        activity.views.btnWeb.setBounceClickListener {
            val p = activity.prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            activity.appFallbackController.launchOrSelect("Seleccionar buscador", p, {
                activity.prefs.edit { putString(Prefs.Key.PKG_SEARCH, it) }
            }, fallbackUrl = "https://www.google.com")
        }
        activity.views.btnSettings.setBounceClickListener { activity.startActivity(Intent(activity, SettingsActivity::class.java)) }
        activity.views.btnProfile?.let { profileBtn ->
            activity.profileSwitchController.bind(profileBtn, activity.views.btnProfileTouchTarget ?: profileBtn)
        }
        activity.mediaCoordinator.bindControls()
        configurarCanBusLogToggle()
        activity.mediaCoordinator.bindWidgetAccess()
    }

    internal fun memoryOptimizationProtectedPackages(): Set<String> {
        val currentHost = host ?: return emptySet()
        return HomeMemoryProtectedPackages.collect(
            dynamicPackages = listOf(
                currentHost.packageName,
                currentHost.viewModel.musicManager.state.value.paqueteApp,
                currentHost.viewModel.musicManager.paquetePreferido.orEmpty(),
                currentHost.profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, ""),
                currentHost.profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV),
                currentHost.prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                currentHost.prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH),
                currentHost.profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, ""),
                currentHost.profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, ""),
                JancarSystemClient.memoryAppPackage.value.orEmpty()
            ),
            oemPackages = JancarAppCatalog.memoryProtectedPackages
        )
    }

    internal fun configurarCanBusLogToggle() {
        activity.views.safeRouteViewCard?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
        activity.views.safeRouteViewClassic?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
        activity.views.safeRouteViewPerformance?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
    }

    internal fun alternarRegistroCanBusDesdeHome() {
        val currentHost = host ?: return
        if (com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger.isActive) {
            AlertUtils.show(appContext, "Registro FPS en curso — páralo en Ajustes antes de grabar CAN")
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
                CanBusDiagnosticLogger.startSession(currentHost)
                currentHost.dashboardCoordinator.performanceSafetyController.onCanLog(true)
                currentHost.dashboardCoordinator.performanceSafetyController.refresh()
            }
            DiagnosticRecordingPolicy.Action.STOP_CAN_THEN_START_PERF -> requestRecordingTransition(RecordingTransitionCoordinator.Target.PERFORMANCE)
            DiagnosticRecordingPolicy.Action.STOP_PERF -> requestRecordingTransition(RecordingTransitionCoordinator.Target.STOP_ALL)
            DiagnosticRecordingPolicy.Action.STOP_COMBINED -> requestRecordingTransition(RecordingTransitionCoordinator.Target.STOP_COMBINED)
            DiagnosticRecordingPolicy.Action.IGNORE -> Unit
        }
    }

    internal fun requestRecordingTransition(target: RecordingTransitionCoordinator.Target) {
        val launchHost = host ?: return
        recordingJob?.cancel()
        recordingJob = launchHost.homeScope.launch {
            val result = DiagnosticRecordingTransitions.request(appContext, target)
            val currentHost = host ?: return@launch
            if (currentHost.isFinishing || currentHost.isDestroyed || currentHost.dashboardCoordinator.destructionPrepared) {
                return@launch
            }
            if (result == RecordingTransitionCoordinator.Result.REQUEST_PERMISSION) {
                currentHost.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), HomeActivity.REQ_CAN_LOG_WRITE_STORAGE)
            }
            currentHost.dashboardCoordinator.performanceSafetyController.refresh()
        }
    }

    internal var recordingJob: Job? = null

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            if (!activity.prefsCache.motion.touch || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                action(v)
                return@setOnClickListener
            }
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).setInterpolator(com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerate).withLayer().withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).setInterpolator(com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerate).withLayer().start()
            }.start()
            action(v)
        }
    }
}
