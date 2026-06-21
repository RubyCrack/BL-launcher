package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalThrottlePolicyTest {

    @Test
    fun enablesOnlyAfterThreeConsecutiveHotReadings() {
        val policy = ThermalThrottlePolicy()

        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(85, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(87, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.ENABLE, policy.evaluate(86, active = false))
    }

    @Test
    fun disablesOnlyAfterThreeConsecutiveCoolReadings() {
        val policy = ThermalThrottlePolicy()

        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(78, active = true))
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(76, active = true))
        assertEquals(ThermalThrottlePolicy.Decision.DISABLE, policy.evaluate(77, active = true))
    }

    @Test
    fun normalReadingBreaksHotStreak() {
        val policy = ThermalThrottlePolicy()

        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(86, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(84, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(88, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(88, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.ENABLE, policy.evaluate(88, active = false))
    }

    @Test
    fun missingReadingBreaksStreakWithoutChangingMode() {
        val policy = ThermalThrottlePolicy()

        policy.evaluate(90, active = false)
        policy.evaluate(90, active = false)
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(null, active = false))
        assertEquals(ThermalThrottlePolicy.Decision.KEEP, policy.evaluate(90, active = false))
    }
}
