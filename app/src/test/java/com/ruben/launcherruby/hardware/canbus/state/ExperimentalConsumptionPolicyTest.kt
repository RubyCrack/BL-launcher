package com.ruben.launcherruby.hardware.canbus.state

import org.junit.Assert.*
import org.junit.Test
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig

class ExperimentalConsumptionPolicyTest {
    private fun direct(fuel: Float = 6f, fuelAt: Long = 10_000L, now: Long = 10_000L,
                       unit: String = "L/100km") =
        ExperimentalConsumptionPolicy.direct(fuel, unit, fuelAt, now)

    @Test fun directReadingPreservesDecoderValueAndMeasuredZeroWithoutSpeed() {
        assertEquals(6f, direct()!!, 0f)
        assertEquals(16.6f, direct(fuel = 16.6f)!!, 0f)
        assertEquals(0f, direct(fuel = 0f)!!, 0f)
    }
    @Test fun onlyTheIdentifiedRaiseProfileGetsKnownUnits() {
        val profile = JancarCanBoxConfig(brand = "Citroen", model = "C4L", year = "2010~2012",
            canbox = "Raise", protocol = "睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf")
        assertEquals("L/100km", ExperimentalConsumptionPolicy.unitFor(profile))
        for (config in listOf(JancarCanBoxConfig(), profile.copy(canbox = "Hiworld"),
            profile.copy(model = "C4"), profile.copy(year = "2013"),
            profile.copy(brand = "Ford"), profile.copy(protocol = ""))) {
            assertEquals("unknown", ExperimentalConsumptionPolicy.unitFor(config))
        }
        assertNull(direct(unit = "unknown"))
        assertNull(direct(unit = "L/h"))
    }
    @Test fun invalidFuelNeverReusesAnEarlierValueOrBecomesZero() {
        for (fuel in listOf(-0.1f, Float.NaN, Float.POSITIVE_INFINITY, Float.MAX_VALUE)) assertNull(direct(fuel = fuel))
    }
    @Test fun samplesNeedFreshMonotonicDeliveryClocks() {
        assertNull(direct(fuelAt = 0))
        assertNull(direct(fuelAt = 10_001))
        assertNull(direct(now = 15_001))
        assertEquals(6f, direct(now = 15_000)!!, 0f)
    }
}
