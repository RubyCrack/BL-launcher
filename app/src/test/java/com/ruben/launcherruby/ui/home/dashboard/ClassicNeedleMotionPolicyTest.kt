package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicNeedleMotionPolicyTest {

    @Test
    fun clampsFractionsBeforeChoosingMotion() {
        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = -0.25f,
            targetFraction = 1.25f,
        )

        assertEquals(0f, decision.fromFraction, 0f)
        assertEquals(1f, decision.toFraction, 0f)
        assertTrue(decision.animate)
        assertEquals(280L, decision.durationMs)
    }

    @Test
    fun snapsNegligibleMovementWithoutAnimation() {
        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = 0.4f,
            targetFraction = 0.4005f,
        )

        assertEquals(0.4f, decision.fromFraction, 0f)
        assertEquals(0.4005f, decision.toFraction, 0f)
        assertFalse(decision.animate)
        assertEquals(0L, decision.durationMs)
    }

    @Test
    fun scalesMediumMovementBetweenMinimumAndMaximumDuration() {
        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = 0.25f,
            targetFraction = 0.5f,
        )

        assertTrue(decision.animate)
        assertEquals(175L, decision.durationMs)
    }

    @Test
    fun usesMaximumDurationForFullScaleMovement() {
        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = 0f,
            targetFraction = 1f,
        )

        assertTrue(decision.animate)
        assertEquals(280L, decision.durationMs)
    }

    @Test
    fun preservesReverseDirectionWhileScalingByAbsoluteDelta() {
        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = 0.8f,
            targetFraction = 0.2f,
        )

        assertEquals(0.8f, decision.fromFraction, 0f)
        assertEquals(0.2f, decision.toFraction, 0f)
        assertTrue(decision.animate)
        assertEquals(224L, decision.durationMs)
    }
}
