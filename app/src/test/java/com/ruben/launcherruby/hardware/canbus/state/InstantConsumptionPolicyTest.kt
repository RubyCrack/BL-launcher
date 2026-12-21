package com.ruben.launcherruby.hardware.canbus.state

import org.junit.Assert.*
import org.junit.Test
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient

class InstantConsumptionPolicyTest {
    private fun can(value: Float = 7f, at: Long = 10_000L) = JancarCanBusClient.NativeCanState(
        connected = true, fuelUnit = "L/100km", instantFuelSample = value, lastFuelSampleAtMs = at
    )
    private fun resolve(native: JancarCanBusClient.NativeCanState = can(),
                        canEnabled: Boolean = true,
                        nowMs: Long = 10_000L) =
        InstantConsumptionPolicy.resolve(nowMs, canEnabled, native)

    @Test fun stoppingDoesNotConvertUnitsAndFreshZeroExpiresOnlyWhenCallbacksStop() {
        val stopped = can(0f).copy(fuelValueChangedAtMs = 1L, repeatedFuelCallbacks = 1000)
        assertEquals(0f, resolve(stopped, nowMs = 15000L).reading!!.litersPer100Km, 0f)
        assertEquals(ConsumptionAvailability.STALE, resolve(stopped, nowMs = 15001L).canStatus)
        assertNull(resolve(stopped, nowMs = 15001L).reading)
        val resumed = stopped.copy(instantFuelSample = 6f, lastFuelSampleAtMs = 15002L)
        assertEquals(6f, resolve(resumed, nowMs = 15002L).reading!!.litersPer100Km, 0f)
        assertNull(resolve(resumed.copy(fuelUnit = "L/h"), nowMs = 15002L).reading)
    }

    @Test fun canConsumptionReportsItsSourceAndUnvalidatedAccuracy() {
        val result = resolve()
        assertEquals(7f, result.reading!!.litersPer100Km, 0f)
        assertEquals(ConsumptionSource.RAISE_PSA, result.reading.source)
        assertEquals(ConsumptionValidation.UNVALIDATED, result.reading.validation)
        assertTrue(result.toDiagnosticLog().contains("consumptionSource=raise_psa"))
        assertTrue(result.toDiagnosticLog().contains("consumptionValidation=unvalidated"))
        assertNull(resolve(canEnabled = false).reading)
    }

    @Test fun dashboardRequiresSpeedStrictlyAboveThirty() {
        val raw = resolve()
        for (speed in listOf(null, 0.0, 29.9, 30.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val display = InstantConsumptionPolicy.forDisplay(raw, speed)
            assertNull(display.reading)
            assertEquals(ConsumptionAvailability.AVAILABLE, display.canStatus)
        }
        assertEquals(raw, InstantConsumptionPolicy.forDisplay(raw, 30.1))
        assertNull(InstantConsumptionPolicy.forDisplay(resolve(can(-0.1f)), 50.0).reading)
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
    }
    @Test fun repeatedValuesAreObservationsNotAnExpiryCondition() {
        val result = resolve(native = can().copy(fuelValueChangedAtMs = 1L, repeatedFuelCallbacks = 1000))
        assertEquals(7f, result.reading!!.litersPer100Km, 0f)
        assertEquals(ConsumptionValidation.UNVALIDATED, result.reading.validation)
    }
    @Test fun canReadingPreservesDecoderValueAndMeasuredZeroWithoutSpeed() {
        assertEquals(0f, resolve(native = can(-0.0f)).reading!!.litersPer100Km, 0f)
        assertEquals(
            java.lang.Float.floatToRawIntBits(0f),
            java.lang.Float.floatToRawIntBits(resolve(native = can(-0.0f)).reading!!.litersPer100Km)
        )
        for (fuel in listOf(6f, 16.6f, 0f, 6553.4f)) {
            val result = resolve(native = can(fuel))
            assertEquals(fuel, result.reading!!.litersPer100Km, 0f)
            assertEquals(ConsumptionSource.RAISE_PSA, result.reading.source)
            assertEquals(ConsumptionAvailability.AVAILABLE, result.canStatus)
        }
    }
    @Test fun onlyTheIdentifiedRaiseProfileGetsKnownUnits() {
        val profile = JancarCanBoxConfig(brand = "Citroen", model = "C4L", year = "2010~2012",
            canbox = "Raise", protocol = "睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf")
        assertEquals("L/100km", InstantConsumptionPolicy.unitFor(profile))
        assertEquals("L/100km", InstantConsumptionPolicy.unitFor(JancarCanBoxConfig(psaRaiseProfileFromSelection = true)))
        for (config in listOf(JancarCanBoxConfig(), profile.copy(canbox = "Hiworld"),
            profile.copy(model = "C4"), profile.copy(year = "2013"),
            profile.copy(brand = "Ford"), profile.copy(protocol = ""))) {
            assertEquals("unknown", InstantConsumptionPolicy.unitFor(config))
        }
        for (unit in listOf("unknown", "L/h")) {
            val result = resolve(native = can().copy(fuelUnit = unit))
            assertNull(result.reading)
            assertEquals(ConsumptionAvailability.UNKNOWN_UNIT, result.canStatus)
        }
    }
    @Test fun invalidFuelNeverReusesAnEarlierValueOrBecomesZero() {
        for (fuel in listOf(-0.1f, Float.NaN, Float.POSITIVE_INFINITY, 6553.5f, Float.MAX_VALUE)) {
            val result = resolve(native = can(fuel))
            assertNull(result.reading)
            assertEquals(ConsumptionAvailability.INVALID_SAMPLE, result.canStatus)
        }
    }
    @Test fun samplesNeedFreshMonotonicDeliveryClocks() {
        for ((at, expected) in listOf(
            0L to ConsumptionAvailability.NO_SAMPLE,
            -1L to ConsumptionAvailability.INVALID_TIMESTAMP,
            10_001L to ConsumptionAvailability.INVALID_TIMESTAMP
        )) {
            val result = resolve(native = can(6f, at))
            assertNull(result.reading)
            assertEquals(expected, result.canStatus)
        }
        val stale = resolve(native = can(6f), nowMs = 15_001L)
        assertNull(stale.reading)
        assertEquals(ConsumptionAvailability.STALE, stale.canStatus)
        assertEquals(6f, resolve(native = can(6f), nowMs = 15_000L)
            .reading!!.litersPer100Km, 0f)
    }

    @Test fun sentinelWithoutTimestampReportsNoSampleInsteadOfInvalidSample() {
        val result = resolve(native = can(6553.5f, at = 0L))
        assertNull(result.reading)
        assertEquals(ConsumptionAvailability.NO_SAMPLE, result.canStatus)
    }
}
