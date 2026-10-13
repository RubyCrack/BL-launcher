package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorqueTelemetryParserTest {
    @Test fun unrelatedPidsCannotRefreshConsumptionAndInvalidSampleClearsIt() {
        val fuel = TorqueTelemetryParser.consumptionSample(arrayOf("ff125a"), floatArrayOf(6f), 1_000L)!!
        assertEquals(null, TorqueTelemetryParser.consumptionSample(arrayOf("ff100c"), floatArrayOf(1500f), 7_000L))
        assertEquals(null, InstantConsumptionPolicy.resolve(7_000L, true, false, fuel, false, com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState()).reading)
        for (bad in listOf(-0.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val invalid = TorqueTelemetryParser.consumptionSample(arrayOf("ff125a"), floatArrayOf(bad), 2_000L)!!
            assertTrue(invalid.value.isNaN())
            val state = TorqueTelemetryParser.apply(CarState(instantConsumption = 6f), arrayOf("ff125a"), floatArrayOf(bad))
            assertTrue(state.instantConsumption.isNaN())
        }
    }

    @Test
    fun detectsOnlyFiniteSpeedPidSamples() {
        assertTrue(
            TorqueTelemetryParser.hasSpeedSample(
                arrayOf("ff100c", "ff100d"),
                floatArrayOf(1_500f, 42f)
            )
        )
        assertFalse(
            TorqueTelemetryParser.hasSpeedSample(
                arrayOf("ff100d", "ff1005"),
                floatArrayOf(Float.NaN, 80f)
            )
        )
    }
    @Test
    fun mapsKnownPidsAndMarksObdAvailable() {
        val parsed = TorqueTelemetryParser.apply(
            state = CarState(),
            keys = arrayOf(
                "FF100C", "ff100d", "ff1005", "ff1004", "ff1102", "ff1042",
                "ff100f", "ff105c", "ff125a", "ff125c", "ff1011", "ff100b"
            ),
            values = floatArrayOf(
                2_150f, 87f, 91f, 43.5f, 1.2f, 14.4f,
                29f, 96f, 5.8f, 6.3f, 37f, 112f
            )
        )

        assertEquals(2_150, parsed.obdRpm)
        assertEquals(87, parsed.obdSpeed)
        assertEquals(91, parsed.coolantTemp)
        assertEquals(43.5f, parsed.engineLoad)
        assertEquals(1.2f, parsed.turboBoost)
        assertEquals(14.4f, parsed.batteryVoltage)
        assertEquals(29, parsed.intakeTemp)
        assertEquals(96, parsed.oilTemp)
        assertEquals(5.8f, parsed.instantConsumption)
        assertEquals(6.3f, parsed.avgConsumption)
        assertEquals(37f, parsed.throttlePosition)
        assertEquals(112f, parsed.mapPressure)
        assertEquals("MAP", parsed.lastObdPidName)
        assertTrue(parsed.torqueInstalled)
        assertTrue(parsed.everReceivedObd)
        assertFalse(parsed.obdTimedOut)
    }

    @Test
    fun ignoresInvalidAndUnknownValuesWithoutErasingPreviousData() {
        val initial = CarState(obdRpm = 1_700, obdSpeed = 52, lastObdPidName = "SPEED")

        val parsed = TorqueTelemetryParser.apply(
            state = initial,
            keys = arrayOf("ff100c", "unknown", "ff100d"),
            values = floatArrayOf(Float.NaN, 99f)
        )

        assertEquals(1_700, parsed.obdRpm)
        assertEquals(52, parsed.obdSpeed)
        assertEquals("SPEED", parsed.lastObdPidName)
        assertTrue(parsed.everReceivedObd)
    }

    @Test
    fun negativeDrivePidsDoNotReplacePriorValuesButZeroIsValid() {
        val initial = CarState(obdRpm = 1_700, obdSpeed = 52)
        val negative = TorqueTelemetryParser.apply(initial, arrayOf("ff100c", "ff100d"), floatArrayOf(-1f, -2f))
        assertEquals(1_700, negative.obdRpm)
        assertEquals(52, negative.obdSpeed)
        assertFalse(TorqueTelemetryParser.hasRpmSample(arrayOf("ff100c"), floatArrayOf(-1f)))
        assertFalse(TorqueTelemetryParser.hasSpeedSample(arrayOf("ff100d"), floatArrayOf(-1f)))
        val stopped = TorqueTelemetryParser.apply(initial, arrayOf("ff100c", "ff100d"), floatArrayOf(0f, 0f))
        assertEquals(0, stopped.obdRpm)
        assertEquals(0, stopped.obdSpeed)
    }

    @Test
    fun returnsReadableNamesForKnownPids() {
        assertEquals("RPM", TorqueTelemetryParser.nameFor("FF100C"))
        assertEquals("INST_CONS", TorqueTelemetryParser.nameFor("ff125a"))
        assertEquals(null, TorqueTelemetryParser.nameFor("unknown"))
    }
}
