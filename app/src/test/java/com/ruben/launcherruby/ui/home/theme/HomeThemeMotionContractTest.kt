package com.ruben.launcherruby.ui.home.theme

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThemeMotionContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt"
    ).readText()

    @Test
    fun activityDelegatesThemeAndMotionWithoutOwningTheirRules() {
        val normalized = activity.replace(Regex("\\s+"), " ")
        assertTrue(normalized.contains("HomeThemeMotionController("))
        assertTrue(normalized.contains("restaurarPreferenciaMovimiento = themeMotionController::applyMotionPreference"))
        val media = File("src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt").readText()
        assertTrue(activity.contains("mediaCoordinator.albumArtController.clearDynamicPalette()"))
        assertTrue(media.contains("updateAnimatedBackground = host.dashboardCoordinator.themeMotionController::updateAnimatedBackground"))
        assertTrue(media.contains("onApplyCanvasMode   = host.dashboardCoordinator.themeMotionController::applyCanvasMode"))
        assertFalse(activity.contains("private fun aplicarPreferenciaMovimiento()"))
        assertFalse(activity.contains("private fun actualizarAnimadorFondoMusical()"))
        assertFalse(activity.contains("private fun aplicarModoCanvasMusical()"))
        assertFalse(activity.contains("private fun aplicarTemaSeleccionadoManual("))
        listOf(
            "albumArtController::clearDynamicPalette",
            "albumArtController::reevaluateBackdropTransition",
            "phoneCardController::onMotionPolicyChanged",
            "albumGlowController::suppress",
            "radioWaveController::ocultar"
        ).forEach { eagerReference ->
            assertFalse("Eager lazy-controller reference: $eagerReference", activity.contains(eagerReference))
        }
    }
}
