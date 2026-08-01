package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Formateo del readout de autonomía (range) del cluster de combustible del dashboard
 * "performance". El valor llega por CANbus (type-B lo reporta; inst/avg no). Sin dato
 * → "--" para no pintar un cero falso.
 */
class HomeTelemetryFormatterRangeTest {

    @Test
    fun `known range renders value with km unit`() {
        assertEquals("412 km", HomeTelemetryFormatter.formatRange(412))
    }

    @Test
    fun `unknown range renders placeholder`() {
        assertEquals("--", HomeTelemetryFormatter.formatRange(CarTelemetryManager.UNKNOWN_INT))
    }

    @Test
    fun `negative range renders placeholder`() {
        assertEquals("--", HomeTelemetryFormatter.formatRange(-1))
    }

    @Test
    fun `vehicle speed requires a fresh CAN or OBD speed sample`() {
        assertFalse(
            HomeTelemetryFormatter.hasVehicleSpeed(
                CarTelemetryManager.CarState(canRpm = 1_200, canTimedOut = false)
            )
        )
        assertTrue(
            HomeTelemetryFormatter.hasVehicleSpeed(
                CarTelemetryManager.CarState(canSpeed = 0, canTimedOut = false)
            )
        )
        assertFalse(
            HomeTelemetryFormatter.hasVehicleSpeed(
                CarTelemetryManager.CarState(obdSpeed = 70, obdTimedOut = true)
            )
        )
    }
}
