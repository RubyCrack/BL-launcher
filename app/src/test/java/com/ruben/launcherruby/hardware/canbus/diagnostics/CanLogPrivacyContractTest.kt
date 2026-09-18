package com.ruben.launcherruby.hardware.canbus.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CanLogPrivacyContractTest {
    private fun source(path: String) = File("src/main/java/com/ruben/launcherruby/$path").readText()

    @Test
    fun gpsAndIcarLogsExcludeSensitivePayloads() {
        val camera = source("features/maps/MapCameraController.kt")
        val icar = source("hardware/canbus/client/JancarCarServiceClient.kt")
        val snapshot = source("core/diagnostics/LauncherDiagnostics.kt")
        assertTrue(camera.contains("\"GPS_SAMPLE speedKmh="))
        assertFalse(camera.contains("\"GPS_SAMPLE lat="))
        assertTrue(icar.contains("vinPresent=${'$'}{state.vin.isNotBlank()}"))
        assertFalse(icar.contains("vin=${'$'}{"))
        assertFalse(icar.contains("ICAR_PUSH_LIGHT"))
        assertTrue(snapshot.contains("vinPresent=${'$'}{snapshot.jancarCar.vin.isNotBlank()}"))
        assertFalse(snapshot.contains("vin=${'$'}{"))
    }

    @Test
    fun sessionAndMcuContractsPreserveStructuredDiagnostics() {
        val logger = source("hardware/canbus/diagnostics/CanBusDiagnosticLogger.kt")
        val mcu = source("utils/JancarMcuEventMonitor.kt")
        assertTrue(logger.contains("SESSION_CONFIG schema=2"))
        assertTrue(logger.contains("SESSION_STOP_REASON value="))
        assertTrue(logger.contains("canAgeMs="))
        assertTrue(logger.contains("icarAgeMs="))
        assertFalse(mcu.contains("CanBusDiagnosticLogger.log(logLine)"))
        assertTrue(mcu.contains("logStructuredMcuEvent(action, intent)"))
        assertTrue(mcu.contains("logAutochipsCanIfPresent(action, intent)"))
    }

    @Test
    fun radarCoordinatesAndStopReasonsUseTheNarrowContracts() {
        val manager = source("features/maps/MapManager.kt")
        val radar = source("features/maps/radar/MapRadarCoordinator.kt")
        assertTrue(manager.contains("String.format(Locale.US, \"%.3f\", value)"))
        assertTrue(radar.contains("String.format(Locale.US, \"%.3f\", value)"))
        assertTrue(source("ui/activities/SettingsActivity.kt").contains("reason = \"user_stop\""))
        assertTrue(source("ui/activities/HomeActivity.kt").contains("reason = \"performance_handoff\""))
        assertTrue(source("ui/settings/SettingsCanLogController.kt").contains("reason = \"fps_handoff\""))
    }
}
