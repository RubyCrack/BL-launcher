package com.ruben.launcherruby.hardware.canbus.state

import org.junit.Assert.*
import org.junit.Test
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient

class InstantConsumptionPolicyTest {
    private fun can(value: Float = 7f, at: Long = 10_000L) = JancarCanBusClient.NativeCanState(
        connected = true, fuelUnit = "L/100km", instantFuelSample = value, lastFuelSampleAtMs = at
    )
    private fun resolve(torque: TorqueTelemetryParser.ConsumptionSample? = null,
                        native: JancarCanBusClient.NativeCanState = can(),
                        torqueEnabled: Boolean = true, canEnabled: Boolean = true,
                        torqueTimedOut: Boolean = false) =
        InstantConsumptionPolicy.resolve(10_000L, torqueEnabled, torqueTimedOut, torque, canEnabled, native)

    @Test fun freshTorqueWinsWithoutClaimingPhysicalValidation() {
        val result = resolve(TorqueTelemetryParser.ConsumptionSample(6f, 10_000L))
        assertEquals(6f, result.reading!!.litersPer100Km, 0f)
        assertEquals(ConsumptionSource.TORQUE, result.reading.source)
        assertEquals(ConsumptionValidation.UNVALIDATED, result.reading.validation)
        assertTrue(result.toDiagnosticLog().contains("consumptionSource=torque"))
        assertTrue(result.toDiagnosticLog().contains("consumptionValidation=unvalidated"))
    }
    @Test fun staleInvalidOrTimedOutTorqueFallsBackToCan() {
        for (sample in listOf(TorqueTelemetryParser.ConsumptionSample(6f, 4_999L),
            TorqueTelemetryParser.ConsumptionSample(Float.NaN, 10_000L))) {
            assertEquals(ConsumptionSource.RAISE_PSA, resolve(sample).reading!!.source)
        }
        val timedOut = resolve(TorqueTelemetryParser.ConsumptionSample(6f, 10_000L), torqueTimedOut = true)
        assertEquals(ConsumptionAvailability.TIMED_OUT, timedOut.torqueStatus)
        assertEquals(ConsumptionSource.RAISE_PSA, timedOut.reading!!.source)
    }
    @Test fun unavailableReasonsAndSourceRestrictionsAreExplicit() {
        val cases = listOf(
            can().copy(connected = false) to ConsumptionAvailability.DISCONNECTED,
            can().copy(fuelUnit = "unknown") to ConsumptionAvailability.UNKNOWN_UNIT,
            can(at = 0L) to ConsumptionAvailability.NO_SAMPLE,
            can(-0.1f) to ConsumptionAvailability.INVALID_SAMPLE,
            can(at = 10_001L) to ConsumptionAvailability.INVALID_TIMESTAMP,
            can(at = 4_999L) to ConsumptionAvailability.STALE
        )
        for ((native, expected) in cases) {
            val result = resolve(native = native)
            assertNull(result.reading)
            assertEquals(expected, result.canStatus)
            assertTrue(result.toDiagnosticLog().contains("consumptionStatus=unavailable"))
        }
        assertNull(resolve(canEnabled = false).reading)
        assertEquals(ConsumptionAvailability.DISABLED, resolve(canEnabled = false).canStatus)
        assertEquals(ConsumptionSource.RAISE_PSA, resolve(TorqueTelemetryParser.ConsumptionSample(6f, 10_000L), torqueEnabled = false).reading!!.source)
    }
    @Test fun repeatedValuesAreObservationsNotAnExpiryCondition() {
        val result = resolve(native = can().copy(fuelValueChangedAtMs = 1L, repeatedFuelCallbacks = 1000))
        assertEquals(7f, result.reading!!.litersPer100Km, 0f)
        assertEquals(ConsumptionValidation.UNVALIDATED, result.reading.validation)
    }
    private fun direct(fuel: Float = 6f, fuelAt: Long = 10_000L, now: Long = 10_000L,
                       unit: String = "L/100km") =
        InstantConsumptionPolicy.direct(fuel, unit, fuelAt, now)

    @Test fun directReadingPreservesDecoderValueAndMeasuredZeroWithoutSpeed() {
        assertEquals(6f, direct()!!, 0f)
        assertEquals(16.6f, direct(fuel = 16.6f)!!, 0f)
        assertEquals(0f, direct(fuel = 0f)!!, 0f)
    }
    @Test fun onlyTheIdentifiedRaiseProfileGetsKnownUnits() {
        val profile = JancarCanBoxConfig(brand = "Citroen", model = "C4L", year = "2010~2012",
            canbox = "Raise", protocol = "睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf")
        assertEquals("L/100km", InstantConsumptionPolicy.unitFor(profile))
        for (config in listOf(JancarCanBoxConfig(), profile.copy(canbox = "Hiworld"),
            profile.copy(model = "C4"), profile.copy(year = "2013"),
            profile.copy(brand = "Ford"), profile.copy(protocol = ""))) {
            assertEquals("unknown", InstantConsumptionPolicy.unitFor(config))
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
