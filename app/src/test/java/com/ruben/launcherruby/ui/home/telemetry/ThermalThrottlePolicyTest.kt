package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalThrottlePolicyTest {

    @Test fun entersWarmAfterThreeConsecutiveWarmReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(80, level)
        assertEquals(ThermalLevel.NORMAL, level)
        level = policy.evaluate(82, level)
        assertEquals(ThermalLevel.NORMAL, level)
        level = policy.evaluate(84, level)

        assertEquals(ThermalLevel.WARM, level)
    }

    @Test fun entersHotAfterThreeConsecutiveHotReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(85, level)
        level = policy.evaluate(87, level)
        level = policy.evaluate(86, level)

        assertEquals(ThermalLevel.HOT, level)
    }

    @Test fun warmEntersHotAfterThreeConsecutiveHotReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.WARM

        repeat(3) { level = policy.evaluate(86, level) }

        assertEquals(ThermalLevel.HOT, level)
    }

    @Test fun warmRecoversAfterThreeConsecutiveCoolReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.WARM

        repeat(3) { level = policy.evaluate(78, level) }

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun hotRecoversToNormalWithoutPassingThroughWarm() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.HOT

        repeat(3) { level = policy.evaluate(84, level) }
        assertEquals(ThermalLevel.HOT, level)
        repeat(3) { level = policy.evaluate(78, level) }

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun invalidReadingBreaksPendingTransition() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(86, level)
        level = policy.evaluate(86, level)
        level = policy.evaluate(null, level)
        level = policy.evaluate(86, level)

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun differentBandBreaksPendingTransition() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(82, level)
        level = policy.evaluate(82, level)
        level = policy.evaluate(79, level)
        level = policy.evaluate(82, level)

        assertEquals(ThermalLevel.NORMAL, level)
    }
}
