package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDiagnosticsAttemptContractTest {

    @Test
    fun newAttemptClearsPriorEvidenceBeforeHomeRendersItsFirstStatus() {
        val diagnostics = File("src/main/java/com/ruben/launcherruby/features/maps/MapDiagnostics.kt")
            .readText()
        val activity = File("src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt")
            .readText()
        val presentation = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt"
        ).readText()
        val startup = activity.substringAfter("fun initializeIfSafe()")
            .substringBefore("private fun initializeMap(")
        val beginAttempt = diagnostics.substringAfter("fun beginMapAttempt()")
            .substringBefore("fun markMapReady()")
        val markReady = diagnostics.substringAfter("fun markMapReady()")
            .substringBefore("fun markMapLoaded()")
        val resetPresentation = presentation.substringAfter("fun onMapAttemptStarting()")
            .substringBefore("fun startMapInitialization(")

        assertTrue(startup.indexOf("MapDiagnostics.beginMapAttempt()") >= 0)
        assertTrue(
            startup.indexOf("MapDiagnostics.beginMapAttempt()") <
                startup.indexOf("inflateCardMap?.invoke()")
        )
        assertTrue(
            startup.indexOf("MapDiagnostics.beginMapAttempt()") <
                startup.indexOf("refreshFallback()")
        )
        assertTrue(
            startup.indexOf("MapDiagnostics.beginMapAttempt()") <
                startup.indexOf("initializeMap(")
        )
        assertTrue(
            startup.indexOf("onMapAttemptStarting()") >
                startup.indexOf("MapDiagnostics.beginMapAttempt()")
        )
        assertTrue(beginAttempt.contains("runtimeEvidence = RuntimeEvidence()"))
        assertTrue(markReady.contains("runtimeEvidence = runtimeEvidence.copy("))
        assertTrue(resetPresentation.contains("latestMapState = null"))
    }
}
