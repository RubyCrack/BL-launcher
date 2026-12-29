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
        assertFalse(result.refreshesCanHealth)
        assertTrue(result.state.canTimedOut)
        assertFalse(result.state.everReceivedCan)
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

    @Test
    fun decodesFahrenheitHalfDegreesBeforeCelsiusConversion() {
        // +10.5°F (high = 60 + 10 = 70 = 0x46, low = 0x40 | 0x01 = 0x41) -> -11.94°C -> -12°C
        val positiveHalfF = IcarTelemetryReducer.reduce(
            CarState(),
            CarServiceState(outsideTempRaw = 0x4641, batteryVoltage = Float.NaN)
        )!!
        assertEquals(-12, positiveHalfF.state.temperaturaExterior)

        // -5.5°F (high = 60 - 5 = 55 = 0x37, low = 0x41) -> -20.83°C -> -21°C
        val negativeHalfF = IcarTelemetryReducer.reduce(
            CarState(),
            CarServiceState(outsideTempRaw = 0x3741, batteryVoltage = Float.NaN)
        )!!
        assertEquals(-21, negativeHalfF.state.temperaturaExterior)
    }

    @Test
    fun rejectedDriveSamplesDoNotRefreshCanHealthWithoutBodyData() {
        assertNull(
            IcarTelemetryReducer.reduce(
                CarState(canTimedOut = true),
                CarServiceState(rpm = 1_500, speed = 50, batteryVoltage = Float.NaN),
                acceptSpeed = false,
                acceptRpm = false
            )
        )
    }

    @Test
    fun rejectedBodyDoesNotRefreshCanHealthOrOverwriteFields() {
        val old = CarState(canTimedOut = true, everReceivedCan = false, doorMask = 0, lightMask = 0, lucesEncendidas = 0, temperaturaExterior = 15)
        assertNull(
            IcarTelemetryReducer.reduce(
                old,
                CarServiceState(doorMask = 7, lightMask = 3, headLightOn = true, outsideTempRaw = 0x7840, batteryVoltage = Float.NaN),
                acceptSpeed = false,
                acceptRpm = false,
                acceptBody = false
            )
        )
        val batteryOnly = IcarTelemetryReducer.reduce(
            old,
            CarServiceState(doorMask = 7, lightMask = 3, headLightOn = true, outsideTempRaw = 0x7840, batteryVoltage = 13.8f),
            acceptSpeed = false,
            acceptRpm = false,
            acceptBody = false
        )!!
        assertFalse(batteryOnly.refreshesCanHealth)
        assertTrue(batteryOnly.state.canTimedOut)
        assertEquals(0, batteryOnly.state.doorMask)
        assertEquals(15, batteryOnly.state.temperaturaExterior)
        assertEquals(13.8f, batteryOnly.state.batteryVoltage)
    }
}
