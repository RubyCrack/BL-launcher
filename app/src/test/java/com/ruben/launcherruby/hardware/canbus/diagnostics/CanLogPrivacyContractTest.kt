package com.ruben.launcherruby.hardware.canbus.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CanLogPrivacyContractTest {
    private fun source(path: String) = File("src/main/java/com/ruben/launcherruby/$path").readText()

    @Test
    fun gpsAndIcarLogsExcludeSensitivePayloads() {
        val gpsSampler = source("hardware/canbus/diagnostics/DiagnosticGpsSampler.kt")
        val camera = source("features/maps/MapCameraController.kt")
        val icar = source("hardware/canbus/client/JancarCarServiceClient.kt")
        val snapshot = source("core/diagnostics/LauncherDiagnostics.kt")
        assertTrue(gpsSampler.contains("\"GPS_SAMPLE speedKmh="))
        assertFalse(gpsSampler.contains("location.latitude"))
        assertFalse(gpsSampler.contains("location.longitude"))
        assertFalse(camera.contains("\"GPS_SAMPLE speedKmh="))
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
        assertTrue(logger.contains("SESSION_CONFIG schema=3"))
        assertTrue(logger.contains("SESSION_STOP_REASON value="))
        assertTrue(logger.contains("canAgeMs="))
        assertTrue(logger.contains("icarAgeMs="))
        assertFalse(mcu.contains("CanBusDiagnosticLogger.log(logLine)"))
        assertTrue(mcu.contains("logStructuredMcuEvent(action, intent)"))
        assertTrue(mcu.contains("logAutochipsCanIfPresent(action, intent)"))
    }

    @Test
    fun radarDiagnosticsAndStopReasonsUseTheNarrowContracts() {
        val runtime = source("features/maps/radar/RadarRuntimeController.kt")
        val gate = source("features/maps/radar/RadarRuntimeDiagnosticGate.kt")
        val state = source("features/maps/radar/RadarRuntimeState.kt")
        val repository = source("features/maps/data/RadarRepository.kt")
        val home = source("ui/home/dashboard/HomeDashboardCoordinator.kt")
        val telemetry = source("ui/home/telemetry/HomeTelemetryCoordinator.kt")
        assertTrue(home.contains("telemetryCoordinator.ensureRadarRuntime()"))
        assertTrue(state.contains("val lastErrorCode: String? = null"))
        assertTrue(runtime.contains("RadarRuntimeEvent.NetworkFailed("))
        assertFalse(runtime.contains("CanBusDiagnosticLogger"))
        assertTrue(telemetry.contains("isActive = { CanBusDiagnosticLogger.isAcceptingEvents }"))
        assertTrue(telemetry.contains("sessionToken = { CanBusDiagnosticLogger.activeSessionToken }"))
        assertTrue(telemetry.contains("emit = CanBusDiagnosticLogger::log"))
        assertTrue(gate.contains("RADAR_RUNTIME status="))
        assertFalse(gate.contains("latitude"))
        assertFalse(gate.contains("longitude"))
        assertFalse(gate.contains("title"))
        assertFalse(gate.contains("bearing"))
        assertFalse(gate.contains("distance"))
        assertTrue(repository.contains("onError(\"network_${'$'}{e.javaClass.simpleName}\")"))
        assertTrue(repository.contains("onError(\"http_${'$'}{resp.code}\")"))
        assertTrue(source("core/diagnostics/recording/DiagnosticRecordingTransitions.kt").contains("reason = \"user_stop\""))
        assertTrue(source("core/diagnostics/recording/DiagnosticRecordingTransitions.kt").contains("reason = \"performance_handoff\""))
        assertTrue(source("core/diagnostics/recording/DiagnosticRecordingTransitions.kt").contains("reason = \"fps_handoff\""))
    }
}
