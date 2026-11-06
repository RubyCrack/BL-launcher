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
    @Test fun identificationCompletesAndClosesWithoutConsumingUnsolicitedData() = runTest {
        val port = Port("ATZ\rELM327 v2.3\r>", "OK>", "OK>", "OK>", "unsolicited")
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
        for (reply in listOf("ATE0\rOK\r>", "OK\r>", "OK\r>")) fragments.send(reply)
        job.join()
        assertEquals("ELM327 v2.3", identity)
        assertEquals(listOf("ATZ\r", "ATE0\r", "ATL0\r", "ATSP0\r"), sent)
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
        try { ObdProbe.run(oversized, ObdTrace(), {}, {}); fail() }
        catch (_: IOException) { }
        assertTrue(oversized.closed)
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
}
