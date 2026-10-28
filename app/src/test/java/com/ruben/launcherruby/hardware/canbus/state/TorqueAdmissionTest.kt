package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import org.junit.Assert.*
import org.junit.Test

class TorqueAdmissionTest {
    private val can = CarState(coolantTemp = 85, batteryVoltage = 14f,
        canSpeed = 30, canTimedOut = false, everReceivedCan = true)

    @Test fun emptyUnknownInvalidAndMismatchedPacketsCannotEstablishTorqueHealth() {
        val packets = listOf(
            emptyArray<String>() to floatArrayOf(),
            arrayOf("unknown") to floatArrayOf(1f),
            arrayOf("ff100c", "ff100d") to floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY),
            arrayOf("ff100c", "ff100d") to floatArrayOf(1000f),
            arrayOf("ff100c") to floatArrayOf(1000f, 20f)
        )
        for ((keys, values) in packets) {
            val result = parseState(can, keys, values)
            assertEquals("keys=${keys.toList()}", can, result)
            assertTrue(signals(keys, values).isEmpty())
            assertEquals(LauncherEventBus.TelemetryStatus.CANBUS, HomeTelemetryFormatter.resolveStatus(result))
        }
    }

    @Test fun mixedPacketsOnlyAdmitTheirValidSignalsAndDoNotInferInstallation() {
        val result = parseState(can, arrayOf("ff100c", "ff100d", "ff1005", "unknown"),
            floatArrayOf(1200f, Float.NaN, 90f, 1f))
        assertEquals(1200, result.obdRpm)
        assertEquals(can.obdSpeed, result.obdSpeed)
        assertEquals(90, result.coolantTemp)
        assertFalse(result.torqueInstalled)
        assertTrue(result.everReceivedObd)
        assertFalse(result.obdTimedOut)
        assertEquals(setOf("RPM", "COOLANT"), signals(
            arrayOf("ff100c", "ff100d", "ff1005", "unknown"), floatArrayOf(1200f, Float.NaN, 90f, 1f)))
    }

    @Test fun protocolDomainsAreSharedByValuesAndFreshnessAndIncludeEndpoints() {
        val domains = listOf(
            Triple("ff100c", 0f, 16383.75f), Triple("ff100d", 0f, 255f),
            Triple("ff1005", -40f, 215f), Triple("ff100f", -40f, 215f),
            Triple("ff105c", -40f, 215f), Triple("ff1004", 0f, 100f),
            Triple("ff1011", 0f, 100f), Triple("ff100b", 0f, 255f),
            Triple("ff1042", 0f, 65.535f)
        )
        for ((key, low, high) in domains) {
            for (bad in listOf(low - 1f, high + 1f, Float.NaN, Float.POSITIVE_INFINITY)) {
                assertEquals("$key=$bad", can, parseState(can, arrayOf(key), floatArrayOf(bad)))
                assertTrue(signals(arrayOf(key), floatArrayOf(bad)).isEmpty())
            }
            for (value in listOf(low, high)) {
                assertFalse("$key=$value", parseState(can, arrayOf(key), floatArrayOf(value)).obdTimedOut)
                assertEquals(setOf(TorqueTelemetryParser.nameFor(key)),
                    signals(arrayOf(key), floatArrayOf(value)))
            }
        }
    }

    @Test fun repeatedZeroIsValidAndInvalidDuplicateCannotEraseValidData() {
        val first = parseState(can, arrayOf("ff100d"), floatArrayOf(0f))
        val repeated = parseState(first, arrayOf("ff100d", "ff100d"), floatArrayOf(0f, Float.NaN))
        assertEquals(first, repeated)
        assertEquals(0, repeated.obdSpeed)
        assertEquals(setOf("SPEED"), signals(
            arrayOf("ff100d", "ff100d"), floatArrayOf(0f, Float.NaN)))
    }

    @Test fun unverifiedFuelCandidatesCannotProduceFuelOrEstablishHealth() {
        val keys = arrayOf("ff125a", "ff125c")
        val values = floatArrayOf(6f, 7f)
        assertEquals(can, parseState(can, keys, values))
        assertTrue(signals(keys, values).isEmpty())
        assertNull(TorqueTelemetryParser.nameFor("ff125a"))
        assertNull(TorqueTelemetryParser.nameFor("ff125c"))
    }

    private fun parseState(state: CarState, keys: Array<out String?>, values: FloatArray) =
        TorqueTelemetryParser.parse(state, keys, values).state

    private fun signals(keys: Array<out String?>, values: FloatArray) =
        TorqueTelemetryParser.parse(CarState(), keys, values).signals

    @Test fun nullKeyIsIgnoredWithoutLosingOtherValidSignals() {
        val parsed = TorqueTelemetryParser.parse(can, arrayOf(null, "ff100d"), floatArrayOf(10f, 0f))
        assertEquals(setOf("SPEED"), parsed.signals)
        assertEquals(0, parsed.state.obdSpeed)
    }

    @Test fun oversizedExternalPacketIsRejectedBeforeAdmittingAnyPid() {
        val keys = Array(129) { "ff100c" }
        val values = FloatArray(129) { 1000f }
        assertEquals(can, parseState(can, keys, values))
        assertTrue(signals(keys, values).isEmpty())
    }
}
