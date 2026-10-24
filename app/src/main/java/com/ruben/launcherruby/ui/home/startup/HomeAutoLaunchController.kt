package com.ruben.launcherruby.ui.home.startup

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.ResultReceiver
import android.provider.Settings
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeCountdownController
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.startup.AutoLaunchBootGuard
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.features.music.policy.AutoResumeReturnPolicy
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect

class HomeAutoLaunchController(
    private val appContext: Context,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val isActivityUnavailable: () -> Boolean,
    private val isPackagePlaybackActive: (String) -> Boolean,
    // True si ese paquete YA está reproduciendo música. Si lo está, el auto-launch
    // no lo abre: traerlo al frente interrumpe algo que el usuario ya escucha.
    private val isAlreadyPlaying: (String) -> Boolean = { false },
    // Intenta reanudar en segundo plano. Si acepta play(), se confirma el estado
    // antes de decidir si hace falta abrir la app visualmente.
    private val tryResumeInBackground: (String) -> Boolean = { false },
    private val onPackageLaunched: (String) -> Unit = {},
    // True si el launcher (Home) está en primer plano. El auto-launch solo dispara desde
    // el dashboard: si el usuario está en Ajustes u otra app al vencer el delay, NO se le
    // roba el foco — se pospone al próximo onResume (que rellama a schedulePostStartup).
    private val isLauncherForeground: () -> Boolean = { true },
    // True si los Ajustes del launcher están en primer plano al vencer el auto-retorno:
    // el usuario está haciendo cosas → el timer no debe devolverlo al dashboard.
    private val isUserBusyInSettings: () -> Boolean = { false },
    private val stayedInApp: (String, Long) -> Boolean? = { pkg, since ->
        AutoLaunchForegroundCheck.stayedInPackage(appContext, pkg, since)
    },
    private val isStartupUiReady: () -> Boolean = { true },
    private val powerState: StateFlow<McuState> = JancarMcuEventMonitor.state
) {
    private var observedPowerState = powerState.value
    private val bootIdActual: String? by lazy(LazyThreadSafetyMode.NONE) {
        BootSessionPolicy.leerBootIdActual()
    }
    private val autoReturnHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var launchJob: kotlinx.coroutines.Job? = null
    private var launchDelayPending = false
    private var returnJob: kotlinx.coroutines.Job? = null
    private var selectionTarget: AutoLaunchTarget? = null
    private var returnPlan: Plan? = null

    private data class Plan(val profile: String, val first: String, val second: String, val returnMode: String)

    private val overlayReturnController = AutoResumeOverlayReturnController(
        showOverlay = { listener ->
            val receiver = object : ResultReceiver(autoReturnHandler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    AutoResumeOverlayReturnController.Event.entries
                        .firstOrNull { it.code == resultCode }?.let(listener)
                }
            }
            val intent = Intent(appContext, AutoResumeOverlayService::class.java)
                .putExtra(AutoResumeOverlayService.EXTRA_CALLBACK, receiver)
                .putExtra(AutoResumeOverlayService.EXTRA_DURATION_MS,
                    returnPlan?.let { AutoResumeReturnPolicy.delayMs(it.returnMode) }
                        ?: AutoResumeCountdownController.DURATION_MS)
            runCatching { appContext.startService(intent) != null }.getOrElse { error ->
                CanBusDiagnosticLogger.log("AUTO_RETURN_OVERLAY_FAILURE operation=start type=${error.javaClass.simpleName}")
                false
            }
        },
        stopOverlay = {
            runCatching { appContext.stopService(Intent(appContext, AutoResumeOverlayService::class.java)) }
        },
        canReturnHome = { hostAvailable() },
        returnHome = { manual ->
            selectionTarget?.let { target ->
                val plan = returnPlan
                returnJob = lifecycleScope.launch { returnToHome(target, "auto_resume_overlay", manual, plan) }
            }
        },
        fallback = {
            selectionTarget?.let { target ->
                scheduleReturnAfterDelay(returnPlan?.let { AutoResumeReturnPolicy.delayMs(it.returnMode) }
                    ?: AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS, target, "auto_resume_overlay_unavailable", returnPlan)
            }
        }
    )

    private val powerObserver = lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
        powerState.collect(::onPowerStateChanged)
    }

    fun onStartupFocusChanged(hasFocus: Boolean) {
        if (destroyed) return
        if (hasFocus) {
            schedulePostStartup()
        } else if (launchDelayPending) {
            // The first app also loses Home focus; only retire the initial countdown.
            launchDelayPending = false
            launchJob?.cancel()
            launchJob = null
        }
    }

    private fun onPowerStateChanged(state: McuState) {
        if (destroyed) return
        val previous = observedPowerState
        observedPowerState = state
        val changedSession = state.powerRevision != previous.powerRevision
        if (!state.powerAwake || changedSession) onHomeResumed()
        if (state.powerAwake && (!previous.powerAwake || changedSession)) schedulePostStartup()
    }

    fun schedulePostStartup() {
        if (!hostAvailable() || !isStartupUiReady()) return
        val activeProfile = profilePrefs.activeProfile
        if (activeProfile in autoLaunchExecutedProfiles || yaLanzadoEnEsteArranque()) return
        if (launchJob?.isActive == true || !autoLaunchEnabled()) return
        launchDelayPending = true
        launchJob = lifecycleScope.launch {
            delay(AUTO_LAUNCH_INITIAL_DELAY_MS)
            launchDelayPending = false
            if (!hostAvailable() || !isLauncherForeground() || !isStartupUiReady() || !autoLaunchEnabled() ||
                profilePrefs.activeProfile != activeProfile) return@launch
            val plan = readPlan()
            val packages = listOf(plan.first, plan.second).distinct().mapNotNull(::resolveLaunchablePackage)
            if (packages.isEmpty()) return@launch
            val sequence = StartupAppSequence(
                canRun = { hostAvailable() && isCurrent(plan) },
                isHomeForeground = { isLauncherForeground() && isStartupUiReady() },
                stillInApp = { target ->
                    withContext(DispatcherProvider.telemetry) { stayedInApp(target.packageName, target.openedAtMs) }
                },
                isAlreadyPlaying = isAlreadyPlaying,
                tryResumeInBackground = tryResumeInBackground,
                isPlaybackActive = isPackagePlaybackActive,
                openPackage = { pkg ->
                    JancarAppCatalog.launch(appContext, pkg, Intent.FLAG_ACTIVITY_NEW_TASK).also { launched ->
                        if (launched) onPackageLaunched(pkg)
                    }
                }
            )
            val target = sequence.run(packages) { marcarLanzadoEnEsteArranque(plan.profile) }
            val delayMs = AutoResumeReturnPolicy.delayMs(plan.returnMode)
            if (target != null && delayMs != null && isCurrent(plan)) {
                selectionTarget = target
                returnPlan = plan
                scheduleReturnAfterAutoResume(target.packageName)
            }
        }
    }

    /** Home returning invalidates the whole sequence, including delayed music confirmation. */
    fun onHomeResumed() {
        launchDelayPending = false
        launchJob?.cancel()
        launchJob = null
        selectionTarget = null
        returnPlan = null
        cancelPendingReturn()
    }

    /** Called for user app choices before opening them; startup launches use their own sequence. */
    fun onMusicAppOpening(packageName: String) {
        if (destroyed) return
        onHomeResumed()
        selectionTarget = AutoLaunchTarget(packageName, System.currentTimeMillis())
    }

    fun cancelPendingReturn() {
        returnJob?.cancel()
        returnJob = null
        overlayReturnController.cancel()
    }

    private fun hostAvailable(): Boolean {
        val current = powerState.value
        // A conflated OFF/ON must retire old jobs before another delayed action can run.
        return !destroyed && current.powerAwake && current.powerRevision == observedPowerState.powerRevision &&
            !isActivityUnavailable() && !isUserBusyInSettings()
    }

    private fun autoLaunchEnabled(): Boolean =
        profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)

    private fun readPlan() = Plan(
        profilePrefs.activeProfile,
        profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, Prefs.Default.AUTO_LAUNCH_APP_1),
        profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, Prefs.Default.AUTO_LAUNCH_APP_2),
        profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, Prefs.Default.AUTO_LAUNCH_RETURN)
    )

    private fun isCurrent(plan: Plan): Boolean = autoLaunchEnabled() && readPlan() == plan

    private fun yaLanzadoEnEsteArranque(): Boolean = AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(
        storedBootId = profilePrefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID),
        currentBootId = bootIdActual
    )

    private fun marcarLanzadoEnEsteArranque(activeProfile: String) {
        if (!autoLaunchExecutedProfiles.add(activeProfile)) return
        val bootId = bootIdActual ?: return
        // Enter the protected write before Home can cancel its lifecycle scope.
        lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + DispatcherProvider.storage) {
                val persisted = runCatching {
                    profilePrefs.putStringSync(Prefs.Key.AUTO_LAUNCH_BOOT_ID, bootId, activeProfile)
                }.getOrDefault(false)
                if (!persisted) {
                    CanBusDiagnosticLogger.log("AUTO_LAUNCH_BOOT_MARK_FAILURE profile=$activeProfile")
                }
            }
        }
    }

    fun destroy() {
        destroyed = true
        powerObserver.cancel()
        onHomeResumed()
        autoReturnHandler.removeCallbacksAndMessages(null)
    }

    fun scheduleReturnAfterAutoResume(packageName: String) {
        if (destroyed) return
        val target = selectionTarget?.takeIf { it.packageName == packageName } ?: return
        if (overlayReturnController.isManual || !hostAvailable()) return
        cancelPendingReturn()
        if (runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)) {
            overlayReturnController.start()
        } else {
            scheduleReturnAfterDelay(returnPlan?.let { AutoResumeReturnPolicy.delayMs(it.returnMode) }
                ?: AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS, target, "auto_resume_ready", returnPlan)
        }
    }

    private fun resolveLaunchablePackage(packageName: String): String? =
        packageName.takeIf { it.isNotBlank() && JancarAppCatalog.isLaunchable(appContext, it) }

    private fun scheduleReturnAfterDelay(delayMs: Long, target: AutoLaunchTarget, reason: String, plan: Plan? = null) {
        if (!hostAvailable() || overlayReturnController.isManual) return
        cancelPendingReturn()
        returnJob = lifecycleScope.launch {
            CanBusDiagnosticLogger.log("AUTO_RETURN_SCHEDULE reason=$reason delayMs=$delayMs")
            delay(delayMs)
            if (plan == null || isCurrent(plan)) returnToHome(target, reason, plan = plan)
        }
    }

    private suspend fun returnToHome(target: AutoLaunchTarget, reason: String, manual: Boolean = false, plan: Plan? = null) {
        if (!hostAvailable() || isLauncherForeground()) return
        if (!manual) {
            val unchanged = withContext(DispatcherProvider.telemetry) {
                stayedInApp(target.packageName, target.openedAtMs)
            }
            if (!hostAvailable() || isLauncherForeground() || unchanged == false || (plan != null && !isCurrent(plan))) {
                CanBusDiagnosticLogger.log("AUTO_RETURN_SKIP reason=$reason foreground_changed=true")
                return
            }
            // shortcut: without Usage Access retain timed return; require it for strict external-app tracking.
            if (unchanged == null) CanBusDiagnosticLogger.log("AUTO_RETURN_FOREGROUND_UNKNOWN reason=$reason")
        }
        val intent = Intent(appContext, HomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val launched = runCatching { appContext.startActivity(intent) }.isSuccess
        CanBusDiagnosticLogger.log("AUTO_RETURN_FIRE reason=$reason launched=$launched elapsedMs=${android.os.SystemClock.elapsedRealtime()}")
    }

    private companion object {
        private const val AUTO_LAUNCH_INITIAL_DELAY_MS = 4_500L
        private val autoLaunchExecutedProfiles: MutableSet<String> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}
