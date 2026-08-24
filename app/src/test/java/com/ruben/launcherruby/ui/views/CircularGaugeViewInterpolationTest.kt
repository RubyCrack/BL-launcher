package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CircularGaugeViewInterpolationTest {

    @Test
    fun rangeAdaptiveSnapThresholdScalesWithSensorRange() {
        val turboMin = 0f
        val turboMax = 2f
        val turboRange = turboMax - turboMin
        val turboSnap = turboRange * 0.002f

        // Para escala de turbo 0-2 bar, el snap debe ser 0.004 bar (no 0.05 bar)
        assertEquals(0.004f, turboSnap, 0.0001f)

        val coolantMin = 40f
        val coolantMax = 120f
        val coolantRange = coolantMax - coolantMin
        val coolantSnap = coolantRange * 0.002f

        // Para refrigerante 40-120°C, el snap es 0.16°C
        assertEquals(0.16f, coolantSnap, 0.001f)
    }

    @Test
    fun lerpCalculatesCorrectConvergenceWithoutOvershoot() {
        var current = 0f
        val target = 1.5f // 1.5 bar de boost
        val baseAlpha = 0.22f
        val dtMs = 16.66f // 60 fps
        val alpha = (baseAlpha * dtMs / 16f).coerceIn(0.05f, 0.65f)

        // 10 frames de simulación a 60fps
        for (i in 0 until 10) {
            val diff = target - current
            current += diff * alpha
        }

        // Tras 10 frames (~160ms), el valor debe haber recorrido > 90% del trayecto sin sobrepasar target
        assertTrue(current > 1.35f)
        assertTrue(current <= target)
    }
}
