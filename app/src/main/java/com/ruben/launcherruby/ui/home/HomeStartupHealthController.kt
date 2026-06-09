package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.Manifest
import android.content.pm.PackageManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.music.MusicManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class HomeStartupHealthController(
    private val activity: AppCompatActivity,
    private val lifecycleScope: LifecycleCoroutineScope,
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
        if (state.obdTimedOut && !state.everReceivedObd) {
            add("Torque sin datos")
        }
    }

    private companion object {
        private const val STARTUP_HEALTH_DELAY_MS = 7_000L
        private const val MAX_VISIBLE_ISSUES = 3
    }
}