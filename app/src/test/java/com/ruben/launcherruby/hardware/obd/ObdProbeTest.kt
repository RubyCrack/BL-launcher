package com.ruben.launcherruby.hardware.obd

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ObdProbeTest {
    @Test fun c4FapReadsKnownSoftwareAndPublishesOnlyAfterClosing() = runTest {
        val port = c4FapPort(fap = elmRecord(0xCB, IntArray(37).apply {
            this[9] = 0x0F
            this[10] = 0xCD
            this[11] = 12
            this[12] = 1
            this[13] = 0x23
            this[14] = 0x45
            this[16] = 5
            this[27] = 0x04
            this[29] = 226
            this[31] = 224
        }))

        var result: ObdProbeResult? = null
        ObdProbe.run(port, ObdTrace(), queryEcu = true, queryC4Fap = true) {
            assertTrue(port.closed)
            result = it
        }

        assertEquals(C4FapReading(true, 226, 224, 4.045, 5, 12, 0x12345), result?.c4Fap)
        assertEquals(listOf("ATDPN", "ATSH6A8", "ATCRA688", "ATCAF1", "ATCFC1",
            "ATFCSH6A8", "ATFCSD300000", "ATFCSM1", "21FE", "21CB"),
            port.sent.drop(7).map(String::trim))
    }

    @Test fun c4FapStopsAtUnknownSoftwareAndRejectsTruncatedRecords() = runTest {
        val unknown = c4FapPort(softwareReference = 0xABCDEF, fap = "NO DATA>")
        val incomplete = c4FapPort(fap = elmRecord(0xCB, IntArray(37)).replace("2:", "3:"))
        val wrongProtocol = c4FapPort(fap = "NO DATA>", protocol = "A8>")
        for (port in listOf(unknown, incomplete, wrongProtocol)) {
            var result: ObdProbeResult? = null
            ObdProbe.run(port, ObdTrace(), queryEcu = true, queryC4Fap = true) { result = it }
            assertTrue(port.closed)
            assertEquals(true, result?.ecuConnected)
            assertNull(result?.failureReason)
            assertNull(result?.c4Fap)
        }
        assertEquals("21FE\r", unknown.sent.last())
        assertEquals("21CB\r", incomplete.sent.last())
        assertEquals("ATDPN\r", wrongProtocol.sent.last())
    }

    @Test fun c4FapTimeoutPreservesTheStandardResult() = runTest {
        val port = c4FapPort(fap = null)
        var result: ObdProbeResult? = null
        ObdProbe.run(port, ObdTrace(), queryEcu = true, queryC4Fap = true) { result = it }
        assertTrue(port.closed)
        assertEquals(true, result?.ecuConnected)
        assertNull(result?.c4Fap)
    }

    @Test fun cancellationDuringFapClosesWithoutPublishingAnyResult() = runTest {
        val port = c4FapPort(fap = null)
        val job = launch {
            ObdProbe.run(port, ObdTrace(), queryEcu = true, queryC4Fap = true) { fail("Stale result") }
        }
        runCurrent()
        assertEquals("21CB\r", port.sent.last())
        job.cancel()
        job.join()
        assertTrue(port.closed)
    }

    private fun c4FapPort(fap: String?, softwareReference: Int = 0x672516, protocol: String = "A6>"): Port {
        val identity = elmRecord(0xFE, IntArray(24).apply {
            this[4] = 0x03
            this[21] = softwareReference shr 16
            this[22] = softwareReference shr 8 and 0xFF
            this[23] = softwareReference and 0xFF
        })
        return Port(*listOfNotNull("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "12.5V>",
            "41 00 00 00 00 00>", protocol, "OK>", "OK>", "OK>", "OK>", "OK>", "OK>", "OK>",
            identity, fap).toTypedArray())
    }

    private fun elmRecord(lid: Int, data: IntArray): String {
        val bytes = listOf(0x61, lid) + data.toList()
        val chunks = listOf(bytes.take(6)) + bytes.drop(6).chunked(7)
        return buildString {
            append("%03X".format(bytes.size)).append('\r')
            for ((index, chunk) in chunks.withIndex()) {
                append(index).append(": ").append(chunk.joinToString(" ") { "%02X".format(it) }).append('\r')
            }
            append('>')
        }
    }

    @Test fun identificationCompletesAndClosesWithoutConsumingUnsolicitedData() = runTest {
        val port = Port("ATZ\rELM327 v2.3\r>", "OK>", "OK>", "OK>", "OK>", "unsolicited")
        val trace = ObdTrace()
        val job = launch { ObdProbe.run(port, trace, {}, {}) }
        try {
            runCurrent()
            assertTrue("Initialization is a finite diagnostic capture", job.isCompleted)
            assertTrue(port.closed)
            assertEquals(listOf("unsolicited"), port.responses.toList())
            assertTrue(trace.snapshot().contains("ECU_NOT_TESTED"))
            assertTrue(trace.snapshot().contains("TRANSPORT_CLOSED"))
        } finally { job.cancel(); job.join() }
    }
    @Test fun liveTraceObserverReceivesSanitizedEventsWithoutReplayingOldEntries() {
        val forwarded = mutableListOf<String>()
        val trace = ObdTrace(forwarded::add)
        trace.event("GATT 00:11:22:33:44:55\nconnected")
        trace.record("TX", "ATI\r".toByteArray())
        trace.snapshot()
        trace.snapshot()
        assertEquals(2, forwarded.size)
        assertTrue(forwarded[0].contains("[device] connected"))
        assertFalse(forwarded[0].contains("00:11:22:33:44:55"))
        assertTrue(forwarded[1].contains("TX 41 54 49 0D"))
    }
    private class Port(vararg responses: String) : ObdTransport {
        val responses = ArrayDeque(responses.toList())
        val sent = mutableListOf<String>()
        var closed = false
        override suspend fun connect() = Unit
        override suspend fun write(bytes: ByteArray) { sent += bytes.toString(Charsets.US_ASCII) }
        override suspend fun read(): ByteArray = responses.removeFirstOrNull()?.toByteArray() ?: awaitCancellation()
        override fun close() { closed = true }
    }

    @Test fun fragmentedResetWaitsForTheFourthPacketBeforeSendingAnotherCommand() = runTest {
        val sent = mutableListOf<String>()
        val fragments = kotlinx.coroutines.channels.Channel<String>(8)
        val port = object : ObdTransport {
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) { sent += bytes.toString(Charsets.US_ASCII) }
            override suspend fun read() = fragments.receive().toByteArray()
            override fun close() { fragments.close() }
        }
        var identity: String? = null
        val job = launch { ObdProbe.run(port, ObdTrace(), {}, { identity = it }) }
        for (fragment in listOf("ATZ\r", "EL", "M327 v2.3\r")) fragments.send(fragment)
        runCurrent()
        assertEquals(listOf("ATZ\r"), sent)
        assertNull(identity)
        fragments.send(">")
        runCurrent()
        assertEquals(listOf("ATZ\r", "ATE0\r"), sent)
        assertNull(identity)
        for (reply in listOf("ATE0\rOK\r>", "OK\r>", "OK\r>", "OK\r>")) fragments.send(reply)
        job.join()
        assertEquals("ELM327 v2.3", identity)
        assertEquals(listOf("ATZ\r", "ATE0\r", "ATL0\r", "ATH0\r", "ATSP0\r"), sent)
    }

    @Test fun rejectedConfigurationStopsTheSequenceAndClosesTheTransport() = runTest {
        val port = Port("ELM327 v1.5\r>", "?\r>", "OK>")
        var identified = false
        try { ObdProbe.run(port, ObdTrace(), {}, { identified = true }); fail() }
        catch (_: IOException) { }
        assertFalse(identified)
        assertEquals(listOf("ATZ\r", "ATE0\r"), port.sent)
        assertTrue(port.closed)
    }

    @Test fun promptEchoOrErrorCannotPretendToBeAnElm() = runTest {
        for (reply in listOf("ATZ\r>", "?\r>", "OK\r>", "NO DATA\r>", "anything\r>")) {
            val port = Port(reply)
            try {
                ObdProbe.run(port, ObdTrace(), {}, { fail("False identity: $reply") })
                fail("Expected invalid identity")
            } catch (_: ObdIdentityException) { }
            assertTrue(port.closed)
        }
    }

    @Test fun timeoutAndOversizedResponsesReleaseThePort() = runTest {
        val silent = Port()
        try { ObdProbe.run(silent, ObdTrace(), {}, {}); fail() }
        catch (_: kotlinx.coroutines.TimeoutCancellationException) { }
        assertTrue(silent.closed)
        val oversized = Port("X".repeat(4097))
        val trace = ObdTrace()
        try { ObdProbe.run(oversized, trace, {}, {}); fail() }
        catch (_: IOException) { }
        assertTrue(oversized.closed)
        assertTrue(trace.snapshot().contains("RX_LIMIT"))
        assertFalse(trace.snapshot().contains("RX 58"))
    }

    @Test fun cancellationWhileConnectingAlsoClosesThePort() = runTest {
        val entered = CompletableDeferred<Unit>()
        var closed = false
        val port = object : ObdTransport {
            override suspend fun connect() { entered.complete(Unit); awaitCancellation() }
            override suspend fun read(): ByteArray = error("unreachable")
            override suspend fun write(bytes: ByteArray) = error("unreachable")
            override fun close() { closed = true }
        }
        val job = launch { ObdProbe.run(port, ObdTrace(), {}, {}) }
        entered.await(); job.cancel(); job.join()
        assertTrue(closed)
    }

    @Test fun traceIsBoundedAndReportsOmittedEntries() {
        val trace = ObdTrace()
        repeat(1000) { trace.record("RX", byteArrayOf(0, 13, 62)) }
        assertTrue(trace.snapshot().length < 65536)
        assertTrue(trace.snapshot().contains("omitted="))
        assertTrue(trace.snapshot().contains("00 0D 3E"))
        trace.event("socket 00:11:22:33:44:55\nfailed")
        assertFalse(trace.snapshot().contains("00:11:22:33:44:55"))
        assertTrue(trace.snapshot().contains("socket [device] failed"))
    }

    @Test fun ecuProbeExtractsLiveMetricsWhenEcuIsOnline() = runTest {
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "12.5V>",
            "SEARCHING...\r7F 01 78\r41 00 BE 3E B8 11>",
            "41 0C 0F A0>",
            "41 05 78>",
            "41 0D 00>",
            "41 04 80>"
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertTrue(result!!.ecuConnected)
        assertEquals("ELM327 v1.5", result!!.identity)
        assertEquals(12.5f, result!!.metrics.voltage!!, 0.01f)
        assertEquals(1000, result!!.metrics.rpm)
        assertEquals(80, result!!.metrics.coolantTempC)
        assertEquals(0, result!!.metrics.speedKmh)
        assertEquals(50.2f, result!!.metrics.engineLoadPercent!!, 0.1f)
        assertTrue(trace.snapshot().contains("ECU_ONLINE"))
        assertTrue(trace.snapshot().contains("ECU_METRICS"))
        assertTrue(port.closed)
    }

    @Test fun ecuProbeReportsOfflineWhenEcuReturnsNoData() = runTest {
        val port = Port(
            "ATZ\rELM327 v2.1\r>",
            "OK>", "OK>", "OK>", "OK>",
            "12.1V>",
            "SEARCHING...\rNO DATA>"
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertFalse(result!!.ecuConnected)
        assertEquals("ELM327 v2.1", result!!.identity)
        assertEquals(12.1f, result!!.metrics.voltage!!, 0.01f)
        assertEquals(EcuFailureReason.NO_DATA, result!!.failureReason)
        assertTrue(trace.snapshot().contains("ECU_OFFLINE"))
        assertTrue(port.closed)
    }

    @Test fun interruptedCapabilityFrameCannotMarkEcuOnlineOrTriggerPidReads() = runTest {
        val port = Port("ELM327 v1.5>", "OK>", "OK>", "OK>", "OK>", "12.1V>",
            "0: 41 00 BE 3E\rNO DATA\r1: B8 11>")
        lateinit var result: ObdProbeResult
        ObdProbe.run(port, ObdTrace(), queryEcu = true, onResult = { result = it })
        assertFalse(result.ecuConnected)
        assertEquals(EcuFailureReason.NO_DATA, result.failureReason)
        assertEquals("0100\r", port.sent.last())
        assertTrue(port.closed)
    }

    @Test fun ecuProbeHandlesUnableToConnectGracefully() = runTest {
        val port = Port(
            "ATZ\rVGATE v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "11.8V>",
            "UNABLE TO CONNECT>"
        )
        var result: ObdProbeResult? = null
        ObdProbe.run(port, ObdTrace(), queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertFalse(result!!.ecuConnected)
        assertEquals("VGATE v1.5", result!!.identity)
        assertEquals(EcuFailureReason.UNABLE_TO_CONNECT, result!!.failureReason)
        assertTrue(port.closed)
    }

    @Test fun fatalIOExceptionDuringPidQueryAbortsProbeWithoutClaimingEcuConnected() = runTest {
        val port = object : ObdTransport {
            private val replies = ArrayDeque(listOf(
                "ATZ\rELM327 v1.5\r>",
                "OK>", "OK>", "OK>", "OK>",
                "12.5V>",
                "41 00 BE 3E B8 11>"
            ))
            var closed = false
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) {
                if (bytes.toString(Charsets.US_ASCII).startsWith("010C")) {
                    throw IOException("Bluetooth connection dropped")
                }
            }
            override suspend fun read(): ByteArray = replies.removeFirstOrNull()?.toByteArray() ?: awaitCancellation()
            override fun close() { closed = true }
        }
        var result: ObdProbeResult? = null
        try {
            ObdProbe.run(port, ObdTrace(), queryEcu = true, onResult = { result = it })
            fail("Expected IOException on disconnect")
        } catch (_: IOException) { }
        assertNull("Probe must not report ECU connected when connection fails", result)
        assertTrue(port.closed)
    }

    @Test fun capabilityWriteTimeoutIsNotAnEcuResponseTimeout() = runTest {
        for (blockWrite in listOf(true, false)) {
            val replies = Port("ELM327 v1.5>", "OK>", "OK>", "OK>", "OK>", "12.5V>")
            val port = object : ObdTransport by replies {
                override suspend fun write(bytes: ByteArray) {
                    if (blockWrite && bytes.toString(Charsets.US_ASCII) == "0100\r") awaitCancellation()
                    replies.write(bytes)
                }
            }
            val trace = ObdTrace()
            var result: ObdProbeResult? = null
            ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
            assertEquals(if (blockWrite) EcuFailureReason.SEND_TIMEOUT else EcuFailureReason.TIMEOUT, result?.failureReason)
            assertEquals(blockWrite, trace.snapshot().contains("TX_TIMEOUT command=0100"))
            assertTrue(replies.closed)
        }
    }

    @Test fun voltageTimeoutAbortsSessionImmediatelyWithoutQuerying0100() = runTest {
        // 5 setup replies: ATZ, ATE0, ATL0, ATH0, ATSP0. No reply for ATRV.
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>"
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertFalse(result!!.ecuConnected)
        assertEquals(EcuFailureReason.ADAPTER_TIMEOUT, result!!.failureReason)
        assertEquals(listOf("ATZ\r", "ATE0\r", "ATL0\r", "ATH0\r", "ATSP0\r", "ATRV\r"), port.sent)
        assertFalse("Session must not continue to 0100 after ATRV timeout", port.sent.contains("0100\r"))
        assertTrue(trace.snapshot().contains("reason=adapter_timeout"))
        assertTrue(port.closed)
    }

    @Test fun telemetryPidTimeoutTerminatesSessionWithoutQueryingRemainingPids() = runTest {
        // Replies for setup, ATRV, 0100 (supports 0C, 05, 0D, 04).
        // 010C times out (no reply provided for 010C).
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "12.5V>",
            "41 00 BE 3E B8 11>" // Supports 0C, 05, 0D, 04
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertTrue(result!!.ecuConnected)
        assertEquals(EcuFailureReason.TIMEOUT, result!!.failureReason)
        assertEquals(12.5f, result!!.metrics.voltage!!, 0.01f)
        assertNull(result!!.metrics.rpm)
        // Sent commands must contain 010C, but MUST NOT contain 0105, 010D, 0104
        assertTrue(port.sent.contains("010C\r"))
        assertFalse("Must not query 0105 after 010C timeout", port.sent.contains("0105\r"))
        assertFalse("Must not query 010D after 010C timeout", port.sent.contains("010D\r"))
        assertFalse("Must not query 0104 after 010C timeout", port.sent.contains("0104\r"))
        assertTrue(port.closed)
    }

    @Test fun ecuProbeReportsPartialResultWhenPidQueriesFailWithCanError() = runTest {
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "12.5V>",
            "41 00 BE 3E B8 11>", // Supports 0C, 05, 0D, 04
            "CAN ERROR\r>",
            "CAN ERROR\r>",
            "CAN ERROR\r>",
            "CAN ERROR\r>"
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertTrue("ECU was connected during 0100 query", result!!.ecuConnected)
        assertEquals("ELM327 v1.5", result!!.identity)
        assertEquals(12.5f, result!!.metrics.voltage!!, 0.01f)
        assertNull(result!!.metrics.rpm)
        assertNull(result!!.metrics.coolantTempC)
        assertNull(result!!.metrics.speedKmh)
        assertNull(result!!.metrics.engineLoadPercent)
        assertEquals("PID failure reason must be captured", EcuFailureReason.CAN_ERROR, result!!.failureReason)
        assertTrue(port.closed)
    }
}
