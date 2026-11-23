package com.ruben.launcherruby.ui.home.startup

import android.Manifest
import android.content.pm.PackageManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.ruben.launcherruby.ui.common.InAppAlertManager
import com.ruben.launcherruby.ui.common.InAppAlertPriority
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapFallbackPolicy
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ruben.launcherruby.core.events.DispatcherProvider

class HomeStartupHealthController(
    private val activity: AppCompatActivity,
    private val lifecycleScope: CoroutineScope,
    private val musicManager: MusicManager,
    private val powerState: StateFlow<McuState> = JancarMcuEventMonitor.state
) {
    // FIX BUG 2: era companion object var → estado compartido entre instancias (JVM static).
    // Si HomeActivity se recrea (cambio de dashboard → recreate()), healthToastShown
    // permanecía true y el health check nunca volvía a ejecutarse en la nueva instancia.
    // Movido a var de instancia: cada HomeActivity tiene su propio estado.
    private var healthToastShown = false
    private var checkJob: Job? = null

    fun scheduleCheck() {
        if (healthToastShown || checkJob?.isActive == true) return
        checkJob = lifecycleScope.launch {
            delay(STARTUP_HEALTH_DELAY_MS)
            val appContext = activity.applicationContext
            while (currentCoroutineContext().isActive && !activity.isDestroyed && !activity.isFinishing) {
                if (!awaitVisibleAndAwake()) return@launch
                val issues = withContext(DispatcherProvider.telemetry) {
                    buildList {
                        if (!musicManager.tienePermisoNotificaciones()) add("notificaciones off")
                        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                            add("GPS sin permiso")
                        }
                        HomeStartupMapWarningPolicy.resolve(MapDiagnostics.inspect(appContext))?.let(::add)
                    }
                }
                if (!canShowHealthAlert()) continue
                if (issues.isNotEmpty()) {
                    healthToastShown = true
                    InAppAlertManager.showStartup(
                        "Revisar: ${issues.take(MAX_VISIBLE_ISSUES).joinToString(" · ")}",
                        priority = InAppAlertPriority.WARNING
                    )
                }
                return@launch
            }
        }
    }

    private suspend fun awaitVisibleAndAwake(): Boolean {
        while (currentCoroutineContext().isActive && !canShowHealthAlert()) {
            if (activity.isDestroyed || activity.isFinishing ||
                activity.lifecycle.currentState == Lifecycle.State.DESTROYED
            ) {
                return false
            }
            if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                if (!awaitResumed()) return false
            } else if (!powerState.value.powerAwake) {
                powerState.first { it.powerAwake }
            }
        }
        return canShowHealthAlert()
    }

    private suspend fun awaitResumed(): Boolean {
        val lifecycle = activity.lifecycle
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return true
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) return false
        return suspendCancellableCoroutine { continuation ->
            val observer = object : LifecycleEventObserver {
                override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                    if (event == Lifecycle.Event.ON_RESUME && continuation.isActive) {
                        lifecycle.removeObserver(this)
                        continuation.resume(true)
                    } else if (event == Lifecycle.Event.ON_DESTROY && continuation.isActive) {
                        lifecycle.removeObserver(this)
                        continuation.resume(false)
                    }
                }
            }
            lifecycle.addObserver(observer)
            continuation.invokeOnCancellation { lifecycle.removeObserver(observer) }
        }
    }

    private fun canShowHealthAlert(): Boolean =
        !activity.isDestroyed &&
            !activity.isFinishing &&
            powerState.value.powerAwake &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private companion object {
        private const val STARTUP_HEALTH_DELAY_MS = 7_000L
        private const val MAX_VISIBLE_ISSUES = 3
    }
}

internal object HomeStartupMapWarningPolicy {
    fun resolve(state: MapDiagnostics.State): String? {
        if (MapFallbackPolicy.resolve(state).mode != MapFallbackPolicy.Mode.FATAL) return null

        val fatalIssues = buildList {
            if (state.isApiKeyMissing) add("KEY")
            if (state.isPlayServicesUnavailable) add("PLAY")
            if (state.lastErrorFatal || (state.lastError != null && state.lastMapReadyAgeMs == null)) {
                add("ERR")
            }
        }
        return fatalIssues.takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "Maps ", separator = ", ")
    }
}
