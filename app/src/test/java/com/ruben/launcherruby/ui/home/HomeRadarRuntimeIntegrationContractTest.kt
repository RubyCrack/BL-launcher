package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeSnapshot
import com.ruben.launcherruby.features.maps.radar.RadarSelection
import com.ruben.launcherruby.ui.home.map.HomeRadarRecordDeliveryGate
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRadarRuntimeIntegrationContractTest {
    private val home = File(
        "src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupTasks.kt"
    ).readText()

    private val telemetry = File(
        "src/main/java/com/ruben/launcherruby/ui/home/telemetry/HomeTelemetryCoordinator.kt"
    ).readText()

    @Test
    fun oneRuntimeIsCreatedByEssentialsOutsideMapInitialization() {
        assertEquals(1, Regex("""RadarRuntimeController\(""").findAll(telemetry).count())
        assertFalse(home.contains("RadarRuntimeController("))

        val essentials = home.substringAfter("private fun essentialRuntimeOperations")
            .substringBefore("private fun initializePendingMapIfSafe")
        val runtimeFactory = sourceMethod("fun ensureRadarRuntime")
        val mapInitialization = balancedBlock(File("src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt").readText(), "private fun initializeMap")

        assertTrue(essentials.contains("telemetryCoordinator.ensureRadarRuntime()"))
        assertTrue(runtimeFactory.contains("RadarRuntimeController("))
        assertFalse(mapInitialization.contains("RadarRuntimeController("))
    }

    @Test
    fun fusedRealAndPredictedLocationsReachRuntimeBeforeOptionalMapRendering() {
        val fusion = sourceProperty("private val mapFusionController:")
        assertEquals(2, Regex("forwardRadarLocation\\(loc, isPrediction = (true|false)\\)").findAll(fusion).count())

        val real = fusion.substringAfter("applyRealLocation = { loc ->")
            .substringBefore("applyPredictedLocation")
        val predicted = fusion.substringAfter("applyPredictedLocation = { loc ->")
        assertTrue(real.indexOf("forwardRadarLocation(loc, isPrediction = false)") < real.indexOf("output?.onRealLocation?.invoke(loc)"))
        assertTrue(predicted.indexOf("forwardRadarLocation(loc, isPrediction = true)") < predicted.indexOf("output?.onPredictedLocation?.invoke(loc)"))

        val forwarding = sourceMethod("private fun forwardRadarLocation")
        assertTrue(forwarding.contains("runtime?.onLocation("))
        assertTrue(forwarding.contains("output?.onRadarLocation?.invoke(location)"))
        assertFalse(forwarding.contains("mapManager ?: return"))
    }

    @Test
    fun runtimeSnapshotsReachHeadlessSafetyStateBeforeOptionalMapOverlay() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                TELEMETRY,
                "private final void onRadarRuntimeStateChanged(" +
                    "com.ruben.launcherruby.features.maps.radar.RadarRuntimeSnapshot);"
            ),
            JavapBytecode.invocation("MapSafetyState.updateRadar"),
            JavapBytecode.invocation("Output.getOnRadarRecordsUpdated:"),
            JavapBytecode.invocation("Function1.invoke:")
        )
    }

    @Test
    fun selectionSnapshotsDoNotRedeliverRecordsButNewDatasetsAndLateMapsDo() {
        val gate = HomeRadarRecordDeliveryGate()
        val initialRecords = listOf(
            RadarRecord(1L, 40.4168, -3.7038, "Radar 50")
        )
        val initial = RadarRuntimeSnapshot(records = initialRecords)

        assertNull(gate.onSnapshot(initial))
        assertSame(initialRecords, gate.onMapAttached(initial))

        val selected = initial.copy(
            selection = RadarSelection(initialRecords.single(), 250f, ahead = true),
            updatedAtElapsedMs = 1L,
        )
        assertNull(gate.onSnapshot(selected))
        assertNull(gate.onSnapshot(selected.copy(updatedAtElapsedMs = 2L)))

        val replacementRecords = listOf(
            RadarRecord(2L, 40.4178, -3.7048, "Radar 80")
        )
        val replacement = selected.copy(records = replacementRecords)
        assertSame(replacementRecords, gate.onSnapshot(replacement))
        assertNull(gate.onSnapshot(replacement.copy(updatedAtElapsedMs = 3L)))

        assertSame(replacementRecords, gate.onMapAttached(replacement))
    }

    @Test
    fun settingsOffOnReplaysLoadedDatasetWithoutAQueryOrRuntimeRecreation() {
        val gate = HomeRadarRecordDeliveryGate()
        val loadedRecords = listOf(
            RadarRecord(7L, 40.4168, -3.7038, "Radar cargado")
        )
        val loadedSnapshot = RadarRuntimeSnapshot(records = loadedRecords)

        assertSame(loadedRecords, gate.onMapAttached(loadedSnapshot))

        // Settings RADAR_OFF clears MapManager directly; RADAR_ON does not publish a
        // new runtime snapshot. Home must replay this exact retained publication.
        val sameRuntimeAfterSettings = loadedSnapshot.copy(updatedAtElapsedMs = 10L)
        assertNull(gate.onSnapshot(sameRuntimeAfterSettings))
        assertSame(loadedRecords, gate.replayCurrent(sameRuntimeAfterSettings))
        assertNull(gate.onSnapshot(sameRuntimeAfterSettings.copy(updatedAtElapsedMs = 11L)))

        val preferenceRefresh = sourceMethod("fun applyRadarPreference")
        assertTrue(preferenceRefresh.contains("runtime.state.value"))
        assertTrue(preferenceRefresh.contains("radarRecordDeliveryGate.replayCurrent("))
        assertFalse(preferenceRefresh.contains("ensureRadarRuntime("))
        assertFalse(preferenceRefresh.contains("onLocation("))
        assertFalse(preferenceRefresh.contains("RadarRepository("))
    }

    @Test
    fun profileRefreshReappliesRadarPreferenceToTheExistingRuntime() {
        JavapBytecode.assertInOrder(
            JavapBytecode.methodNamed(JavapBytecode.HOME_STARTUP, "refreshFunctionalState"),
            JavapBytecode.invocation("refreshPreferenceSnapshot:"),
            JavapBytecode.invocation("HomeDashboardCoordinator.applyFunctionalHomeState")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.methodNamed(JavapBytecode.HOME_STARTUP, "refreshPreferenceSnapshot"),
            JavapBytecode.invocation("HomePrefsCache.refresh:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.methodNamed(JavapBytecode.HOME_DASHBOARD, "applyFunctionalHomeState"),
            JavapBytecode.invocation("Output.getOnTelemetryPreferencesChanged:"),
            JavapBytecode.invocation("Function0.invoke:")
        )
        val callback = JavapBytecode.methodContainingInvocation(JavapBytecode.HOME_ACTIVITY,
            "attachDashboard\$lambda", JavapBytecode.invocation("HomeTelemetryCoordinator.applyRadarPreference:"))
        JavapBytecode.assertInOrder(callback, JavapBytecode.invocation("HomeTelemetryCoordinator.setWatchdogEnabled:"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.applyRadarPreference:"))
        JavapBytecode.assertInOrder(
            JavapBytecode.method(TELEMETRY, "public final void applyRadarPreference();"),
            JavapBytecode.invocation("ProfilePrefsManager.getBoolean:"),
            JavapBytecode.invocation("RadarRuntimeController.setEnabled:")
        )
    }

    @Test
    fun gpsExpiryHidesRadarUntilTheNextForwardedPosition() {
        assertTrue(telemetry.contains("onFixExpired = ::expireGpsPosition"))
        assertTrue(sourceMethod("private fun expireGpsPosition").contains("expireRadarPosition()"))
        val forwarding = sourceMethod("private fun forwardRadarLocation")
        val freshness = forwarding.indexOf("MapSafetyState.setRadarPositionFresh(true)")
        val selection = forwarding.indexOf("runtime?.onLocation(")
        assertTrue(freshness >= 0)
        assertTrue("The next position must be marked fresh before radar selection", freshness < selection)
        assertTrue(forwarding.contains("val recoveredGps = !isPrediction && !MapSafetyState.state.value.radarPositionFresh"))
        val recovery = forwarding.indexOf("if (recoveredGps && runtime != null)")
        assertTrue("Recovery must replay the selection after the runtime accepts the position", recovery > selection)
        assertTrue(forwarding.substring(recovery).contains("MapSafetyState.updateRadar(snapshot.selection, snapshot.status)"))
    }

    @Test
    fun destroyReleasesRuntimeBeforeActivityLifecycleEnds() {
        JavapBytecode.assertInOrder(
            JavapBytecode.homePresentationMethod("protected void onDestroy();"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.releaseRadar:"),
            JavapBytecode.invocation("AppCompatActivity.onDestroy:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.cleanupMethod(TELEMETRY, "public final void releaseRadar();"),
            JavapBytecode.invocation("Job\$DefaultImpls.cancel\$default:"),
            JavapBytecode.invocation("RadarRuntimeController.release:"),
            JavapBytecode.invocation("onRadarRuntimeStateChanged:")
        )
    }

    @Test
    fun safetyStatePublishesOnlyVisibleRadarStatusAndFreshness() {
        val safety = File(
            "src/main/java/com/ruben/launcherruby/features/maps/MapSafetyState.kt"
        ).readText()

        assertFalse(safety.contains("val radarRecords:"))
        assertFalse(safety.contains("val radarSelection:"))
        assertTrue(safety.contains("val radarStatus: RadarRuntimeStatus"))
        assertTrue(safety.contains("val radarPositionFresh: Boolean"))
        assertFalse(safety.contains("radarRecords = records"))
        assertTrue(safety.contains("selection.takeIf { previous.radarPositionFresh }"))
        assertFalse(safety.contains("radarSelection = visibleSelection"))
        assertTrue(safety.contains("radarStatus = status"))
    }

    @Test
    fun existingRuntimeDoesNotReplayRadarTwiceDuringResumeEssentials() {
        val runtimeFactory = sourceMethod("fun ensureRadarRuntime")

        assertTrue(runtimeFactory.contains("if (radarRuntimeController != null) return"))
        assertEquals(1, Regex("applyRadarPreference\\(\\)").findAll(runtimeFactory).count())
        assertTrue(runtimeFactory.indexOf("RadarRuntimeController(") < runtimeFactory.indexOf("applyRadarPreference()"))
    }

    private fun sourceMethod(signature: String): String = balancedBlock(telemetry, signature)

    private fun sourceProperty(signature: String): String = balancedBlock(telemetry, signature)

    private fun balancedBlock(source: String, signature: String): String {
        val start = source.indexOf(signature)
        require(start >= 0) { "Missing source block $signature" }
        val openingBrace = source.indexOf('{', start)
        require(openingBrace >= 0) { "Missing opening brace for $signature" }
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
        error("Unbalanced source block $signature")
    }

    private companion object {
        const val TELEMETRY = "com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator"
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}
