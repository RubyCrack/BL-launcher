package com.ruben.launcherruby.ui.home

import android.Manifest
import android.content.pm.PackageManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.utils.AlertUtils
import com.ruben.launcherruby.utils.CarTelemetryManager
import com.ruben.launcherruby.utils.MapDiagnostics
import com.ruben.launcherruby.utils.MusicManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class HomeStartupHealthController(
    private val activity: AppCompatActivity,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val musicManager: MusicManager,
    private val carManager: CarTelemetryManager
) {

    fun scheduleCheck() {
        if (healthToastShown) return
        lifecycleScope.launch {
            delay(STARTUP_HEALTH_DELAY_MS)
            if (activity.isDestroyed || activity.isFinishing) return@launch

            val issues = buildList {
                if (!musicManager.tienePermisoNotificaciones()) add("notificaciones off")
                if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    add("GPS sin permiso")
                }
                if (!MapDiagnostics.inspect(activity).usable) add("Maps ${MapDiagnostics.compactStatus(activity)}")
                addTelemetryIssue(carManager.state.value)
            }

            if (issues.isNotEmpty()) {
                healthToastShown = true
                AlertUtils.show(activity, "Revisar: ${issues.take(MAX_VISIBLE_ISSUES).joinToString(" · ")}")
            }
        }
    }

    private fun MutableList<String>.addTelemetryIssue(state: CarTelemetryManager.CarState) {
        if (!state.torqueInstalled) {
            add("Torque no instalado")
            return
        }
        if (state.obdTimedOut && state.lastObdEventMs == 0L) {
            add("Torque sin datos")
        }
    }

    private companion object {
        private const val STARTUP_HEALTH_DELAY_MS = 7_000L
        private const val MAX_VISIBLE_ISSUES = 3
        private var healthToastShown = false
    }
}
