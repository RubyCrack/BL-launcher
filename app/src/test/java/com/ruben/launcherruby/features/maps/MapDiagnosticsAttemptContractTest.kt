package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDiagnosticsAttemptContractTest {

    @Test
    fun newAttemptClearsPriorEvidenceBeforeHomeRendersItsFirstStatus() {
        val diagnostics = File("src/main/java/com/ruben/launcherruby/features/maps/MapDiagnostics.kt")
            .readText()
        val activity = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt")
            .readText()
        val presentation = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt"
        ).readText()
        val startup = activity.substringAfter("private fun initializePendingMapIfSafe()")
            .substringBefore("private fun limpiarFondoArranqueTrasPrimerFrame()")
        val beginAttempt = diagnostics.substringAfter("fun beginMapAttempt()")
            .substringBefore("fun markMapReady()")
        val markReady = diagnostics.substringAfter("fun markMapReady()")
            .substringBefore("fun markMapLoaded()")
        val resetPresentation = presentation.substringAfter("fun onMapAttemptStarting()")
            .substringBefore("fun startMapInitialization(")

        assertTrue(startup.indexOf("MapDiagnostics.beginMapAttempt()") >= 0)
        assertTrue(
            startup.indexOf("MapDiagnostics.beginMapAttempt()") <
                startup.indexOf("val inflationSucceeded")
        )
        assertTrue(
            startup.indexOf("MapDiagnostics.beginMapAttempt()") <
                startup.indexOf("actualizarFallbackMapa()")
        )
        assertTrue(
            startup.indexOf("MapDiagnostics.beginMapAttempt()") <
                startup.indexOf("inicializarMapaPostLaunch(")
        )
        assertTrue(
            startup.indexOf("mapPresentationController.onMapAttemptStarting()") >
                startup.indexOf("MapDiagnostics.beginMapAttempt()")
        )
        assertTrue(beginAttempt.contains("runtimeEvidence = RuntimeEvidence()"))
        assertTrue(markReady.contains("runtimeEvidence = runtimeEvidence.copy("))
        assertTrue(resetPresentation.contains("latestMapState = null"))
    }
}
