package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanBroadcastTelemetryReducerTest {
    @Test
    fun freshRpmDoesNotKeepOldIcarSignalsAliveOrExpireTheirReplacements() {
        val sample = CarServiceState(
            doorMask = 4, lastDoorAtMs = 10_000L,
            headLightOn = true, lastHeadLightAtMs = 10_001L,
            outsideTempRaw = 124 shl 8, lastOutsideTempAtMs = 9_000L
        )
        val initial = requireNotNull(IcarTelemetryReducer.reduce(CarState(), sample)).state
        assertEquals(24, initial.temperaturaExterior)
        assertEquals(4, initial.doorMask)
        fun tick(state: CarState, now: Long) = CarTelemetryStateReducer.applyTimeouts(
            CanBroadcastTelemetryReducer.reduceCarInfo(state, FakeExtras("engineRpm" to 2100)),
            CarTelemetryManager.SOURCE_AUTO, now,
            CarTelemetryStateReducer.TelemetryClocks(now, now, now), timeoutMs = 10_000L
        )
        val current = tick(initial, 20_000L)
        assertEquals(2100, current.rpm)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, current.temperaturaExterior)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, current.doorMask)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, current.puertaAbierta)
        assertEquals(1, current.lucesEncendidas)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, tick(current, 20_001L).lucesEncendidas)

        val replaced = CanBroadcastTelemetryReducer.reduceCarInfo(
            initial, FakeExtras("headlight" to false, "door_all" to false, "exterior_temp" to 18)
        )
        val after = tick(replaced, 20_001L)
        assertEquals(0, after.puertaAbierta)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, after.doorMask)
        assertEquals(0, after.lucesEncendidas)
        assertEquals(18, after.temperaturaExterior)
        val hvac = CanBroadcastTelemetryReducer.reduceHvac(initial, FakeExtras("exterior_temp" to 17))
        assertEquals(17, tick(hvac, 20_001L).temperaturaExterior)
    }

    @Test
    fun carInfoMapsAliasesAndSupportedValueTypes() {
        val reduced = CanBroadcastTelemetryReducer.reduceCarInfo(
            CarState(),
            FakeExtras(
                "vehicle_speed" to "82,9",
                "engineRpm" to 2_150L,
                "headlight" to "yes",
                "highBeam" to 1,
                "brakeLight" to false,
                "door_all" to "on",
                "exterior_temp" to 23.8
            )
        )

        assertEquals(82, reduced.canSpeed)
        assertEquals(2_150, reduced.canRpm)
        assertEquals(1, reduced.lucesEncendidas)
        assertEquals(1, reduced.lucesLargasActivas)
        assertEquals(0, reduced.frenoActivo)
        assertEquals(1, reduced.puertaAbierta)
        assertEquals(23, reduced.temperaturaExterior)
        assertFalse(reduced.canTimedOut)
        assertTrue(reduced.everReceivedCan)
    }

    @Test
    fun firstPresentAliasWinsEvenWhenItsValueIsInvalid() {
        val old = CarState(canSpeed = 40)
        val reduced = CanBroadcastTelemetryReducer.reduceCarInfo(
            old,
            FakeExtras("speed" to "invalid", "vehicle_speed" to 90)
        )

        assertEquals(40, reduced.canSpeed)
    }

    @Test
    fun onlyAValidSpeedFieldRefreshesTheSpeedSampleClock() {
        assertFalse(CanBroadcastTelemetryReducer.hasSpeedSample(FakeExtras("rpm" to 2_100)))
        assertFalse(CanBroadcastTelemetryReducer.hasSpeedSample(FakeExtras("speed" to "invalid")))
        assertFalse(CanBroadcastTelemetryReducer.hasSpeedSample(FakeExtras("speed" to -1)))
        assertTrue(CanBroadcastTelemetryReducer.hasSpeedSample(FakeExtras("vehicle_speed" to 0)))
        assertTrue(CanBroadcastTelemetryReducer.hasSpeedSample(FakeExtras("speed" to 82)))
    }

    @Test
    fun rejectedDriveSamplesPreserveValuesAndDoNotRefreshSampleClocks() {
        val old = CarState(canSpeed = 40, canRpm = 1_500)
        val rejected = listOf(
            -1, -0.5f, -0.5, -Double.MIN_VALUE,
            Float.NaN, Double.NaN,
            Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
            Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
            Int.MAX_VALUE.toLong() + 1, Int.MAX_VALUE.toFloat(),
            Float.MAX_VALUE, Double.MAX_VALUE, "2147483647.5"
        )

        for (value in rejected) {
            val extras = FakeExtras("speed" to value, "rpm" to value)
            val reduced = CanBroadcastTelemetryReducer.reduceCarInfo(old, extras)

            assertEquals("speed=$value", old.canSpeed, reduced.canSpeed)
            assertEquals("rpm=$value", old.canRpm, reduced.canRpm)
            assertFalse("speed clock=$value", CanBroadcastTelemetryReducer.hasSpeedSample(extras))
            assertFalse("rpm clock=$value", CanBroadcastTelemetryReducer.hasRpmSample(extras))
        }
    }

    @Test
    fun acceptedDriveSamplesIncludeZeroFractionsAndIntMaximum() {
        val accepted = listOf(
            0 to 0, 0f to 0, 0.0 to 0, "0" to 0,
            82.9f to 82, "82,9" to 82, 2_150L to 2_150,
            Int.MAX_VALUE to Int.MAX_VALUE,
            Int.MAX_VALUE.toLong() to Int.MAX_VALUE,
            "2147483647" to Int.MAX_VALUE
        )

        for ((value, expected) in accepted) {
            val extras = FakeExtras("speed" to value, "rpm" to value)
            val reduced = CanBroadcastTelemetryReducer.reduceCarInfo(CarState(), extras)

            assertEquals("speed=$value", expected, reduced.canSpeed)
            assertEquals("rpm=$value", expected, reduced.canRpm)
            assertTrue("speed clock=$value", CanBroadcastTelemetryReducer.hasSpeedSample(extras))
            assertTrue("rpm clock=$value", CanBroadcastTelemetryReducer.hasRpmSample(extras))
        }
    }

    @Test
    fun invalidValuesPreservePreviousTelemetry() {
        val old = CarState(
            canRpm = 1_500,
            lucesEncendidas = 1,
            temperaturaExterior = 18
        )
        val reduced = CanBroadcastTelemetryReducer.reduceCarInfo(
            old,
            FakeExtras(
                "rpm" to Float.NaN,
                "light_near" to "maybe",
                "out_temp" to 80
            )
        )

        assertEquals(1_500, reduced.canRpm)
        assertEquals(1, reduced.lucesEncendidas)
        assertEquals(18, reduced.temperaturaExterior)
    }

    @Test
    fun hvacUpdatesValidValuesAndRejectsSentinel() {
        val old = CarState(temperaturaExterior = 16, tempHvacConductor = 21f)
        val valid = CanBroadcastTelemetryReducer.reduceHvac(
            old,
            FakeExtras("out_temp" to 19, "driver_temp" to "22,5")
        )
        assertEquals(19, valid.temperaturaExterior)
        assertEquals(22.5f, valid.tempHvacConductor)
        assertFalse(valid.canTimedOut)

        val sentinel = CanBroadcastTelemetryReducer.reduceHvac(
            valid,
            FakeExtras("driver_temp" to -500f)
        )
        assertEquals(22.5f, sentinel.tempHvacConductor)
    }

    @Test
    fun booleanFieldsIgnoreSentinelsAndNonFiniteNumbers() {
        val old = CarState(lucesEncendidas = 0, frenoActivo = 0, puertaAbierta = 0)
        val reduced = CanBroadcastTelemetryReducer.reduceCarInfo(
            old,
            FakeExtras(
                "light_near" to -1,
                "brake" to Float.NaN,
                "door" to Float.POSITIVE_INFINITY
            )
        )
        assertEquals(0, reduced.lucesEncendidas)
        assertEquals(0, reduced.frenoActivo)
        assertEquals(0, reduced.puertaAbierta)
    }

    private class FakeExtras(vararg values: Pair<String, Any?>) : CanTelemetryExtras {
        private val values = mapOf(*values)

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun value(key: String): Any? = values[key]
    }
}
