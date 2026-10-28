package com.ruben.launcherruby.core.diagnostics

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapDiagnostics
import org.junit.Assert.*
import org.junit.Test

class LauncherDiagnosticsObdTest {
    @Test fun disabledObdSuppressesOnlyTorqueInstallationAlert() {
        fun alerts(enabled: Boolean, source: String = "torque") = LauncherDiagnostics.buildAlerts(
            maps = MapDiagnostics.State(environment = null, lastMapReadyAgeMs = null, lastError = null),
            permissions = listOf("GPS" to false), apps = emptyList(),
            ownPackage = "com.ruben.launcherruby", torqueInstalled = false,
            notificationListenerEnabled = true, health = LauncherEventBus.HealthState(), obdEnabled = enabled, telemetrySource = source)
        assertFalse(alerts(false).contains("Torque Pro no instalado"))
        assertTrue(alerts(false).contains("Permiso pendiente: GPS"))
        assertTrue(alerts(true).contains("Torque Pro no instalado"))
        for (source in listOf("auto", "autoai", "icar", "native", "unknown")) {
            assertFalse(source, alerts(true, source).contains("Torque Pro no instalado"))
            assertTrue(source, alerts(true, source).contains("Permiso pendiente: GPS"))
        }
    }
}
