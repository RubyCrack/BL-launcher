package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalThrottlePolicyTest {

    @Test fun resetRequiresThreeNewReadingsAfterReenablingWatchdog() {
        val policy = ThermalThrottlePolicy()
        repeat(2) { assertEquals(ThermalLevel.NORMAL, policy.evaluate(75, ThermalLevel.NORMAL)) }

        policy.reset()

        repeat(2) { assertEquals(ThermalLevel.NORMAL, policy.evaluate(75, ThermalLevel.NORMAL)) }
        assertEquals(ThermalLevel.HOT, policy.evaluate(75, ThermalLevel.NORMAL))
    }

    @Test fun entersWarmAfterThreeConsecutiveWarmReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(70, level)
        assertEquals(ThermalLevel.NORMAL, level)
        level = policy.evaluate(72, level)
        assertEquals(ThermalLevel.NORMAL, level)
        level = policy.evaluate(74, level)

        assertEquals(ThermalLevel.WARM, level)
    }

    @Test fun alternatingAcrossHotThresholdEntersWarmWithoutEnteringHot() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        for (temp in listOf(74, 75, 74, 75, 74, 75)) {
            level = policy.evaluate(temp, level)
        }

        assertEquals(ThermalLevel.WARM, level)
    }

    @Test fun enteringWarmPreservesConsecutiveHotReadings() {
        val policy = ThermalThrottlePolicy()
        var level = policy.evaluate(70, ThermalLevel.NORMAL)
        level = policy.evaluate(75, level)
        level = policy.evaluate(75, level)
        assertEquals(ThermalLevel.WARM, level)

        assertEquals(ThermalLevel.HOT, policy.evaluate(75, level))
    }

    @Test fun entersHotAfterThreeConsecutiveHotReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(75, level)
        level = policy.evaluate(77, level)
        level = policy.evaluate(76, level)

        assertEquals(ThermalLevel.HOT, level)
    }

    @Test fun warmEntersHotAfterThreeConsecutiveHotReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.WARM

        repeat(3) { level = policy.evaluate(75, level) }

        assertEquals(ThermalLevel.HOT, level)
    }

    @Test fun warmRecoversAfterThreeConsecutiveCoolReadings() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.WARM

        repeat(3) { level = policy.evaluate(68, level) }

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun hotRecoversToNormalWithoutPassingThroughWarm() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.HOT

        repeat(3) { level = policy.evaluate(74, level) }
        assertEquals(ThermalLevel.HOT, level)
        repeat(3) { level = policy.evaluate(68, level) }

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun invalidReadingBreaksPendingTransition() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(75, level)
        level = policy.evaluate(75, level)
        level = policy.evaluate(null, level)
        level = policy.evaluate(75, level)

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun differentBandBreaksPendingTransition() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.NORMAL

        level = policy.evaluate(70, level)
        level = policy.evaluate(70, level)
        level = policy.evaluate(69, level)
        level = policy.evaluate(70, level)

        assertEquals(ThermalLevel.NORMAL, level)
    }

    @Test fun keepsWarmInsideTheRecoveryHysteresisBand() {
        val policy = ThermalThrottlePolicy()
        var level = ThermalLevel.WARM

        repeat(3) { level = policy.evaluate(69, level) }

        assertEquals(ThermalLevel.WARM, level)
    }
}
