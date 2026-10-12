package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHealthIntegrationContractTest {
    private val healthControllerSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt"
    ).readText()
    private val systemSectionSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt"
    ).readText()
    private val actionsControllerSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt"
    ).readText()
    private val canLogControllerSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsCanLogController.kt"
    ).readText()

    @Test
    fun healthCoordinatorKeepsItsPublicApiAndCollectsOneSnapshotPerBind() {
        assertTrue(
            "SettingsHealthStatusController must remain public for its public health API",
            Regex("(?m)^class SettingsHealthStatusController(?:\\s+internal\\s+constructor)?\\(")
                .containsMatchIn(healthControllerSource)
        )

        val bind = block(healthControllerSource, "fun bind")
        assertEquals(1, "LauncherDiagnostics.collect(".countIn(bind))
        assertTrue(healthControllerSource.contains("suspend fun bind("))
        assertTrue(block(bind, "withContext(DispatcherProvider.io)").contains("LauncherDiagnostics.collect("))
        listOf(
            "fun bind(",
            "fun showOnlySection(",
            "fun startLiveUpdates("
        ).forEach { api -> assertTrue(healthControllerSource.contains(api)) }
    }

    @Test
    fun bindDelegatesHealthFormattingAndActionsWhileAssigningEveryHealthRow() {
        val bind = block(healthControllerSource, "fun bind")

        listOf(
            "binding.rowProfileValue.setTextIfChanged(",
            "binding.rowAppValue.setTextIfChanged(",
            "binding.rowStartupValue.setTextIfChanged(SettingsHealthFormatter.startup(",
            "binding.rowSystemValue.setTextIfChanged(",
            "binding.rowStorageValue.setTextIfChanged(",
            "binding.rowPermissionsValue.setTextIfChanged(",
            "binding.rowAlertsValue.setTextIfChanged(",
            "binding.rowTelemetryValue.setTextIfChanged(SettingsHealthFormatter.withTelemetryAge(",
            "binding.rowMapsValue.setTextIfChanged(MapDiagnostics.compactStatus(diagnostics.maps))",
            "binding.rowTorqueValue.setTextIfChanged(SettingsHealthFormatter.withTelemetryAge(",
            "binding.rowMcuValue.setTextIfChanged(SettingsHealthFormatter.mcu(",
            "binding.rowVehicleSourcesValue.setTextIfChanged(SettingsHealthFormatter.vehicleSources(",
            "binding.rowAutoAiCanValue.setTextIfChanged(SettingsHealthFormatter.nativeCan(",
            "binding.rowJancarIcarValue.setTextIfChanged(SettingsHealthFormatter.icar(",
            "binding.rowThermalValue.setTextIfChanged(SettingsHealthFormatter.thermal(",
            "binding.rowGpsValue.setTextIfChanged(resolveGpsState(",
            "binding.rowWeatherValue.setTextIfChanged(resolveWeatherState(",
            "binding.rowBluetoothValue.setTextIfChanged(resolveBluetoothState()",
            "binding.rowAppsValue.setTextIfChanged(SettingsHealthFormatter.apps("
        ).forEach { assignment -> assertTrue(assignment, bind.contains(assignment)) }

        listOf(
            "actionsController.torqueState(health)",
            "actionsController.bindTelemetrySource(binding)",
            "actionsController.bindTorque(binding.btnOpenTorque)",
            "actionsController.bindMap(binding.btnTestMap)",
            "actionsController.bindAlerts(binding.btnShowDiagnosticAlerts, diagnostics)",
            "actionsController.bindRadioMode(binding)"
        ).forEach { delegation -> assertTrue(bind.contains(delegation)) }

        listOf(
            "binding.rowTelemetrySourceValue.text = current.uppercase()",
            "binding.rowRadioModeValue.text = if (active) \"ON\" else \"OFF\""
        ).forEach { assignment -> assertTrue(actionsControllerSource.contains(assignment)) }
        listOf(
            "tabBinding.rowCanLogValue.text = when",
            "tabBinding.rowCanLogDestination.text ="
        ).forEach { assignment -> assertTrue(canLogControllerSource.contains(assignment)) }

        assertFalse(bind.contains("startActivity"))
        assertFalse(bind.contains("profilePrefs.put"))
    }

    @Test
    fun diagnosticsResourceMonitorRendersFiveRowsOffMainAndStopsWithLifecycle() {
        val render = block(healthControllerSource, "private fun renderResources")
        listOf(
            "binding.rowSystemMemoryValue.setTextIfChanged(text.systemRam)",
            "binding.rowLauncherMemoryValue.setTextIfChanged(text.launcherMemory)",
            "binding.rowLauncherCpuValue.setTextIfChanged(text.launcherCpu)",
            "binding.rowExternalAppsValue.setTextIfChanged(text.externalApps)",
            "binding.rowRenderLoadValue.setTextIfChanged(text.renderLoad)"
        ).forEach { assignment -> assertTrue(render.contains(assignment)) }

        val updates = block(healthControllerSource, "private fun resourceSnapshots")
        assertTrue(updates.contains("val resourceSampler = SettingsResourceSampler(activity)"))
        assertTrue(updates.contains("withContext(Dispatchers.Default)"))
        assertTrue(updates.contains("delay(RESOURCE_SAMPLE_PERIOD_MS)"))
        assertTrue(updates.contains("PerfProbe.startSettingsResourceMonitoring("))
        assertTrue(updates.contains("finally"))
        assertTrue(updates.contains("PerfProbe.stopSettingsResourceMonitoring(monitorSession)"))
        assertTrue(healthControllerSource.contains("private const val RESOURCE_SAMPLE_PERIOD_MS = 2000L"))

        val liveUpdates = block(healthControllerSource, "fun startLiveUpdates")
        assertTrue(liveUpdates.contains("if (monitorResources)"))
        assertTrue(liveUpdates.contains("resourceSnapshots()"))
        assertTrue(liveUpdates.contains(".flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)"))
        assertTrue(liveUpdates.contains(".collect { snapshot -> renderResources(binding, snapshot) }"))
    }

    @Test
    fun liveUpdatesKeepSampledStartedHealthAndStartedCanLogFlows() {
        val liveUpdates = block(healthControllerSource, "fun startLiveUpdates")
        val healthFlow = liveUpdates.substring(
            liveUpdates.indexOf("LauncherEventBus.health"),
            liveUpdates.indexOf("CanBusDiagnosticLogger.state")
        )
        val canLogFlow = liveUpdates.substring(liveUpdates.indexOf("CanBusDiagnosticLogger.state"))

        assertTrue(healthFlow.contains(".sample(HEALTH_BIND_THROTTLE_MS)"))
        assertTrue(liveUpdates.contains("activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED)"))
        assertTrue(liveUpdates.contains("bind(binding, LauncherEventBus.health.value, page)"))
        assertTrue(healthFlow.contains(".collect { health -> bind(binding, health, page) }"))
        assertTrue(canLogFlow.contains(".flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)"))
        assertTrue(canLogFlow.contains(".collectLatest { state -> onCanLogState(state) }"))
        assertTrue(healthControllerSource.contains("private const val HEALTH_BIND_THROTTLE_MS = 1000L"))
    }

    @Test
    fun systemSectionKeepsInitialBindFilteringConditionalCanLogAndTheLiveUpdateJob() {
        val page = block(systemSectionSource, "private fun showAdvancedPage")
        val initialBind = page.indexOf("healthController.bind(binding, LauncherEventBus.health.value, page)")
        val conditionalCanLog = page.indexOf("canLogController.bind(binding)")
        val filter = page.indexOf("healthController.showOnlySection(view, binding, page)")
        val liveJob = page.indexOf("healthController.startLiveUpdates(")

        assertEquals(-1, initialBind)
        assertTrue(conditionalCanLog >= 0)
        assertTrue(filter > conditionalCanLog)
        assertTrue(liveJob > filter)
        assertTrue(page.contains("page == SettingsHealthStatusController.AdvancedPage.LOGS"))
        assertTrue(page.contains("page == SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS"))
        assertTrue(page.contains("canLogController.updateCanLogState(binding, state)"))
        assertTrue(
            page.contains(
                "monitorResources = page == SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS"
            )
        )
        assertTrue(
            Regex(
                "healthController\\.startLiveUpdates\\([\\s\\S]*?\\) \\{ state ->[\\s\\S]*?" +
                    "\\n\\s*}\\n\\s*},\\n\\s*init = \\{ }"
            ).containsMatchIn(page)
        )
    }

    @Test
    fun pageFilteringKeepsThePageSpecificTitle() {
        val pageFilter = block(healthControllerSource, "fun showOnlySection")

        listOf(
            "AdvancedPage.STATUS -> \"Estado del sistema\"",
            "AdvancedPage.TELEMETRY -> \"Telemetría y vehículo\"",
            "AdvancedPage.LOGS -> \"Registros\"",
            "AdvancedPage.DIAGNOSTICS -> \"Diagnóstico\""
        ).forEach { titleMapping -> assertTrue(pageFilter.contains(titleMapping)) }
    }

    private fun block(source: String, marker: String): String {
        val start = source.indexOf(marker)
        require(start >= 0) { "Missing $marker" }
        val openingBrace = source.indexOf('{', start)
        var depth = 0
        for (index in openingBrace until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(start, index + 1)
                }
            }
        }
        error("Unclosed $marker")
    }

    private fun String.countIn(source: String): Int =
        Regex(Regex.escape(this)).findAll(source).count()
}
