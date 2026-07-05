package com.ruben.launcherruby.ui.home.startup

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.policy.AutoResumeReturnPolicy
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class HomeAutoLaunchController(
    private val appContext: Context,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val isActivityUnavailable: () -> Boolean,
    // True si ese paquete YA está reproduciendo música. Si lo está, el auto-launch
    // no lo abre: traerlo al frente interrumpe algo que el usuario ya escucha.
    private val isAlreadyPlaying: (String) -> Boolean = { false },
    private val onPackageLaunched: (String) -> Unit = {}
) {
    private val autoReturnHandler = Handler(Looper.getMainLooper())
    private var autoReturnRunnable: Runnable? = null
    private var autoReturnPriority: AutoResumeReturnPolicy.Priority? = null
    private var autoReturnReason: String? = null

    fun schedulePostStartup() {
        val activeProfile = profilePrefs.activeProfile
        if (activeProfile in autoLaunchExecutedProfiles) return
        if (!profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)) return

        lifecycleScope.launch {
            delay(AUTO_LAUNCH_INITIAL_DELAY_MS)
            if (isActivityUnavailable()) return@launch

            val app1Package = resolveLaunchablePackage(
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, Prefs.Default.AUTO_LAUNCH_APP_1)
            )
            val app2Package = resolveLaunchablePackage(
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, Prefs.Default.AUTO_LAUNCH_APP_2)
            )?.takeUnless { it == app1Package }

            if (app1Package.isNullOrBlank() && app2Package.isNullOrBlank()) return@launch

            autoLaunchExecutedProfiles.add(activeProfile)

            // FIX BUG 1: antes se usaba literal "30s" como default, ignorando el valor guardado.
            // Prefs.Default.AUTO_LAUNCH_RETURN es el String correcto ("never" | "30s" | "1m").
            val returnMode = profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, Prefs.Default.AUTO_LAUNCH_RETURN)
            executeAutoLaunch(app1Package, app2Package, returnMode)
        }
    }

    fun cancelPendingReturn() {
        autoReturnRunnable?.let { runnable ->
            autoReturnHandler.removeCallbacks(runnable)
        }
        autoReturnRunnable = null
        autoReturnPriority = null
        autoReturnReason = null
    }

    fun clearProfile(profile: String) {
        autoLaunchExecutedProfiles.remove(profile)
    }

    fun destroy() {
        cancelPendingReturn()
        autoReturnHandler.removeCallbacksAndMessages(null)
    }

    fun scheduleReturnAfterAutoResume(packageName: String) {
        if (!AutoResumeReturnPolicy.shouldReturnHome(autoResumeTriggered = true, packageName = packageName)) return
        val reason = if (JancarAppCatalog.isNativeRadioPackage(packageName)) {
            "native_radio_ready"
        } else {
            "auto_resume_ready"
        }
        scheduleReturnAfterDelay(
            delayMs = AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS,
            priority = AutoResumeReturnPolicy.Priority.READINESS,
            reason = reason
        )
    }

    private fun resolveLaunchablePackage(packageName: String?): String? =
        packageName?.takeIf { it.isNotBlank() && JancarAppCatalog.isLaunchable(appContext, it) }

    private fun executeAutoLaunch(
        firstPackage: String?,
        secondPackage: String?,
        returnMode: String
    ) {
        val firstLaunched = launchPackage(firstPackage)

        autoReturnHandler.postDelayed({
            if (isActivityUnavailable()) return@postDelayed
            val secondLaunched = launchPackage(secondPackage)
            if (firstLaunched || secondLaunched) {
                scheduleAutoReturn(returnMode)
            }
        }, AUTO_LAUNCH_BETWEEN_APPS_DELAY_MS)
    }

    private fun launchPackage(packageName: String?): Boolean {
        val clean = packageName?.takeIf { it.isNotBlank() } ?: return false
        // Ya suena esa app → no la relances (devolver false = "no lanzada", así no se
        // programa auto-retorno por ella). Evita que abrir Spotify al arrancar corte/
        // robe el foco de una canción que ya está reproduciéndose.
        if (isAlreadyPlaying(clean)) return false
        val launched = JancarAppCatalog.launch(appContext, clean, Intent.FLAG_ACTIVITY_NEW_TASK)
        if (launched) onPackageLaunched(clean)
        return launched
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
            val intent = Intent(appContext, HomeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val launched = runCatching { appContext.startActivity(intent) }.isSuccess
            CanBusDiagnosticLogger.log(
                "AUTO_RETURN_FIRE reason=$reason launched=$launched " +
                    "elapsedMs=${android.os.SystemClock.elapsedRealtime()}"
            )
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

    private companion object {
        private const val AUTO_LAUNCH_INITIAL_DELAY_MS      = 4_500L
        private const val AUTO_LAUNCH_BETWEEN_APPS_DELAY_MS = 1_000L
        private const val AUTO_RETURN_30S_MS = 30_000L
        private const val AUTO_RETURN_1M_MS  = 60_000L
        // FIX-A3: mutableSetOf no es thread-safe. schedulePostStartup().add()
        // se ejecuta desde lifecycleScope.launch y clearProfile().remove()
        // desde onDestroy() en Main Thread — race condition potencial.
        // ConcurrentHashMap.newKeySet() es lock-free para reads y thread-safe para writes.
        private val autoLaunchExecutedProfiles: MutableSet<String> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}
