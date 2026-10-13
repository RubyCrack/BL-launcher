package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcarTelemetryReducerTest {
    @Test
    fun ignoresSampleWithoutTelemetry() {
        assertNull(
            IcarTelemetryReducer.reduce(
                CarState(),
                CarServiceState(batteryVoltage = Float.NaN)
            )
        )
    }

    @Test
    fun batteryOnlyUpdatesVoltageWithoutRefreshingCanHealth() {
        val old = CarState(canTimedOut = true, everReceivedCan = false)
        val result = IcarTelemetryReducer.reduce(
            old,
            CarServiceState(batteryVoltage = 14.2f)
        )!!

        assertEquals(14.2f, result.state.batteryVoltage)
        assertFalse(result.hasDriveData)
        assertFalse(result.refreshesCanHealth)
        assertTrue(result.state.canTimedOut)
        assertFalse(result.state.everReceivedCan)
    }

    @Test
    fun freshObdVoltageKeepsPriorityOverIcar() {
        val result = IcarTelemetryReducer.reduce(
            CarState(batteryVoltage = 14.4f, obdTimedOut = false),
            CarServiceState(batteryVoltage = 12.1f),
            obdVoltageFresh = true
        )!!
        assertEquals(14.4f, result.state.batteryVoltage)
    }

    @Test
    fun mapsDriveBodyLightsDoorsAndHalfDegreeTemperature() {
        val result = IcarTelemetryReducer.reduce(
            CarState(canTimedOut = true),
            CarServiceState(
                rpm = 1_850,
                speed = 64,
                doorMask = 5,
                lightMask = 3,
                headLightOn = true,
                outsideTempRaw = 0x7840,
                batteryVoltage = Float.NaN
            )
        )!!

        assertTrue(result.hasDriveData)
        assertTrue(result.refreshesCanHealth)
        assertEquals(1_850, result.state.canRpm)
        assertEquals(64, result.state.canSpeed)
        assertEquals(5, result.state.doorMask)
        assertEquals(1, result.state.puertaAbierta)
        assertEquals(3, result.state.lightMask)
        assertEquals(1, result.state.lucesEncendidas)
        assertEquals(21, result.state.temperaturaExterior)
        assertFalse(result.state.canTimedOut)
        assertTrue(result.state.everReceivedCan)
    }

    @Test
    fun closedDoorsAndUnknownTemperatureAreHandledWithoutStaleValues() {
        val old = CarState(puertaAbierta = 1, doorMask = 7, temperaturaExterior = 18)
        val result = IcarTelemetryReducer.reduce(
            old,
            CarServiceState(doorMask = 0, outsideTempRaw = 255, batteryVoltage = Float.NaN)
        )!!

        assertEquals(0, result.state.puertaAbierta)
        assertEquals(0, result.state.doorMask)
        assertEquals(18, result.state.temperaturaExterior)
    }
}
