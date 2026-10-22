package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SettingsHealthIntegrationContractTest {
    private val health = File("src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt").readText()
    private val section = File("src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt").readText()
    private val logs = File("src/main/java/com/ruben/launcherruby/ui/settings/SettingsCanLogController.kt").readText()
    private fun body(source: String, name: String) = KotlinSourceContract.methodBody(source, name)

    @Test fun telemetryReadsOnlyExistingVehicleStates() {
        val render = body(health, "renderTelemetry")
        listOf("JancarCanBusClient.state.value", "JancarCarServiceClient.state.value", "JancarMcuEventMonitor.state.value")
            .forEach { assertTrue(it, render.contains(it)) }
        listOf("LauncherDiagnostics", "PackageManager", "resourceSnapshots", "bindTelemetrySource", "bindTorque")
            .forEach { assertFalse(it, render.contains(it)) }
        for (name in listOf("renderStatus", "renderDiagnostics")) {
            val renderFull = body(health, name)
            assertTrue(renderFull.contains("withContext(DispatcherProvider.io)"))
            assertEquals(1, Regex("collectDiagnostics\\(health\\)").findAll(renderFull).count())
        }
    }

    @Test fun pagesHaveTheirOwnBindingAndCancelableObserver() {
        for (page in listOf("Status", "Telemetry", "Logs", "Diagnostics")) {
            val show = body(section, "show$page")
            assertTrue(show.contains("TabAdvanced${page}Binding.bind"))
            assertTrue(show.contains("onShow ="))
            assertTrue(show.contains("init ="))
        }
        for (legacy in listOf("showOnlySection", "AdvancedPage", "TabGeneralHealthBinding", "invalidateStaticCache")) {
            assertFalse(legacy, section.contains(legacy))
        }
        assertFalse(body(section, "showDiagnostics").contains("canLogController.observe("))
        assertFalse(body(section, "showLogs").contains("healthController"))
    }

    @Test fun observersKeepInitialRenderSamplingAndStartedLifecycle() {
        val collect = body(health, "collectHealth")
        assertTrue(collect.contains("render(LauncherEventBus.health.value)"))
        assertTrue(collect.contains("sample(HEALTH_BIND_THROTTLE_MS)"))
        for (name in listOf("observeStatus", "observeTelemetry", "observeDiagnostics")) {
            assertTrue(body(health, name).contains("repeatOnLifecycle(Lifecycle.State.STARTED)"))
        }
        for (name in listOf("observeStatus", "observeDiagnostics")) {
            assertTrue(body(health, name).contains("LauncherDiagnostics.invalidateStaticCache()"))
        }
        assertFalse(body(health, "observeTelemetry").contains("LauncherDiagnostics"))
        assertFalse(body(health, "observeTelemetry").contains("resourceSnapshots"))
        assertFalse(body(health, "observeStatus").contains("resourceSnapshots"))
    }

    @Test fun onlyDiagnosticsOwnsResourceMonitoringAndAlwaysStopsIt() {
        assertTrue(body(health, "observeDiagnostics").contains("resourceSnapshots()"))
        val sample = body(health, "resourceSnapshots")
        assertTrue(sample.contains("withContext(Dispatchers.Default)"))
        assertTrue(sample.contains("finally"))
        assertTrue(sample.contains("PerfProbe.stopSettingsResourceMonitoring(monitorSession)"))
        val render = body(health, "renderResources")
        listOf("rowSystemMemoryValue", "rowLauncherMemoryValue", "rowLauncherCpuValue", "rowExternalAppsValue", "rowRenderLoadValue")
            .forEach { assertTrue(render.contains("binding.$it.setTextIfChanged")) }
    }

    @Test fun logsObserveAllRecordingTransitionsWithoutHealthSampling() {
        val observer = body(logs, "observe")
        listOf("CanBusDiagnosticLogger.state", "CombinedDiagnosticRecording.state", "PerfProbe.exportState",
            "FrameMetricsLogger.exportState", "DiagnosticRecordingTransitions.state")
            .forEach { assertTrue(it, observer.contains(it)) }
        assertTrue(observer.contains("repeatOnLifecycle(Lifecycle.State.STARTED)"))
        assertFalse(observer.contains("LauncherDiagnostics"))
        assertFalse(observer.contains("LauncherEventBus.health"))
        assertFalse(body(logs, "bindDiagnostics").contains("refreshExportDestination"))
    }
}
