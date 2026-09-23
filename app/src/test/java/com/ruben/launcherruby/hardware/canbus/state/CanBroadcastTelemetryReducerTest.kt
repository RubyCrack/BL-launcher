package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanBroadcastTelemetryReducerTest {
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

    private class FakeExtras(vararg values: Pair<String, Any?>) : CanTelemetryExtras {
        private val values = mapOf(*values)

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun value(key: String): Any? = values[key]
    }
}
