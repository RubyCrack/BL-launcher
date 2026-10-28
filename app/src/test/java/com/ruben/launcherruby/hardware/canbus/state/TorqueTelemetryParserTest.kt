package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import org.junit.Assert.*
import org.junit.Test

class TorqueTelemetryParserTest {
    @Test fun mapsKnownPidsAndAdmitsExactlyTheSignalsItPublishes() {
        val parsed = TorqueTelemetryParser.parse(
            state = CarState(torqueInstalled = true),
            keys = arrayOf("FF100C", "ff100d", "ff1005", "ff1004", "ff1102", "ff1042",
                "ff100f", "ff105c", "ff125a", "ff125c", "ff1011", "ff100b"),
            values = floatArrayOf(2150f, 87f, 91f, 43.5f, 1.2f, 14.4f,
                29f, 96f, 5.8f, 6.3f, 37f, 112f)
        )
        val state = parsed.state
        assertEquals(2150, state.obdRpm)
        assertEquals(87, state.obdSpeed)
        assertEquals(91, state.coolantTemp)
        assertEquals(43.5f, state.engineLoad)
        assertEquals(1.2f, state.turboBoost)
        assertEquals(14.4f, state.batteryVoltage)
        assertEquals(29, state.intakeTemp)
        assertEquals(96, state.oilTemp)
        assertTrue(state.instantConsumption.isNaN())
        assertTrue(state.avgConsumption.isNaN())
        assertEquals(37f, state.throttlePosition)
        assertEquals(112f, state.mapPressure)
        assertEquals("MAP", state.lastObdPidName)
        assertTrue(state.torqueInstalled)
        assertTrue(state.everReceivedObd)
        assertFalse(state.obdTimedOut)
        assertEquals(setOf("RPM", "SPEED", "COOLANT", "LOAD", "BOOST", "VOLTAGE",
            "INTAKE", "OIL", "THROTTLE", "MAP"), parsed.signals)
    }

    @Test fun invalidAndUnknownValuesPreservePreviouslyAcceptedDataAndHealth() {
        val initial = CarState(obdRpm = 1700, obdSpeed = 52, lastObdPidName = "SPEED",
            obdTimedOut = false, everReceivedObd = true)
        val parsed = TorqueTelemetryParser.parse(initial, arrayOf("ff100c", "unknown"),
            floatArrayOf(Float.NaN, 99f))
        assertSame(initial, parsed.state)
        assertTrue(parsed.signals.isEmpty())
    }

    @Test fun negativeDriveValuesDoNotReplacePriorValuesButZeroIsValid() {
        val initial = CarState(obdRpm = 1700, obdSpeed = 52)
        val negative = TorqueTelemetryParser.parse(initial, arrayOf("ff100c", "ff100d"), floatArrayOf(-1f, -2f))
        assertSame(initial, negative.state)
        assertTrue(negative.signals.isEmpty())
        val stopped = TorqueTelemetryParser.parse(initial, arrayOf("ff100c", "ff100d"), floatArrayOf(0f, 0f))
        assertEquals(0, stopped.state.obdRpm)
        assertEquals(0, stopped.state.obdSpeed)
        assertEquals(setOf("RPM", "SPEED"), stopped.signals)
    }

    @Test fun namesAreOnlyAssignedToSupportedContracts() {
        assertEquals("RPM", TorqueTelemetryParser.nameFor("FF100C"))
        for (key in listOf("ff125a", "ff125c", "unknown", null)) assertNull(TorqueTelemetryParser.nameFor(key))
    }
}
