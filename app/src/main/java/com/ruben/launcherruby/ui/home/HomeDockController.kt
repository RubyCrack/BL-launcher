package com.ruben.launcherruby.ui.home

import android.content.Context
import android.content.Intent
import com.ruben.launcherruby.ui.common.DiagnosticRecordingDialog
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import android.Manifest
import android.view.View
import androidx.core.content.edit
import com.ruben.launcherruby.ui.home.memory.AndroidHomeMemoryOptimizationBackend
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizer
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizerController
import com.ruben.launcherruby.ui.home.memory.HomeMemoryProtectedPackages
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions
import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import kotlinx.coroutines.*
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.activities.AppsActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity


/** Binds Home dock gestures, app choices and diagnostic recording actions. */
internal class HomeDockController(activity: HomeActivity) {
    @Volatile
    private var host: HomeActivity? = activity
    private val appContext: Context = activity.applicationContext
    private val activity get() = checkNotNull(host)
    fun detach() {
        recordingJob?.cancel()
        recordingJob = null
        cancelMemoryOptimization()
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
        activity.views.btnHome.setBounceClickListener {
            if (com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake) {
                memoryOptimizerController.optimize()
            }
        }
        activity.views.btnPhone.setBounceClickListener {
            activity.appFallbackController.launchOrSelect(
                title = "Seleccionar teléfono",
                currentPackage = activity.prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                saveSelection = { activity.prefs.edit { putString(Prefs.Key.PKG_PHONE, it) } }
            )
        }
        activity.views.btnApps.setBounceClickListener {
            val currentHost = host ?: return@setBounceClickListener
            if (currentHost.isFinishing || currentHost.isDestroyed) return@setBounceClickListener
            currentHost.viewModel.musicManager.cancelPendingAutoResume()
            runCatching { currentHost.startActivity(Intent(currentHost, AppsActivity::class.java)) }
        }
        activity.views.btnMusic.setBounceClickListener { activity.mediaCoordinator.musicAppSelectorController.openActiveOrSelector(it) }
        activity.views.btnNav.setBounceClickListener {
            if (activity.dashboardCoordinator.isCardFreeformActive) {
                activity.dashboardCoordinator.launchCardFreeformMap()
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
            val touchTarget = activity.views.btnProfileTouchTarget
            activity.profileSwitchController.bind(
                profileBtn, touchTarget ?: profileBtn, fillFallbackBounds = touchTarget === profileBtn
            )
        }
        activity.mediaCoordinator.bindControls()
        configurarCanBusLogToggle()
        activity.mediaCoordinator.bindWidgetAccess()
    }

    fun cancelMemoryOptimization() {
        memoryOptimizerControllerRef?.cancel()
    }

    internal fun memoryOptimizationProtectedPackages(): Set<String> {
        val currentHost = host ?: return emptySet()
        var preferredNav = ""
        val basePackages = listOf(
            currentHost.packageName,
            currentHost.viewModel.musicManager.state.value.paqueteApp,
            currentHost.viewModel.musicManager.paquetePreferido.orEmpty(),
            currentHost.profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, ""),
            currentHost.profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV).also { preferredNav = it },
            currentHost.prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
            currentHost.prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH),
            currentHost.profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, ""),
            currentHost.profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, ""),
            JancarSystemClient.memoryAppPackage.value.orEmpty()
        )
        val freeformNav = if (currentHost.dashboardCoordinator.isCardFreeformActive) {
            com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher.resolveNavigationIntent(preferredNav) { pkg ->
                currentHost.packageManager.getLaunchIntentForPackage(pkg)
            }?.component?.packageName.orEmpty()
        } else ""
        val activeNavPackages = if (com.ruben.launcherruby.features.maps.navigation.NavigationState.state.value.active) {
            listOf("com.waze", "com.google.android.apps.maps")
        } else emptyList()
        return HomeMemoryProtectedPackages.collect(
            dynamicPackages = basePackages + freeformNav + activeNavPackages,
            oemPackages = JancarAppCatalog.memoryProtectedPackages
        )
    }

    internal fun configurarCanBusLogToggle() {
        activity.views.safeRouteViewCard?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { mostrarRegistrosDesdeHome() }
        }
        activity.views.safeRouteViewClassic?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { mostrarRegistrosDesdeHome() }
        }
        activity.views.safeRouteViewPerformance?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { mostrarRegistrosDesdeHome() }
        }
    }

    internal fun mostrarRegistrosDesdeHome() {
        val currentHost = host ?: return
        DiagnosticRecordingDialog.show(currentHost) {
            requestRecordingTransition(RecordingTransitionCoordinator.Target.STOP_ALL)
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
            currentHost.refreshRecordingStateUi()
        }
    }

    internal var recordingJob: Job? = null

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            val currentHost = host ?: return@setOnClickListener
            if (!currentHost.prefsCache.motion.touch || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                action(v)
                return@setOnClickListener
            }
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).setInterpolator(com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerate).withEndAction {
                if (v.isAttachedToWindow) {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).setInterpolator(com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerate).start()
                }
            }.start()
            action(v)
        }
    }
}
