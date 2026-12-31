package com.ruben.launcherruby.ui.home.startup

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.ResultReceiver
import android.os.SystemClock
import android.provider.Settings
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeCountdownController
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.core.prefs.AutoReturnPolicy
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.startup.AutoLaunchBootGuard
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import java.lang.ref.WeakReference

private class OverlayResultReceiver(
    handler: Handler,
    listener: (AutoResumeOverlayReturnController.Event) -> Unit
) : ResultReceiver(handler) {
    private val listenerRef = WeakReference(listener)

    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
        val listener = listenerRef.get() ?: return
        AutoResumeOverlayReturnController.Event.entries
            .firstOrNull { it.code == resultCode }?.let(listener)
    }
}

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
    private val stayedInApp: ((String, Long) -> Boolean?)? = null,
    private val isStartupUiReady: () -> Boolean = { true },
    private val powerState: StateFlow<McuState> = JancarMcuEventMonitor.state,
    private val bluetoothState: StateFlow<JancarBluetoothClient.BtSnapshot> = JancarBluetoothClient.snapshot,
    private val onStartupLaunchSettled: () -> Unit = {}
) {
    private var observedPowerState = powerState.value
    private val bootIdActual: String? by lazy(LazyThreadSafetyMode.NONE) {
        BootSessionPolicy.leerBootIdActual()
    }
    private val autoReturnHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var launchJob: Job? = null
    val isStartupLaunchPending: Boolean get() = launchJob?.isActive == true
    private var focusLossCancelsLaunch = false
    private var returnJob: Job? = null
    private var selectionTarget: AutoLaunchTarget? = null
    private var returnPlan: Plan? = null
    private var activeOverlayListener: ((AutoResumeOverlayReturnController.Event) -> Unit)? = null

    private data class Plan(val profile: String, val first: String, val second: String, val returnMode: String)

    private val overlayReturnController = AutoResumeOverlayReturnController(
        showOverlay = { listener ->
            activeOverlayListener = listener
            val receiver = OverlayResultReceiver(autoReturnHandler, listener)
            val intent = Intent(appContext, AutoResumeOverlayService::class.java)
                .putExtra(AutoResumeOverlayService.EXTRA_CALLBACK, receiver)
                .putExtra(AutoResumeOverlayService.EXTRA_DURATION_MS,
                    returnPlan?.let { AutoReturnPolicy.delayMs(it.returnMode) }
                        ?: AutoResumeCountdownController.DURATION_MS)
            runCatching { appContext.startService(intent) != null }.getOrElse { error ->
                CanBusDiagnosticLogger.log("AUTO_RETURN_OVERLAY_FAILURE operation=start type=${error.javaClass.simpleName}")
                false
            }
        },
        stopOverlay = {
            activeOverlayListener = null
            runCatching { appContext.stopService(Intent(appContext, AutoResumeOverlayService::class.java)) }
        },
        canReturnHome = { hostAvailable() },
        returnHome = { manual ->
            selectionTarget?.let { target ->
                val plan = returnPlan
                returnJob?.cancel()
                returnJob = lifecycleScope.launch { returnToHome(target, "auto_resume_overlay", manual, plan) }
            }
        },
        onCancel = {
            selectionTarget = null
            returnPlan = null
        }
    )

    init {
        syncPowerRevision(observedPowerState.powerRevision)
    }

    private val powerObserver = lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
        powerState.collect(::onPowerStateChanged)
    }

    private val callObserver = lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
        bluetoothState.map { it.isCallActive }.distinctUntilChanged().drop(1).collect { active ->
            if (active) onHomeResumed()
            else if (isLauncherForeground()) schedulePostStartup()
        }
    }

    fun onStartupFocusChanged(hasFocus: Boolean) {
        if (destroyed) return
        if (hasFocus) {
            schedulePostStartup()
        } else if (focusLossCancelsLaunch) {
            cancelStartupLaunch()
        }
    }

    private fun onPowerStateChanged(state: McuState) {
        if (destroyed) return
        val previous = observedPowerState
        observedPowerState = state
        val changedSession = state.powerRevision != previous.powerRevision
        if (changedSession) syncPowerRevision(state.powerRevision)
        if (!state.powerAwake || changedSession) onHomeResumed()
        if (state.powerAwake && (!previous.powerAwake || changedSession)) schedulePostStartup()
    }

    fun schedulePostStartup() {
        if (!hostAvailable() || !isStartupUiReady()) return
        val activeProfile = profilePrefs.activeProfile
        if (hasExecutedInRevision(activeProfile, observedPowerState.powerRevision) || yaLanzadoEnEsteArranque()) return
        if (launchJob?.isActive == true || !autoLaunchEnabled()) return
        focusLossCancelsLaunch = true
        val job = lifecycleScope.launch {
            delay(AUTO_LAUNCH_INITIAL_DELAY_MS)
            if (!hostAvailable() || !isLauncherForeground() || !isStartupUiReady() || !autoLaunchEnabled() ||
                profilePrefs.activeProfile != activeProfile) return@launch
            val plan = readPlan()
            val packages = withContext(DispatcherProvider.io) {
                listOf(plan.first, plan.second).distinct().mapNotNull(::resolveLaunchablePackage)
            }
            if (packages.isEmpty() || !hostAvailable() || !isLauncherForeground() || !isStartupUiReady() || !isCurrent(plan)) {
                return@launch
            }
            val sequence = StartupAppSequence(
                canRun = { hostAvailable() && isCurrent(plan) },
                isHomeForeground = { isLauncherForeground() && isStartupUiReady() },
                stillInApp = { target ->
                    withContext(DispatcherProvider.telemetry) { checkStayedInApp(target) }
                },
                isAlreadyPlaying = isAlreadyPlaying,
                tryResumeInBackground = tryResumeInBackground,
                isPlaybackActive = isPackagePlaybackActive,
                openPackage = { pkg ->
                    val wasCancellable = focusLossCancelsLaunch
                    // The launched app takes Home's focus as part of opening.
                    focusLossCancelsLaunch = false
                    JancarAppCatalog.launch(appContext, pkg, Intent.FLAG_ACTIVITY_NEW_TASK).also { launched ->
                        if (launched) onPackageLaunched(pkg)
                        else if (launchJob === coroutineContext[Job]) focusLossCancelsLaunch = wasCancellable
                    }
                },
                elapsedMs = SystemClock::elapsedRealtime
            )
            val target = sequence.run(packages) { marcarLanzadoEnEsteArranque(plan.profile) }
            val delayMs = AutoReturnPolicy.delayMs(plan.returnMode)
            if (target != null && delayMs != null && isCurrent(plan)) {
                selectionTarget = target
                returnPlan = plan
                scheduleReturnAfterAutoResume(target.packageName)
            }
        }
        launchJob = job
        job.invokeOnCompletion {
            if (launchJob === job) focusLossCancelsLaunch = false
            onStartupLaunchSettled()
        }
    }

    /** Home returning invalidates the whole sequence, including delayed music confirmation. */
    fun onHomeResumed() {
        cancelStartupLaunch()
        selectionTarget = null
        returnPlan = null
        cancelPendingReturn()
    }

    private fun cancelStartupLaunch() {
        val pendingLaunch = launchJob
        launchJob = null
        focusLossCancelsLaunch = false
        pendingLaunch?.cancel()
    }

    /** Called for user app choices before opening them; startup launches use their own sequence. */
    fun onMusicAppOpening(packageName: String) {
        if (destroyed) return
        onHomeResumed()
        selectionTarget = AutoLaunchTarget(packageName, System.currentTimeMillis(), SystemClock.elapsedRealtime())
    }

    private fun cancelPendingReturn() {
        returnJob?.cancel()
        returnJob = null
        activeOverlayListener = null
        overlayReturnController.cancel()
    }

    private fun hostAvailable(): Boolean {
        val current = powerState.value
        // A conflated OFF/ON must retire old jobs before another delayed action can run.
        return !destroyed && current.powerAwake && current.powerRevision == observedPowerState.powerRevision &&
            !bluetoothState.value.isCallActive && !isActivityUnavailable() && !isUserBusyInSettings()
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

    private fun yaLanzadoEnEsteArranque(): Boolean =
        observedPowerState.powerRevision == 0L && AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(
            storedBootId = profilePrefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID),
            currentBootId = bootIdActual
        )

    private fun marcarLanzadoEnEsteArranque(activeProfile: String) {
        val revision = observedPowerState.powerRevision
        if (!markExecutedInRevision(activeProfile, revision)) return
        val bootId = bootIdActual ?: return
        // Enter the protected write before Home can cancel its lifecycle scope.
        lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + DispatcherProvider.storage) {
                val persisted = runCatching {
                    profilePrefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID, activeProfile) == bootId ||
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
        callObserver.cancel()
        onHomeResumed()
        autoReturnHandler.removeCallbacksAndMessages(null)
    }

    fun scheduleReturnAfterAutoResume(packageName: String) {
        if (destroyed) return
        val target = selectionTarget?.takeIf { it.packageName == packageName } ?: return
        if (overlayReturnController.isManual || !hostAvailable()) return
        if (overlayReturnController.isActive || returnJob?.isActive == true) return
        cancelPendingReturn()
        val plan = returnPlan
        val startupDelayMs = plan?.let { AutoReturnPolicy.delayMs(it.returnMode) }
        if (runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)) {
            val deadline = startupDelayMs?.let { SystemClock.elapsedRealtime() + it }
            overlayReturnController.start {
                val remainingMs = deadline?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0L) }
                    ?: AutoReturnPolicy.RETURN_HOME_DELAY_MS
                scheduleReturnAfterDelay(remainingMs, target, "auto_resume_overlay_unavailable", plan)
            }
        } else {
            scheduleReturnAfterDelay(startupDelayMs ?: AutoReturnPolicy.RETURN_HOME_DELAY_MS,
                target, "auto_resume_ready", plan)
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
            returnToHome(target, reason, plan = plan)
        }
    }

    private suspend fun returnToHome(target: AutoLaunchTarget, reason: String, manual: Boolean = false, plan: Plan? = null) {
        if (!hostAvailable() || isLauncherForeground() || (!manual && plan != null && !isCurrent(plan))) {
            clearReturnTarget(target)
            return
        }
        if (!manual) {
            val unchanged = withContext(DispatcherProvider.telemetry) {
                checkStayedInApp(target)
            }
            if (!hostAvailable() || isLauncherForeground() || (plan != null && !isCurrent(plan))) {
                clearReturnTarget(target)
                return
            }
            if (unchanged != true) {
                CanBusDiagnosticLogger.log("AUTO_RETURN_SKIP reason=$reason foreground=${if (unchanged == null) "unknown" else "changed"}")
                clearReturnTarget(target)
                return
            }
        }
        val intent = Intent(appContext, HomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val launched = runCatching { appContext.startActivity(intent) }.isSuccess
        CanBusDiagnosticLogger.log("AUTO_RETURN_FIRE reason=$reason launched=$launched elapsedMs=${SystemClock.elapsedRealtime()}")
        clearReturnTarget(target)
    }

    private fun clearReturnTarget(target: AutoLaunchTarget) {
        if (target === selectionTarget) {
            selectionTarget = null
            returnPlan = null
        }
    }

    private fun checkStayedInApp(target: AutoLaunchTarget): Boolean? =
        if (stayedInApp != null) {
            stayedInApp.invoke(target.packageName, target.openedAtMs)
        } else {
            AutoLaunchForegroundCheck.stayedInPackage(
                appContext,
                target.packageName,
                target.openedAtMs,
                target.openedElapsedMs
            )
        }

    private companion object {
        private const val AUTO_LAUNCH_INITIAL_DELAY_MS = 4_500L
        private val autoLaunchExecutedProfiles: MutableSet<String> = mutableSetOf()
        private var autoLaunchPowerRevision: Long? = null

        @Synchronized
        private fun syncPowerRevision(revision: Long) {
            if (autoLaunchPowerRevision != revision) {
                autoLaunchExecutedProfiles.clear()
                autoLaunchPowerRevision = revision
            }
        }

        @Synchronized
        private fun hasExecutedInRevision(profile: String, revision: Long): Boolean {
            syncPowerRevision(revision)
            return profile in autoLaunchExecutedProfiles
        }

        @Synchronized
        private fun markExecutedInRevision(profile: String, revision: Long): Boolean {
            syncPowerRevision(revision)
            return autoLaunchExecutedProfiles.add(profile)
        }
    }
}
