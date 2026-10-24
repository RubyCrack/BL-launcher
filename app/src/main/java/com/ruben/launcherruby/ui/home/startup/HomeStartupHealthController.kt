package com.ruben.launcherruby.ui.home.startup

import android.Manifest
import android.content.pm.PackageManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import com.ruben.launcherruby.ui.common.InAppAlertManager
import com.ruben.launcherruby.ui.common.InAppAlertPriority
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapFallbackPolicy
import com.ruben.launcherruby.features.music.MusicManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ruben.launcherruby.core.events.DispatcherProvider

class HomeStartupHealthController(
    private val activity: AppCompatActivity,
    private val lifecycleScope: CoroutineScope,
    private val musicManager: MusicManager,
    private val carManager: CarTelemetryManager
) {
    // FIX BUG 2: era companion object var → estado compartido entre instancias (JVM static).
    // Si HomeActivity se recrea (cambio de dashboard → recreate()), healthToastShown
    // permanecía true y el health check nunca volvía a ejecutarse en la nueva instancia.
    // Movido a var de instancia: cada HomeActivity tiene su propio estado.
    private var healthToastShown = false

    fun scheduleCheck() {
        if (healthToastShown) return
        lifecycleScope.launch {
            delay(STARTUP_HEALTH_DELAY_MS)
            if (activity.isDestroyed || activity.isFinishing) return@launch

            val appContext = activity.applicationContext
            val issues = withContext(DispatcherProvider.telemetry) {
                buildList {
                    if (!musicManager.tienePermisoNotificaciones()) add("notificaciones off")
                    if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        add("GPS sin permiso")
                    }
                    HomeStartupMapWarningPolicy.resolve(MapDiagnostics.inspect(appContext))?.let(::add)
                    addTelemetryIssue(carManager.state.value)
                }
            }
            if (activity.isDestroyed || activity.isFinishing) return@launch

            if (issues.isNotEmpty()) {
                healthToastShown = true
                InAppAlertManager.showStartup(
                    "Revisar: ${issues.take(MAX_VISIBLE_ISSUES).joinToString(" · ")}",
                    priority = InAppAlertPriority.WARNING
                )
            }
        }
    }

    private fun MutableList<String>.addTelemetryIssue(state: CarTelemetryManager.CarState) {
        if (!state.torqueInstalled) {
            add("Torque no instalado")
            return
        }
        if (state.obdTimedOut && !state.everReceivedObd) {
            add("Torque sin datos")
        }
    }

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
