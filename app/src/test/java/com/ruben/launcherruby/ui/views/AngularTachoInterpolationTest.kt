package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AngularTachoInterpolationTest {

    @Test
    fun rpmLerpFollowsEngineAccelerationSmoothly() {
        var currentRpm = 800f // ralentí
        val targetRpm = 3500f // acelerón
        val baseAlpha = 0.28f
        val dtMs = 16.66f // 60 fps
        val alpha = (baseAlpha * dtMs / 16f).coerceIn(0.08f, 0.65f)

        // 12 frames a 60 fps (~200ms)
        for (i in 0 until 12) {
            val diff = targetRpm - currentRpm
            currentRpm += diff * alpha
        }

        // Debe haber alcanzado > 96% de las RPM objetivo rápidamente sin sobrepasar
        assertTrue("RPM reached was $currentRpm", currentRpm > 3400f)
        assertTrue(currentRpm <= targetRpm)
    }

    @Test
    fun rpmSnapStopsAnimationCleanlyAtSteadyState() {
        var currentRpm = 2997f
        val targetRpm = 3000f
        val snapThreshold = 5f

        val diff = targetRpm - currentRpm
        val shouldSnap = diff <= snapThreshold

        assertTrue(shouldSnap)
    }
}
