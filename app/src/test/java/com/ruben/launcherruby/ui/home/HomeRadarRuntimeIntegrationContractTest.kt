package com.ruben.launcherruby.ui.home

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRadarRuntimeIntegrationContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun oneRuntimeIsCreatedByEssentialsOutsideMapInitialization() {
        assertEquals(1, Regex("""RadarRuntimeController\(""").findAll(source).count())

        val essentials = source.substringAfter("private fun essentialRuntimeOperations")
            .substringBefore("private fun ensureRadarRuntime")
        val runtimeFactory = sourceMethod("private fun ensureRadarRuntime")
        val mapInitialization = sourceMethod("private fun inicializarMapaPostLaunch")

        assertTrue(essentials.contains("ensureRadarRuntime()"))
        assertTrue(runtimeFactory.contains("RadarRuntimeController("))
        assertFalse(mapInitialization.contains("RadarRuntimeController("))
    }

    @Test
    fun fusedRealAndPredictedLocationsReachRuntimeBeforeOptionalMapRendering() {
        val fusion = sourceProperty("private val mapFusionController by lazy")
        assertEquals(2, Regex("forwardRadarLocation\\(loc\\)").findAll(fusion).count())

        val real = fusion.substringAfter("applyRealLocation = { loc ->")
            .substringBefore("applyPredictedLocation")
        val predicted = fusion.substringAfter("applyPredictedLocation = { loc ->")
        assertTrue(real.indexOf("forwardRadarLocation(loc)") < real.indexOf("mapManager?.actualizarPosicion(loc)"))
        assertTrue(predicted.indexOf("forwardRadarLocation(loc)") < predicted.indexOf("mapManager?.actualizarPosicion(loc)"))

        val forwarding = sourceMethod("private fun forwardRadarLocation")
        assertTrue(forwarding.contains("radarRuntimeController?.onLocation("))
        assertTrue(forwarding.contains("mapManager?.animateNearbyRadar(location)"))
        assertFalse(forwarding.contains("mapManager ?: return"))
    }

    @Test
    fun runtimeSnapshotsReachHeadlessSafetyStateBeforeOptionalMapOverlay() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                HOME,
                "private final void onRadarRuntimeStateChanged(" +
                    "com.ruben.launcherruby.features.maps.radar.RadarRuntimeSnapshot);"
            ),
            JavapBytecode.invocation("MapSafetyState.updateRadar"),
            JavapBytecode.invocation("MapManager.updateRadarRecords:")
        )
    }

    @Test
    fun profileRefreshReappliesRadarPreferenceToTheExistingRuntime() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(HOME, "private final void refreshFunctionalHomeState();"),
            JavapBytecode.invocation("HomePrefsCache.refresh:"),
            JavapBytecode.invocation("applyRadarPreference:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.method(HOME, "private final void applyRadarPreference();"),
            JavapBytecode.invocation("ProfilePrefsManager.getBoolean:"),
            JavapBytecode.invocation("RadarRuntimeController.setEnabled:")
        )
    }

    @Test
    fun destroyReleasesRuntimeBeforeActivityLifecycleEnds() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(HOME, "protected void onDestroy();"),
            JavapBytecode.invocation("RadarRuntimeController.release:"),
            JavapBytecode.invocation("AppCompatActivity.onDestroy:")
        )
    }

    @Test
    fun safetyStateRetainsRuntimeRecordsSelectionAndStatus() {
        val safety = File(
            "src/main/java/com/ruben/launcherruby/features/maps/MapSafetyState.kt"
        ).readText()

        assertTrue(safety.contains("val radarRecords: List<RadarRecord>"))
        assertTrue(safety.contains("val radarSelection: RadarSelection?"))
        assertTrue(safety.contains("val radarStatus: RadarRuntimeStatus"))
        assertTrue(safety.contains("radarRecords = records.toList()"))
        assertTrue(safety.contains("radarSelection = selection"))
        assertTrue(safety.contains("radarStatus = status"))
    }

    private fun sourceMethod(signature: String): String = balancedBlock(signature)

    private fun sourceProperty(signature: String): String = balancedBlock(signature)

    private fun balancedBlock(signature: String): String {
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
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}
