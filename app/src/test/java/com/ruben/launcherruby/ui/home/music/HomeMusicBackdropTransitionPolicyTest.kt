package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropTransitionPolicyTest {
    @Test
    fun allowsCrossfadeWhenEveryMotionGateIsOpen() {
        assertTrue(
            HomeMusicBackdropTransitionPolicy.allowsCrossfade(
                startupMotionAllowed = true,
                transitionsEnabled = true,
                thermalHot = false,
                suppressedBySpeed = false,
                reverseActive = false
            )
        )
    }

    @Test
    fun startupGateSuppressesCrossfade() = assertCrossfadeSuppressed(
        startupMotionAllowed = false
    )

    @Test
    fun transitionPreferenceSuppressesCrossfade() = assertCrossfadeSuppressed(
        transitionsEnabled = false
    )

    @Test
    fun hotThermalStateSuppressesCrossfade() = assertCrossfadeSuppressed(
        thermalHot = true
    )

    @Test
    fun speedSuppressionSuppressesCrossfade() = assertCrossfadeSuppressed(
        suppressedBySpeed = true
    )

    @Test
    fun reverseSuppressesCrossfade() = assertCrossfadeSuppressed(
        reverseActive = true
    )

    @Test
    fun closedGate_collapsesAnActiveTransitionAndLeavesTheStaticBackdropState() {
        val transition = HomeMusicBackdropTransitionState()

        transition.start()

        assertTrue(transition.collapseIfBlocked(transitionAllowed = false))
        assertFalse(transition.isActive)
    }

    private fun assertCrossfadeSuppressed(
        startupMotionAllowed: Boolean = true,
        transitionsEnabled: Boolean = true,
        thermalHot: Boolean = false,
        suppressedBySpeed: Boolean = false,
        reverseActive: Boolean = false
    ) {
        assertFalse(
            HomeMusicBackdropTransitionPolicy.allowsCrossfade(
                startupMotionAllowed = startupMotionAllowed,
                transitionsEnabled = transitionsEnabled,
                thermalHot = thermalHot,
                suppressedBySpeed = suppressedBySpeed,
                reverseActive = reverseActive
            )
        )
    }
}
