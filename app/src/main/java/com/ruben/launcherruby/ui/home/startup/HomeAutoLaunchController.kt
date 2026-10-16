package com.ruben.launcherruby.ui.home.startup

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.ResultReceiver
import android.provider.Settings
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.startup.AutoLaunchBootGuard
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.features.music.policy.AutoResumeReturnPolicy
import com.ruben.launcherruby.features.music.policy.BackgroundMusicResumePolicy
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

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
    private val stillInFirstApp: (String, Long) -> Boolean = { pkg, since ->
        AutoLaunchForegroundCheck.stillInPackage(appContext, pkg, since)
    }
) {
    // Un único read de /proc (37 bytes) por instancia; el boot id no cambia en vida del proceso.
    private val bootIdActual: String? by lazy(LazyThreadSafetyMode.NONE) {
        BootSessionPolicy.leerBootIdActual()
    }
    private val autoReturnHandler = Handler(Looper.getMainLooper())
    private var launchJob: kotlinx.coroutines.Job? = null
    private var secondLaunchJob: kotlinx.coroutines.Job? = null
    private var pendingSecondLaunchRunnable: Runnable? = null
    private val pendingBackgroundResumeChecks = mutableSetOf<Runnable>()
    private var autoReturnRunnable: Runnable? = null
    private var autoReturnPriority: AutoResumeReturnPolicy.Priority? = null
    private var autoReturnReason: String? = null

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
            runCatching { appContext.startService(intent) != null }.getOrElse { error ->
                CanBusDiagnosticLogger.log("AUTO_RETURN_OVERLAY_FAILURE operation=start type=${error.javaClass.simpleName}")
                false
            }
        },
        stopOverlay = {
            runCatching { appContext.stopService(Intent(appContext, AutoResumeOverlayService::class.java)) }
        },
        canReturnHome = { !isActivityUnavailable() && !isUserBusyInSettings() },
        returnHome = { returnToHome("auto_resume_overlay") },
        fallback = {
            scheduleReturnAfterDelay(
                AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS,
                AutoResumeReturnPolicy.Priority.READINESS,
                "auto_resume_overlay_unavailable"
            )
        },
        onFinished = {
            autoReturnPriority = null
            autoReturnReason = null
        }
    )

    fun schedulePostStartup() {
        val activeProfile = profilePrefs.activeProfile
        if (activeProfile in autoLaunchExecutedProfiles) return
        // El set estático muere con el proceso, y el LMK mata este launcher a menudo.
        // El boot id persistido distingue "arranque en frío tras muerte del proceso"
        // (no relanzar) de "la radio se ha reiniciado" (sí relanzar).
        if (yaLanzadoEnEsteArranque()) {
            CanBusDiagnosticLogger.log("AUTO_LAUNCH_SKIPPED reason=already_done_this_boot profile=$activeProfile")
            return
        }
        if (launchJob?.isActive == true) return   // ya hay un intento en vuelo (onCreate + onResume)
        if (!profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)) return

        launchJob = lifecycleScope.launch {
            delay(AUTO_LAUNCH_INITIAL_DELAY_MS)
            if (isActivityUnavailable()) return@launch
            // El usuario está en otra app (p.ej. Ajustes activando un permiso): NO lanzar
            // Spotify encima. No se marca el perfil como ejecutado → el próximo onResume
            // del dashboard rellama a schedulePostStartup() y el auto-launch se hace ahí.
            if (!isLauncherForeground()) {
                CanBusDiagnosticLogger.log("AUTO_LAUNCH_DEFERRED reason=launcher_background")
                return@launch
            }

            val app1Package = resolveLaunchablePackage(
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, Prefs.Default.AUTO_LAUNCH_APP_1)
            )
            val app2Package = resolveLaunchablePackage(
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, Prefs.Default.AUTO_LAUNCH_APP_2)
            )?.takeUnless { it == app1Package }

            if (app1Package.isNullOrBlank() && app2Package.isNullOrBlank()) return@launch

            // FIX BUG 1: antes se usaba literal "30s" como default, ignorando el valor guardado.
            // Prefs.Default.AUTO_LAUNCH_RETURN es el String correcto ("never" | "30s" | "1m").
            val returnMode = profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, Prefs.Default.AUTO_LAUNCH_RETURN)
            executeAutoLaunch(app1Package, app2Package, returnMode) {
                marcarLanzadoEnEsteArranque(activeProfile)
            }
        }
    }

    fun cancelPendingReturn() {
        overlayReturnController.cancel()
        autoReturnRunnable?.let { runnable ->
            autoReturnHandler.removeCallbacks(runnable)
        }
        autoReturnRunnable = null
        autoReturnPriority = null
        autoReturnReason = null
    }

    fun cancelPendingSecondLaunch() {
        secondLaunchJob?.cancel()
        secondLaunchJob = null
        pendingSecondLaunchRunnable?.let(autoReturnHandler::removeCallbacks)
        pendingSecondLaunchRunnable = null
    }

    fun cancelPendingBackgroundResumeChecks() {
        pendingBackgroundResumeChecks.forEach(autoReturnHandler::removeCallbacks)
        pendingBackgroundResumeChecks.clear()
    }

    private fun yaLanzadoEnEsteArranque(): Boolean = AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(
        storedBootId = profilePrefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID),
        currentBootId = bootIdActual
    )

    private fun marcarLanzadoEnEsteArranque(activeProfile: String) {
        if (!autoLaunchExecutedProfiles.add(activeProfile)) return
        val bootId = bootIdActual ?: return
        // Enter the protected write before Home can cancel its lifecycle scope.
        lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + DispatcherProvider.io) {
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
        cancelPendingBackgroundResumeChecks()
        cancelPendingSecondLaunch()
        cancelPendingReturn()
        autoReturnHandler.removeCallbacksAndMessages(null)
    }

    fun scheduleReturnAfterAutoResume(packageName: String) {
        if (overlayReturnController.isManual) return
        if (packageName.isBlank()) return
        val reason = if (JancarAppCatalog.isNativeRadioPackage(packageName)) {
            "native_radio_ready"
        } else {
            "auto_resume_ready"
        }

        if (isActivityUnavailable() || isUserBusyInSettings()) return
        if (runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)) {
            cancelPendingReturn()
            overlayReturnController.start()
            if (overlayReturnController.isActive) {
                autoReturnPriority = AutoResumeReturnPolicy.Priority.READINESS
                autoReturnReason = reason
            }
        } else {
            scheduleReturnAfterDelay(
                delayMs = AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS,
                priority = AutoResumeReturnPolicy.Priority.READINESS,
                reason = reason
            )
        }
    }

    private fun resolveLaunchablePackage(packageName: String?): String? =
        packageName?.takeIf { it.isNotBlank() && JancarAppCatalog.isLaunchable(appContext, it) }

    private fun executeAutoLaunch(
        firstPackage: String?,
        secondPackage: String?,
        returnMode: String,
        onAnyPackageCompleted: () -> Unit
    ) {
        val sequenceStartedAt = System.currentTimeMillis()
        var firstOpenedVisually = false
        val firstLaunched = launchPackage(firstPackage, returnMode, onAnyPackageCompleted) { firstOpenedVisually = true }
        if (firstLaunched) {
            onAnyPackageCompleted()
        }

        cancelPendingSecondLaunch()
        val secondLaunchRunnable = Runnable {
            pendingSecondLaunchRunnable = null
            secondLaunchJob = lifecycleScope.launch {
                if (isActivityUnavailable()) return@launch
                if (isUserBusyInSettings()) {
                    CanBusDiagnosticLogger.log("AUTO_LAUNCH_DEFERRED reason=user_in_settings app=second")
                    return@launch
                }
                val allowed = isLauncherForeground() || (firstOpenedVisually && firstPackage != null &&
                    withContext(DispatcherProvider.io) { stillInFirstApp(firstPackage, sequenceStartedAt) })
                if (!allowed || isActivityUnavailable() || isUserBusyInSettings()) {
                    CanBusDiagnosticLogger.log("AUTO_LAUNCH_CANCELLED reason=foreground_changed app=second")
                    return@launch
                }
                val secondLaunched = launchPackage(secondPackage, returnMode, onAnyPackageCompleted)
                if (secondLaunched) {
                    onAnyPackageCompleted()
                }
                if (firstLaunched || secondLaunched) {
                    scheduleAutoReturn(returnMode)
                }
            }
        }
        pendingSecondLaunchRunnable = secondLaunchRunnable
        autoReturnHandler.postDelayed(secondLaunchRunnable, AutoLaunchTimingPolicy.BETWEEN_APPS_DELAY_MS)
    }

    private fun launchPackage(
        packageName: String?,
        returnMode: String,
        onAnyPackageCompleted: () -> Unit,
        onVisualLaunch: () -> Unit = {}
    ): Boolean {
        val clean = packageName?.takeIf { it.isNotBlank() } ?: return false
        // Capa 1: Ya suena esa app → no la relances (devolver false = "no lanzada", así no se
        // programa auto-retorno por ella). Evita que abrir Spotify al arrancar corte/
        // robe el foco de una canción que ya está reproduciéndose.
        if (isAlreadyPlaying(clean)) {
            onAnyPackageCompleted()
            return false
        }
        // Capa 2: play() es asíncrono. Confirmar reproducción antes de darlo por resuelto.
        if (tryResumeInBackground(clean)) {
            verifyBackgroundResume(clean, returnMode, onAnyPackageCompleted, onVisualLaunch)
            return false
        }
        // Capa 3: Proceso cerrado / frío → levantar app visualmente
        return launchVisualPackage(clean, onVisualLaunch)
    }

    private fun launchVisualPackage(packageName: String, onVisualLaunch: () -> Unit = {}): Boolean {
        val launched = JancarAppCatalog.launch(appContext, packageName, Intent.FLAG_ACTIVITY_NEW_TASK)
        if (launched) {
            onVisualLaunch()
            onPackageLaunched(packageName)
        }
        return launched
    }

    private fun verifyBackgroundResume(
        packageName: String,
        returnMode: String,
        onAnyPackageCompleted: () -> Unit,
        onVisualLaunch: () -> Unit
    ) {
        val check = object : Runnable {
            override fun run() {
                pendingBackgroundResumeChecks.remove(this)
                val hostAvailable = !isActivityUnavailable()
                val homeForeground = hostAvailable && isLauncherForeground()
                val settingsForeground = homeForeground && isUserBusyInSettings()
                if (!homeForeground || settingsForeground) return
                val playbackActive = runCatching { isPackagePlaybackActive(packageName) }.getOrDefault(false)
                when (BackgroundMusicResumePolicy.decideAfterDelay(
                    hostAvailable = hostAvailable,
                    homeForeground = homeForeground,
                    settingsForeground = settingsForeground,
                    playbackActive = playbackActive
                )) {
                    BackgroundMusicResumePolicy.Decision.SKIP -> Unit
                    BackgroundMusicResumePolicy.Decision.CONFIRMED -> onAnyPackageCompleted()
                    BackgroundMusicResumePolicy.Decision.OPEN_APP -> {
                        if (launchVisualPackage(packageName, onVisualLaunch)) {
                            onAnyPackageCompleted()
                            scheduleAutoReturn(returnMode)
                        }
                    }
                }
            }
        }
        pendingBackgroundResumeChecks.add(check)
        autoReturnHandler.postDelayed(check, BackgroundMusicResumePolicy.CONFIRM_DELAY_MS)
    }

    private fun scheduleAutoReturn(mode: String) {
        val delayMs = when (mode) {
            "30s" -> AUTO_RETURN_30S_MS
            "1m"  -> AUTO_RETURN_1M_MS
            // "never" y cualquier otro valor desconocido no programa retorno
            else  -> return
        }
        scheduleReturnAfterDelay(
            delayMs = delayMs,
            priority = AutoResumeReturnPolicy.Priority.GENERAL,
            reason = "general_auto_launch"
        )
    }

    private fun scheduleReturnAfterDelay(
        delayMs: Long,
        priority: AutoResumeReturnPolicy.Priority,
        reason: String
    ) {
        if (overlayReturnController.isManual) return
        if (!AutoResumeReturnPolicy.shouldReplace(autoReturnPriority, priority)) {
            CanBusDiagnosticLogger.log(
                "AUTO_RETURN_SCHEDULE reason=$reason delayMs=$delayMs priority=${priority.name} " +
                    "decision=kept_existing existingReason=${autoReturnReason ?: "--"} " +
                    "elapsedMs=${android.os.SystemClock.elapsedRealtime()}"
            )
            return
        }

        val replacedReason = autoReturnReason
        cancelPendingReturn()

        val runnable = Runnable {
            autoReturnRunnable = null
            autoReturnPriority = null
            autoReturnReason = null
            if (isActivityUnavailable()) return@Runnable
            // El usuario está en los Ajustes del launcher: no robarle el foco. El retorno
            // se descarta (no se reprograma): si el usuario navega, él manda.
            if (isUserBusyInSettings()) {
                CanBusDiagnosticLogger.log("AUTO_RETURN_SKIP reason=$reason user_in_settings=true")
                return@Runnable
            }
            returnToHome(reason)
        }
        autoReturnRunnable = runnable
        autoReturnPriority = priority
        autoReturnReason = reason
        CanBusDiagnosticLogger.log(
            "AUTO_RETURN_SCHEDULE reason=$reason delayMs=$delayMs priority=${priority.name} " +
                "decision=scheduled replacedReason=${replacedReason ?: "--"} " +
                "elapsedMs=${android.os.SystemClock.elapsedRealtime()}"
        )
        autoReturnHandler.postDelayed(runnable, delayMs)
    }

    private fun returnToHome(reason: String) {
        val intent = Intent(appContext, HomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val launched = runCatching { appContext.startActivity(intent) }.isSuccess
        CanBusDiagnosticLogger.log(
            "AUTO_RETURN_FIRE reason=$reason launched=$launched " +
                "elapsedMs=${android.os.SystemClock.elapsedRealtime()}"
        )
    }

    private companion object {
        private const val AUTO_LAUNCH_INITIAL_DELAY_MS      = 4_500L
        private const val AUTO_RETURN_30S_MS = 30_000L
        private const val AUTO_RETURN_1M_MS  = 60_000L
        // FIX-A3: mutableSetOf no es thread-safe. schedulePostStartup().add()
        // se ejecuta desde lifecycleScope.launch; conservar colección concurrente
        // para que las lecturas y escrituras sigan siendo seguras entre hilos.
        // ConcurrentHashMap.newKeySet() es lock-free para reads y thread-safe para writes.
        private val autoLaunchExecutedProfiles: MutableSet<String> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}
