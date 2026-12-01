package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCanTelemetryReducerTest {
    @Test fun staleNativeAmbientDoesNotEraseAnotherSourcesTemperature() {
        val result = NativeCanTelemetryReducer.reduce(CarState(temperaturaExterior = 20),
            NativeCanState(speed = 30, ambientTemp = 24), acceptAmbient = false)!!
        assertEquals(20, result.state.temperaturaExterior)
    }

    @Test fun staleAmbientCannotBeRevivedByFreshSpeed() {
        val result = NativeCanTelemetryReducer.reduce(CarState(temperaturaExterior = 24, nativeAmbientAtMs = 1L),
            NativeCanState(connected = true, speed = 30, ambientTemp = 24), acceptAmbient = false)!!
        assertEquals(CarTelemetryManager.UNKNOWN_INT, result.state.temperaturaExterior)
        assertEquals(30, result.state.canSpeed)
    }

    @Test
    fun ignoresSampleWithoutUsefulDashboardData() {
        assertNull(NativeCanTelemetryReducer.reduce(CarState(), NativeCanState(connected = true)))
    }

    @Test
    fun mapsDriveAndBodyMetricsWithoutTreatingIndicatorsAsHeadlights() {
        val old = CarState(lucesEncendidas = 0, lightMask = 0)
        val sample = NativeCanState(
            connected = true,
            rpm = 2_100,
            speed = 82,
            rangeKm = 640,
            coolantTemp = 89,
            ambientTemp = 24,
            leftTurn = 1,
            rightTurn = 0,
            hazard = 1,
            lastDashboardAtMs = 1L
        )
        val result = NativeCanTelemetryReducer.reduce(old, sample)!!

        assertEquals(2_100, result.state.canRpm)
        assertEquals(82, result.state.canSpeed)
        assertEquals(640, NativeCanTelemetryReducer.rangeKm(sample))
        assertEquals(24, result.state.temperaturaExterior)
        assertEquals(89, result.state.coolantTemp)
        assertEquals(0, result.state.lucesEncendidas)
        assertEquals(
            CarTelemetryManager.LIGHT_MASK_LEFT or CarTelemetryManager.LIGHT_MASK_HAZARD,
            result.state.lightMask
        )
        assertFalse(result.state.canTimedOut)
        assertTrue(result.state.everReceivedCan)
    }

    @Test
    fun updatesCoolantAndRejectsInvalidEnvironmentalValues() {
        val old = CarState(
            coolantTemp = 93,
            rangeKm = 500,
            temperaturaExterior = 20,
            lightMask = 7
        )
        val result = NativeCanTelemetryReducer.reduce(
            state = old,
            sample = NativeCanState(
                coolantTemp = 70,
                rangeKm = 9_999,
                ambientTemp = -80,
                lastDashboardAtMs = 1L
            )
        )!!

        assertEquals(70, result.state.coolantTemp)
        assertEquals(500, result.state.rangeKm)
        assertEquals(20, result.state.temperaturaExterior)
        assertEquals(7, result.state.lightMask)
    }

    @Test
    fun turnSignalOnlyUpdatesLightMaskAndOutOfRangeAmbientAloneIsIgnored() {
        val signalResult = NativeCanTelemetryReducer.reduce(
            CarState(lightMask = 0),
            NativeCanState(connected = true, leftTurn = 1, rightTurn = 0, hazard = 0)
        )!!
        assertEquals(CarTelemetryManager.LIGHT_MASK_LEFT, signalResult.state.lightMask)

        assertNull(
            NativeCanTelemetryReducer.reduce(
                CarState(),
                NativeCanState(connected = true, ambientTemp = -80)
            )
        )
    }

}
