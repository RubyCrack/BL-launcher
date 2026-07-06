package com.ruben.launcherruby.ui.settings.tweaks

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidTweaksGuidePolicyTest {

    @Test
    fun stepsFollowTheSafeGuidedOrder() {
        assertEquals(
            listOf(
                "enable",
                "animations",
                "wifi_scan",
                "running_services",
                "background_check",
                "protective_defaults"
            ),
            AndroidTweaksGuidePolicy.steps.map { it.id }
        )
    }

    @Test
    fun stepAtClampsIndexesToTheAvailableGuide() {
        assertEquals("enable", AndroidTweaksGuidePolicy.stepAt(-1).id)
        assertEquals("protective_defaults", AndroidTweaksGuidePolicy.stepAt(Int.MAX_VALUE).id)
    }

    @Test
    fun animationStatusRequiresAllThreeRecommendedScales() {
        assertEquals(
            "Detectado: 0.5x",
            AndroidTweaksGuidePolicy.animationScaleStatus(0.5f, 0.5f, 0.5f)
        )
        assertEquals(
            "Detectado: ventana 0.5x · transición 1x · animador 0.5x",
            AndroidTweaksGuidePolicy.animationScaleStatus(0.5f, 1f, 0.5f)
        )
    }

    @Test
    fun animationStatusHandlesUnreadableValues() {
        assertEquals(
            "No se puede comprobar",
            AndroidTweaksGuidePolicy.animationScaleStatus(null, 0.5f, 0.5f)
        )
    }
}
