package com.ruben.launcherruby.hardware.canbus.state

import org.junit.Assert.*
import org.junit.Test

class ExperimentalConsumptionPolicyTest {
    private fun estimate(fuel: Float = 5f, fuelAt: Long = 10_000L, speed: Int = 50, speedAt: Long = 10_000L, now: Long = 10_000L) =
        ExperimentalConsumptionPolicy.estimate(fuel, fuelAt, speed, speedAt, now)

    @Test fun hourlyHypothesisConvertsByActualSpeedAndPreservesMeasuredZero() {
        assertEquals(10f, estimate()!!, 0.001f)
        assertEquals(5f, estimate(speed = 100)!!, 0.001f)
        assertEquals(0f, estimate(fuel = 0f)!!, 0.001f)
    }
    @Test fun stoppedAndVerySlowVehicleHaveNoConsumptionPerDistance() {
        for (speed in listOf(-1, 0, 1, 4)) assertNull(estimate(speed = speed))
    }
    @Test fun invalidFuelNeverReusesAnEarlierValueOrBecomesZero() {
        for (fuel in listOf(-0.1f, Float.NaN, Float.POSITIVE_INFINITY, Float.MAX_VALUE)) assertNull(estimate(fuel = fuel))
    }
    @Test fun samplesNeedFreshMonotonicClocksAndCloseTiming() {
        assertNull(estimate(fuelAt = 0))
        assertNull(estimate(fuelAt = 10_001))
        assertNull(estimate(speedAt = 0))
        assertNull(estimate(speedAt = 10_001))
        assertNull(estimate(now = 15_001))
        assertNull(estimate(fuelAt = 7_999))
        assertEquals(10f, estimate(fuelAt = 8_000)!!, 0.001f)
    }
}
