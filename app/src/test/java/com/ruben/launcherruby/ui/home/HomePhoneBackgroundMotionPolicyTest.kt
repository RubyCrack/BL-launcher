package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePhoneBackgroundMotionPolicyTest {

    @Test
    fun hotThermalStateBlocksAmbientPhoneBackground() {
        assertFalse(
            HomePhoneBackgroundMotionPolicy.shouldAnimate(
                ambientMotionEnabled = true,
                thermalLevel = ThermalLevel.HOT,
                motionSuppressedBySpeed = false
            )
        )
    }

    @Test
    fun drivingMotionSuppressionBlocksPhoneBackgroundDuringRecovery() {
        assertFalse(
            HomePhoneBackgroundMotionPolicy.shouldAnimate(
                ambientMotionEnabled = true,
                thermalLevel = ThermalLevel.NORMAL,
                motionSuppressedBySpeed = true
            )
        )
    }

    @Test
    fun nonHotThermalStatePreservesAmbientPhoneBackgroundPreference() {
        assertTrue(
            HomePhoneBackgroundMotionPolicy.shouldAnimate(
                ambientMotionEnabled = true,
                thermalLevel = ThermalLevel.WARM,
                motionSuppressedBySpeed = false
            )
        )
        assertFalse(
            HomePhoneBackgroundMotionPolicy.shouldAnimate(
                ambientMotionEnabled = false,
                thermalLevel = ThermalLevel.NORMAL,
                motionSuppressedBySpeed = false
            )
        )
    }
}
