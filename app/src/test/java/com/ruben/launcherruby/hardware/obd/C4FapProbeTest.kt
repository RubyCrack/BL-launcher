package com.ruben.launcherruby.hardware.obd

import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class C4FapProbeTest {
    private val restoreReplies = List(5) { "OK>" } + "41 00 00 10 00 00>"
    private val dtcReplies = listOf("A6>", "OK>", "7E8 04 43 01 14 35>", "7E8 02 47 00>", "NO DATA>")
    private val manualReplies = restoreReplies + dtcReplies + "OK>"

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
        }), restore = manualReplies)

        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryC4Fap = true) {
            assertTrue(port.closed)
            result = it
        }

        val reading = requireNotNull((result?.c4FapResult as? C4FapResult.Success)?.reading)
        assertTrue(reading.readAtMillis > 0L)
        assertEquals(C4FapReading(true, 226, 224, 4.045, 5, 12, 0x12345), reading.copy(readAtMillis = 0L))
        assertFalse(port.sent.contains("ATRV\r"))
        assertEquals(listOf("ATDPN", "ATSH6A8", "ATCRA688", "ATCAF1", "ATCFC1",
            "ATFCSH6A8", "ATFCSD300000", "ATFCSM1", "21FE", "21CB"),
            port.sent.drop(6).take(10).map(String::trim))
        assertEquals(listOf("ATDPN", "ATH1", "03", "07", "0A", "ATH0"), port.sent.takeLast(6).map(String::trim))
        val reports = trace.diagnosticsSnapshot().dtcs
        assertEquals(listOf("P1435"), reports.first().codes.map { it.code })
        assertEquals(listOf(ObdDtcStatus.OK, ObdDtcStatus.OK, ObdDtcStatus.NO_DATA), reports.map { it.status })
    }

    @Test fun c4FapStopsAtUnknownSoftwareAndRejectsTruncatedRecords() = runTest {
        val unknown = c4FapPort(softwareReference = 0xABCDEF, fap = null, restore = manualReplies)
        val incomplete = c4FapPort(fap = elmRecord(0xCB, IntArray(37)).replace("2:", "3:"), restore = manualReplies)
        val wrongProtocol = c4FapPort(fap = "NO DATA>", protocol = "A8>")
        for (port in listOf(unknown, incomplete, wrongProtocol)) {
            var result: ObdProbeResult? = null
            ObdProbe.run(port, ObdTrace(), queryC4Fap = true) { result = it }
            assertTrue(port.closed)
            assertEquals(true, result?.ecuConnected)
            assertNull(result?.failureReason)
            assertNull((result?.c4FapResult as? C4FapResult.Success)?.reading)
            assertEquals(if (port === unknown) C4FapResult.Unvalidated else C4FapResult.Unavailable, result?.c4FapResult)
        }
        assertEquals(listOf("21FE\r"), unknown.sent.filter { it.startsWith("21") })
        assertEquals(listOf("21FE\r", "21CB\r"), incomplete.sent.filter { it.startsWith("21") })
        assertTrue(listOf(unknown, incomplete).all { "03\r" in it.sent && "ATSH6C1\r" !in it.sent })
        assertEquals("ATDPN\r", wrongProtocol.sent.last())
    }

    @Test fun c4FapTimeoutPreservesTheStandardResult() = runTest {
        val port = c4FapPort(fap = null)
        var result: ObdProbeResult? = null
        ObdProbe.run(port, ObdTrace(), queryC4Fap = true) { result = it }
        assertTrue(port.closed)
        assertEquals(true, result?.ecuConnected)
        assertNull((result?.c4FapResult as? C4FapResult.Success)?.reading)
    }

    @Test fun cancellationDuringFapClosesWithoutPublishingAnyResult() = runTest {
        val port = c4FapPort(fap = null)
        val job = launch {
            ObdProbe.run(port, ObdTrace(), queryC4Fap = true) { fail("Stale result") }
        }
        runCurrent()
        assertEquals("21CB\r", port.sent.last())
        job.cancel()
        job.join()
        assertTrue(port.closed)
    }

    @Test fun liveFapRediscoversTheEcuAndResumesStandardPidsOnTheSameTransport() = runTest {
        val delegate = c4FapPort(fap = elmRecord(0xCB, IntArray(37)),
            restore = List(5) { "OK>" } + listOf("SEARCHING...\r41 00 00 10 00 00>", "41 0C 0E 10>"))
        val port = object : ObdTransport by delegate {
            override suspend fun read(): ByteArray {
                if (delegate.sent.last() == "0100\r" && delegate.sent.contains("ATD\r")) delay(1_500)
                return delegate.read()
            }
        }
        val result = ObdProbe.withSession(port) {
            ObdProbe.exchange(port, null, "0100")
            val result = ObdProbe.readC4FapOnTransport(port, ObdTrace())
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
            result
        }

        assertTrue(result is C4FapResult.Success)
        assertEquals(listOf("ATD", "ATE0", "ATL0", "ATH0", "ATSP0", "0100", "010C"),
            delegate.sent.takeLast(7).map(String::trim))
    }

    @Test fun noDataAndBusyRetryOnceWithoutProbingUnknownOrPendingSoftware() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerRevision = 1))
        for (reply in listOf("NO DATA", "7F 21 21", "7F 21 78", "7F 21 12", "61 FE 00")) {
            val state = C4FapState(adapter, power, elapsedMs = { testScheduler.currentTime }) { adapter.value }
            val result = C4FapProbe.read { command ->
                when (command) {
                    "ATDPN" -> "A6"
                    "21FE" -> reply
                    else -> { check(command.startsWith("AT")); "OK" }
                }
            }
            state.publish("ELM", 1, result, automatic = true)
            advanceTimeBy(29_999)
            assertFalse(state.canReadAutomatically("ELM", 1))
            advanceTimeBy(1)
            assertEquals(reply == "NO DATA" || reply == "7F 21 21", state.canReadAutomatically("ELM", 1))
            state.publish("ELM", 1, result, automatic = true)
            advanceTimeBy(30_000)
            assertFalse(state.canReadAutomatically("ELM", 1))
        }
    }

    @Test fun c0IdentitySelectsKnownLayoutAndBlocksConflictingSoftware() = runTest {
        for (reference in listOf(0x672516, 0xABCDEF)) {
            val identity = c4FapPort(null, reference).responses.last()
            val replies = ArrayDeque(listOf("6") + List(7) { "OK" } + listOf(
                "7F 21 11", "OK", "OK", "?", "C1", "50 C0", identity
            ))
            val commands = mutableListOf<String>()
            val result = C4FapProbe.read { command ->
                commands += command
                when (command) {
                    "21CB" -> elmRecord(0xCB, IntArray(37).apply { this[29] = 123 })
                    "82" -> "C2"
                    else -> replies.removeFirst()
                }
            }
            assertEquals("82", commands.last())
            assertFalse("21CB8001" in commands)
            if (reference == 0x672516) {
                val reading = (result as C4FapResult.Success).reading
                assertEquals(C4FapFormat.PSA_RE, reading.format)
                assertEquals(123, reading.distanceSinceRegenerationKm)
            } else {
                assertEquals(C4FapResult.Unvalidated, result)
                assertFalse("21CB" in commands)
            }
        }
    }

    @Test fun knownCanIdentityStillAllowsProvisionalBr2WhenShortCommandIsUnsupported() = runTest {
        val identity = listOf(
            "688 10 1A 61 FE 00 00 00 00", "688 21 03 00 00 00 00 00 00",
            "688 22 00 00 00 00 00 00 00", "688 23 00 00 00 67 25 16"
        ).joinToString("\r")
        val replies = ArrayDeque(listOf("6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "OK", "68801C1", "6880250C0", identity,
            "688037F2131", br2BenchFrames.joinToString("\r"), "68801C2"
        ))
        val commands = mutableListOf<String>()
        val result = C4FapProbe.read { command ->
            commands += command
            replies.removeFirst()
        }
        assertEquals(listOf("21FE", "21CB", "21CB8001", "82"), commands.takeLast(4))
        assertEquals("Provisional", result.diagnosticLabel)
    }

    // 2026-12-28 C4 B7, including the BLE split inside the fourth CAN frame.
    private val v9Record = listOf(
        "688 10 27 61 FF 00 00 00 00 \r688 21 00 00 02 00 00 04 A2 \r688 22 60 00 1B F8 00 00 03 \r688 23 FC 03 ",
        "92 00 03 FF FF \r688 24 00 06 02 00 6C 02 A2 \r688 25 00 48 03 52 60 \r", "\r>"
    )

    private val v9Start = listOf("A6>", *Array(7) { "OK>" }, "7F 21 11 \r", "\r>", "OK>", "OK>", "OK>",
        "688 03 C1 D0 8F \r", "\r>", "688 02 50 C0 \r", "\r>",
        "688 10 1A 61 FE 88 7B 00 00 \r688 21 03 41 0F 02 0C 09 04 \r688 22 B3 01 0F 02 0C FE 02 \r688 23 00 00 ",
        "01 77 80 44 \r", "\r>", "688 03 7F 21 12 \r", "\r>")

    // Synthetic KWP and EOBD replies after the captured record.
    private val v9Manual = listOf("688 05 57 01 14 34 27>", "688 01 C2>") + restoreReplies + dtcReplies +
        List(7) { "OK>" } + listOf("601 02 50 C0>", "601 07 61 D7 96 85 74 97 80>", "601 03 61 D4 59>",
            "601 02 57 00>", "601 02 50 81>") + restoreReplies

    @Test fun v9FfExtractsIndependentUnsignedFieldsAndOnlyTheRegenerationBit() {
        // Synthetic payload to exercise offsets and limits, without assigning ECU semantics to the values.
        val data = IntArray(37).apply {
            this[9] = 0x12
            this[10] = 0x34
            this[11] = 0xFE
            this[12] = 0x80
            this[13] = 0xAB
            this[14] = 0xCD
            this[15] = 0x12
            this[16] = 0x34
            this[18] = 5
            this[20] = 4
            this[28] = 0xFF
            this[29] = 0xFF
            this[30] = 0x80
        }
        fun reply(bytes: List<Int>): String {
            val payload = listOf(0x61, 0xFF) + bytes
            val first = listOf(0x10, payload.size) + payload.take(6)
            val consecutive = payload.drop(6).chunked(7).mapIndexed { index, chunk -> listOf(0x21 + index) + chunk }
            return (listOf(first) + consecutive).joinToString("\n") { frame ->
                frame.joinToString(" ") { "%02X".format(it) }
            }
        }
        fun decode(bytes: List<Int>) = C4FapDecoder.reading(reply(bytes), headers = true, br2 = true,
            c0Identity = C4FapDecoder.Identity.B7_V9)

        data[27] = 0x01
        val reading = requireNotNull(decode(data.toList()))
        assertEquals(C4FapReading(false, 0xFFFF, 0x8000, 4.660, 0x1234, 0xFE, 0x80ABCD,
            format = C4FapFormat.BR2_C0_FF_PROVISIONAL, additive = C4FapAdditive(4, 5, true)), reading)
        data[27] = 0x04
        assertEquals(reading.copy(regenerationActive = true, additive = C4FapAdditive(4, 5, false)), decode(data.toList()))
        assertNull(decode(data.dropLast(1)))
        assertNull(decode(data.toList() + 0))
        assertNull(C4FapDecoder.reading(reply(data.toList()), headers = true, br2 = true,
            c0Identity = C4FapDecoder.Identity.B7))
    }

    @Test fun capturedB7V9UsesFullPsaOffsetsAndRestoresLivePids() = runTest {
        for (manual in listOf(false, true)) {
            val tail = if (manual) v9Manual else listOf("688 01 C2>") + restoreReplies
            val port = Port(*(v9Start + v9Record + tail + "41 0C 0E 10>").toTypedArray())
            val trace = ObdTrace(maxLines = 300)
            val result = ObdProbe.readC4FapOnTransport(port, trace, manual, wallClockMs = {
                when (port.sent.last().trim()) {
                    "21CB8001" -> 1_000L
                    "21D4" -> 2_000L
                    else -> 3_000L
                }
            })
            val reading = (result as C4FapResult.Success).reading
            assertEquals(C4FapReading(false, 108, 674, 1.186, 0, 96, 7160, readAtMillis = 1_000L,
                format = C4FapFormat.BR2_C0_FF_PROVISIONAL, additive = C4FapAdditive(914, 1020, false)), reading)
            assertEquals("Provisional", result.diagnosticLabel)
            assertTrue(trace.snapshot().contains("command=21CB8001 status=complete format=BR2_C0_FF_PROVISIONAL"))
            val reports = trace.diagnosticsSnapshot()
            if (manual) {
                assertEquals(listOf("17", "03", "07", "0A"), reports.dtcs.map { it.mode })
                assertEquals("688", reports.dtcs.first().source)
                assertEquals(ObdDtcCode("P1434", 0x27), reports.dtcs.first().codes.single())
                assertEquals(89, reports.eolys?.percent)
                assertEquals(2_000L, reports.eolys?.readAtMillis)
                assertEquals("601", reports.eolys?.faults?.source)
                assertTrue(trace.snapshot().contains("FAP_RAW command=21FE reply=688"))
                assertEquals(listOf("17FF00", "82", "ATD", "ATE0", "ATL0", "ATH0", "ATSP0", "0100",
                    "ATDPN", "ATH1", "03", "07", "0A", "ATSH6C1", "ATCRA601", "ATCAF1", "ATCFC1",
                    "ATFCSH6C1", "ATFCSD300000", "ATFCSM1", "10C0", "21D7", "21D4", "17FF00", "1081"),
                    port.sent.map(String::trim).dropWhile { it != "17FF00" }.dropLast(6))
            } else {
                assertTrue(reports.dtcs.isEmpty())
                assertNull(reports.eolys)
                assertTrue(port.sent.none { it in listOf("17FF00\r", "ATSH6C1\r", "03\r") })
            }
            assertEquals(listOf("ATD", "ATE0", "ATL0", "ATH0", "ATSP0", "0100"), port.sent.takeLast(6).map(String::trim))
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
        }
    }

    @Test fun missingFapRecordDoesNotBlockIdentifiedV9FaultAndPumpReads() = runTest {
        val port = Port(*(v9Start + "NO DATA>" + v9Manual).toTypedArray())
        val trace = ObdTrace()
        assertEquals(C4FapResult.Transient, ObdProbe.readC4FapOnTransport(port, trace, manual = true))
        assertTrue(port.sent.none { it.startsWith("22") })
        assertEquals(89, trace.diagnosticsSnapshot().eolys?.percent)
    }

    @Test fun rejectedAth1SkipsAth0AndEolysProbeInManualDiagnostics() = runTest {
        val port = Port(*(v9Start + v9Record + "688 05 57 01 14 34 27>" + "688 01 C2>" + restoreReplies + "A6>" + "?>").toTypedArray())
        val trace = ObdTrace()
        val result = ObdProbe.readC4FapOnTransport(port, trace, manual = true)
        assertTrue(result is C4FapResult.Success)
        assertEquals(listOf("ATDPN", "ATH1"), port.sent.takeLast(2).map(String::trim))
        assertFalse("ATH0\r" in port.sent.takeLast(2))
        assertFalse("ATSH6C1\r" in port.sent)
        assertNull(trace.diagnosticsSnapshot().eolys)
    }

    @Test fun missingPumpFaultPromptPreservesLevelAndEngineFaultsWithoutMoreWrites() = runTest {
        val port = Port(*(v9Start + v9Record + v9Manual.takeWhile { it != "601 02 57 00>" } + "601 02").toTypedArray())
        val trace = ObdTrace()
        val failure = runCatching { ObdProbe.readC4FapOnTransport(port, trace, manual = true) }
        assertTrue(failure.exceptionOrNull() is TimeoutCancellationException)
        assertEquals("17FF00\r", port.sent.last())
        val reports = trace.diagnosticsSnapshot()
        assertEquals(89, reports.eolys?.percent)
        assertNull(reports.eolys?.faults)
        assertEquals(4, reports.dtcs.size)
        assertTrue(trace.snapshot().contains("EOLYS_INCOMPLETE command=17FF00 reply=601 02"))
    }

    @Test fun missingPumpSessionPromptKeepsExclusiveFapAndMarksPumpAsAttempted() = runTest {
        val startup = listOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "41 00 00 10 00 00>")
        val port = Port(*(startup + v9Start + v9Record + v9Manual.takeWhile { it != "601 02 50 C0>" }).toTypedArray())
        val trace = ObdTrace(maxLines = 300)
        var outcome: C4FapResult? = null
        ObdProbe.run(port, trace, queryC4Fap = true) { outcome = it.c4FapResult }
        assertTrue(port.closed)
        assertEquals("10C0\r", port.sent.last())
        assertTrue(outcome is C4FapResult.Success)
        assertEquals(ObdDtcStatus.NO_DATA, trace.diagnosticsSnapshot().eolys?.status)
        assertTrue(trace.snapshot().contains("EOLYS_INCOMPLETE command=10C0"))
    }

    @Test fun echoedAtRepliesAndUnvalidatedResultSurviveSubsequentFailures() = runTest {
        val echoed = listOf("ATDPN\rA6>") + List(7) { "OK>" } + listOf("7F 21 11>", "OK>", "OK>", "ATH1\rOK>",
            "688 03 C1 D0 8F>", "688 02 50 C0>",
            "688 10 1A 61 FE 88 7B 00 00 \r688 21 03 41 0F 02 0C 09 04 \r688 22 B3 01 0F 02 0C FE 02 \r688 23 00 00 01 99 99 99>")
        val port = Port(*echoed.toTypedArray())
        val trace = ObdTrace()
        var decoded: C4FapResult? = null
        val failure = runCatching { ObdProbe.readC4FapOnTransport(port, trace, manual = true) { decoded = it } }
        assertTrue(failure.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(C4FapResult.Unvalidated, decoded)
    }

    @Test fun ffRecordRequiresTheObservedSoftwareRequestAndExactLength() {
        val raw = v9Record.joinToString("").substringBefore('>').replace("688 ", "")
        val v9 = C4FapDecoder.Identity.B7_V9
        assertEquals(true, C4FapDecoder.reading(raw.replace("06 02 00", "06 03 00"), true, true, v9)?.additive?.minimumReached)
        assertNull(C4FapDecoder.reading(raw, true, true, null))
        assertNull(C4FapDecoder.reading(raw, true, true, C4FapDecoder.Identity.B7))
        assertNull(C4FapDecoder.reading(raw, true, false, v9))
        assertNull(C4FapDecoder.reading(raw.replace("10 27", "10 26"), true, true, v9))
        assertNull(C4FapDecoder.reading(raw.substringBefore("25 00"), true, true, v9))
        assertNull(C4FapDecoder.reading(raw.replace("23 FC", "24 FC"), true, true, v9))
        val badVolume = raw.replace("FC 03 92", "FC FF FF")
        assertNull(requireNotNull(C4FapDecoder.reading(badVolume, true, true, v9)).additive)
    }

    private fun br2Port(
        vararg extra: String,
        record: String = br2BenchFrames.joinToString("\r", postfix = ">")
    ) = Port(
        "ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "41 00 00 10 00 00>",
        "A6>", "OK>", "OK>", "OK>", "OK>", "OK>", "OK>", "OK>", "7F 21 11>",
        "OK>", "OK>", "OK>", "68803C1E98F>", "6880250C0>", "688037F2111>",
        record, *extra
    )

    @Test fun movementWhileQueuedRejectsManualReadWithoutInterruptingTheOpenSession() = runTest {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(MutableStateFlow("ELM"), power) { "ELM" }
        val port = Port("41 0C 0E 10>")
        val signals = com.ruben.launcherruby.core.safety.DrivingActionSignals
        var failure: Throwable? = null
        val refresh = launch {
            failure = runCatching { fap.requestRead("ELM", 1, ObdTrace()) }.exceptionOrNull()
        }
        runCurrent()
        mockkObject(signals)
        try {
            every { signals.currentState(1000L) } returns com.ruben.launcherruby.core.safety.DrivingState.MOVING
            assertFalse(ObdDashboardTelemetry.readPendingFap(port, "ELM", fap, power, clockMs = { 1000L }) {
                fail("A blocked request must never enter READING_FAP")
            })
            refresh.join()
            assertTrue(failure is ObdDashboardTelemetry.ManualReadBlocked)
            assertNull(fap.current())
            assertTrue(port.sent.isEmpty())
            assertFalse(port.closed)
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
        } finally {
            unmockkObject(signals)
        }
    }

    @Test fun manualRefreshUsesOpenTransportEvenWithCachedReadingAndResumesRpm() = runTest {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(MutableStateFlow("ELM"), power) { "ELM" }
        fap.publish("ELM", 1, C4FapResult.Success(C4FapReading(false, 0, 0, 0.0, 0, 0, 0)))
        val trace = ObdTrace()
        val port = br2Port("68801C2>", *manualReplies.toTypedArray(), "41 0C 0E 10>")
        ObdProbe.withSession(port) {
            ObdProbe.exchange(port, null, "0100")
            val refresh = launch { fap.requestRead("ELM", 1, trace) }
            runCurrent()
            assertTrue(ObdDashboardTelemetry.readPendingFap(port, "ELM", fap, power,
                publishContext = kotlin.coroutines.EmptyCoroutineContext, clockMs = { 0L }) {})
            refresh.join()
            assertFalse(refresh.isCancelled)
            assertFalse(port.closed)
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
        }
        assertEquals(1, port.sent.count { it == "ATZ\r" })
        val snapshot = requireNotNull(fap.current())
        assertEquals(100, snapshot.lastReading?.distanceSinceRegenerationKm)
        assertEquals(listOf("03", "07", "0A"), snapshot.diagnostics?.dtcs?.map { it.mode })
        fap.publish("ELM", 1, C4FapResult.Unavailable, automatic = true)
        assertSame(snapshot.diagnostics, fap.current()?.diagnostics)
        power.value = McuState(powerRevision = 2)
        fap.publish("ELM", 2, C4FapResult.Unavailable, automatic = true)
        assertNull(fap.current()?.diagnostics)
        assertTrue(port.sent.none { it.startsWith("22") })
        assertTrue(trace.snapshot().contains("FAP_RESULT result=Provisional"))
    }

    @Test fun automaticReadRecordsCommandsWhileManualTraceStaysLocal() = runTest {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(MutableStateFlow("ELM"), power) { "ELM" }
        val events = mutableListOf<String>()
        val trace = ObdTrace()
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "recording"
            every { ObdDiagnosticRecording.log("recording", any(), any()) } answers { events += secondArg<String>() }
            for (manual in listOf(false, true)) {
                events.clear()
                val port = br2Port("68801C2>", *(if (manual) manualReplies else restoreReplies).toTypedArray())
                ObdProbe.withSession(port) {
                    ObdProbe.exchange(port, null, "0100")
                    val refresh = if (manual) launch { fap.requestRead("ELM", 1, trace) } else null
                    runCurrent()
                    assertTrue(ObdDashboardTelemetry.readPendingFap(port, "ELM", fap, power,
                        publishContext = kotlin.coroutines.EmptyCoroutineContext, clockMs = { 0L }) {})
                    refresh?.join()
                }
                assertEquals(!manual, events.any { it.startsWith("OBD_FAP ") && it.contains("TX_ATTEMPT 21CB8001") })
                assertEquals(!manual, events.any { it.startsWith("OBD_FAP ") && it.contains(" RX ") })
                assertEquals(!manual, events.any { it.startsWith("OBD_FAP ") && it.contains("C4_FAP_REPLY") })
                assertTrue(events.any { it.startsWith("OBD_FAP_RESULT result=Provisional") })
                val snapshot = events.single { it.startsWith("OBD_FAP_SNAPSHOT ") }
                assertTrue(snapshot.contains("source=attempt"))
                assertTrue(snapshot.contains("readingSource=attempt"))
                assertEquals(manual, "03\r" in port.sent)
                assertTrue(events.none { "P1435" in it || "TX_ATTEMPT 03" in it })
            }
            assertTrue(trace.snapshot().contains("TX_ATTEMPT 21CB8001"))
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun recorderGetsEachAcceptedAttemptWithTheFapAndEolysSources() {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(MutableStateFlow("ELM"), power, elapsedMs = { 0L }) { "ELM" }
        val reading = C4FapReading(false, 108, 674, 1.186, 0, 96, 7_160,
            format = C4FapFormat.BR2_C0_FF_PROVISIONAL, additive = C4FapAdditive(914, 1020, false))
        val trace = ObdTrace().apply { setEolys(C4EolysReport("9685749780", 89, ObdDtcStatus.OK)) }
        val first = mutableListOf<String>()
        val second = mutableListOf<String>()
        var recording: String? = "first"
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } answers { recording }
            every { ObdDiagnosticRecording.log("first", any(), useReservedCapacity = true) } answers { first += secondArg<String>() }
            every { ObdDiagnosticRecording.log("second", any(), useReservedCapacity = true) } answers { second += secondArg<String>() }
            assertTrue(fap.publish("ELM", 1, C4FapResult.Transient, automatic = true))
            assertTrue(fap.publish("ELM", 1, C4FapResult.TimedOut, automatic = true))
            recording = null
            assertTrue(fap.publish("ELM", 1, C4FapResult.Unavailable))
            recording = "second"
            assertTrue(fap.publish("ELM", 1, C4FapResult.Success(reading), trace = trace))
            assertTrue(fap.publish("ELM", 1, C4FapResult.TimedOut, automatic = true))
            assertFalse(fap.publish("ELM", 0, C4FapResult.Success(reading)))
            assertFalse(fap.publish("OTHER", 1, C4FapResult.Success(reading)))

            assertEquals(2, first.size)
            assertTrue(first[0].startsWith("OBD_FAP_SNAPSHOT result=Transient "))
            assertTrue(first[1].startsWith("OBD_FAP_SNAPSHOT result=TimedOut "))
            assertTrue(first.all { it.contains("readingSource=none readingAgeMs=--") })
            assertEquals(2, second.size)
            val (fresh, retained) = second
            assertTrue(fresh.startsWith("OBD_FAP_SNAPSHOT result=Provisional "))
            assertTrue(retained.startsWith("OBD_FAP_SNAPSHOT result=TimedOut "))
            assertTrue(fresh.contains("readingSource=attempt"))
            assertTrue(retained.contains("readingSource=cache"))
            assertTrue(fresh.contains("eolysSource=attempt"))
            assertTrue(retained.contains("eolysSource=cache"))
            for (event in second) {
                assertTrue(event.contains("additiveRemainingMl=914 additiveCapacityMl=1020 additiveMinimumReached=false"))
                assertTrue(event.contains("eolysStatus=OK eolysPercent=89"))
                assertFalse(event.contains("9685749780"))
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun manualReaderGetsTheTransportFailureAndKeepsTheDecodedReading() = runTest {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(MutableStateFlow("ELM"), power) { "ELM" }
        val trace = ObdTrace()
        // EOF during 82, after a usable 21CB8001 reply.
        val port = br2Port("")
        var manualFailure: Throwable? = null
        val readFailure = runCatching {
            ObdProbe.withSession(port) {
                ObdProbe.exchange(port, null, "0100")
                val refresh = launch { manualFailure = runCatching { fap.requestRead("ELM", 1, trace) }.exceptionOrNull() }
                runCurrent()
                try {
                    ObdDashboardTelemetry.readPendingFap(port, "ELM", fap, power,
                        publishContext = kotlin.coroutines.EmptyCoroutineContext, clockMs = { 0L }) {}
                } finally {
                    refresh.join()
                    assertFalse(refresh.isCancelled)
                }
            }
        }.exceptionOrNull()
        assertTrue(readFailure is IOException)
        assertSame(readFailure, manualFailure)
        assertEquals("82\r", port.sent.last())
        assertTrue(port.closed)
        assertEquals("Provisional", fap.current()?.result?.diagnosticLabel)
    }

    @Test fun cancelledAndStaleRequestsCannotRunOnAnotherConnection() = runTest {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(MutableStateFlow("ELM"), power) { "ELM" }
        val refresh = launch { fap.requestRead("ELM", 1, ObdTrace()) }
        runCurrent()
        refresh.cancel()
        refresh.join()
        assertNull(fap.takeRequest("ELM", 1))
        var failure: Throwable? = null
        val stale = launch { failure = runCatching { fap.requestRead("ELM", 1, ObdTrace()) }.exceptionOrNull() }
        runCurrent()
        power.value = McuState(powerRevision = 2)
        assertNull(fap.takeRequest("ELM", 2))
        stale.join()
        assertFalse(stale.isCancelled)
        assertTrue(failure is IOException)
    }

    @Test fun additionalDidRequiresMatchingSourceLengthAndIdentifier() {
        for (invalid in listOf("7E80562D5200011", "6880462D5200011", "6880562D5260011",
            "6880562D52000", "688037F2231", "6880562D5200011\r6880562D5200012")) {
            assertNull(C4FapDecoder.diagnosticValue("22D520", invalid, headers = true))
        }
        assertEquals("00 11", C4FapDecoder.diagnosticValue("22D520", "62 D5 20 00 11", false))
        assertEquals("01", C4FapDecoder.diagnosticValue("22D528", "688 04 62 D5 28 01 00 00 00", true))
    }

    @Test fun missingStopPromptClosesWithoutResetAndPreservesReadingOnce() = runTest {
        val port = br2Port()
        val results = mutableListOf<C4FapResult>()
        val failure = runCatching {
            ObdProbe.withSession(port) {
                ObdProbe.exchange(port, null, "0100")
                ObdProbe.readC4FapOnTransport(port, null) { results += it }
            }
        }
        assertTrue(failure.exceptionOrNull() is TimeoutCancellationException)
        assertTrue(port.closed)
        assertEquals("82\r", port.sent.last())
        assertEquals("Provisional", results.single().diagnosticLabel)
    }

    @Test fun manualDiagnosticTimeoutStopsAllWritesAndKeepsPartialEvidence() = runTest {
        val port = br2Port("NO DATA>", "6880462F180AA>", "688037F2278", record = "NO DATA>")
        val trace = ObdTrace()
        var outcome: C4FapResult? = null
        ObdProbe.run(port, trace, queryC4Fap = true) { outcome = it.c4FapResult }
        assertTrue(port.closed)
        assertEquals("22F187\r", port.sent.last())
        assertTrue(trace.snapshot().contains("FAP_RAW command=22F180 reply=6880462F180AA"))
        assertTrue(trace.snapshot().contains("FAP_INCOMPLETE command=22F187 reply=688037F2278"))
        assertTrue(trace.snapshot().contains("C4_FAP_TIMEOUT"))
        assertEquals(C4FapResult.TimedOut, outcome)
    }

    @Test fun manualNoDataExportsDirectFapDidsWithoutApplyingAnyScale() = runTest {
        val trace = ObdTrace()
        val result = C4FapProbe.read(probeUds = true, trace = trace) { command ->
            when (command) {
                "ATDPN" -> "A6"
                "21FE", "81" -> "NO DATA"
                "22D526" -> "6880562D5260100"
                else -> if (command.startsWith("AT")) "OK" else "NO DATA"
            }
        }
        assertEquals(C4FapResult.Transient, result)
        val export = trace.snapshot()
        val values = trace.diagnosticsSnapshot().diagnosticValues
        trace.putFapValue("22D526", "00 00")
        assertEquals(mapOf("22D526" to "01 00"), values)
        assertTrue(export.contains("session=direct units=raw"))
        assertTrue(export.contains("command=22D526 reply=6880562D5260100"))
        for (cmd in listOf("22D520", "22D530", "22D57F")) assertTrue(export.contains("command=$cmd"))
    }

    private val br2BenchFrames = listOf(
        "688102761CB00000000", "68821000004D21A0102", "6882203000D00000000",
        "6882300000000000004", "6882400640190000000", "688250000000000"
    )

    @Test fun br2FallbackPublishesTheBenchVectorAndResumesLivePids() = runTest {
        val port = br2Port(
            "68801C2>", "OK>", "OK>", "OK>", "OK>", "OK>", "41 00 00 10 00 00>", "41 0C 0E 10>")
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(adapter, power) { adapter.value }

        ObdProbe.withSession(port) {
            ObdProbe.exchange(port, null, "0100")
            assertTrue(ObdDashboardTelemetry.readPendingFap(
                port, "ELM", fap, power, publishContext = kotlin.coroutines.EmptyCoroutineContext
            ) {})
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
        }

        assertEquals(listOf("21FE", "ATAL", "ATST64", "ATH1", "81", "10C0", "21FE", "21CB8001", "82", "ATD", "ATE0", "ATL0", "ATH0",
            "ATSP0", "0100", "010C"), port.sent.takeLast(16).map(String::trim))
        val snapshot = requireNotNull(fap.current())
        assertEquals(C4FapReading(true, 100, 400, 1.234, 13, 26, 66051,
            format = C4FapFormat.BR2_C0_PROVISIONAL), snapshot.lastReading?.copy(readAtMillis = 0))
        assertEquals("Provisional", snapshot.result.diagnosticLabel)
        assertTrue(ObdDiagnosticRecording.fapSnapshotLine(snapshot).contains("result=Provisional"))
        assertTrue(ObdDiagnosticRecording.fapSnapshotLine(snapshot).contains("format=BR2_C0_PROVISIONAL"))
        assertFalse(fap.canReadAutomatically("ELM", 1))
    }

    @Test fun br2FallbackKeepsHeaderlessSupportWhenTheAdapterRejectsAth1() = runTest {
        val vector = "7F 21 78\r027\r0: 61 CB 00 00 00 00\r1: 00 00 04 D2 1A 01 02\r" +
            "2: 03 00 0D 00 00 00 00\r3: 00 00 00 00 00 00 04\r" +
            "4: 00 64 01 90 00 00 00\r5: 00 00 00 00 00>"
        val responses = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 78\r7F 21 11>", "OK", "OK", "?>",
            "03 C1 E9 8F 00 00 00 00>",
            "02 50 C0 00 00 00 00 00>", "7F 21 11",
            vector,
            "01 C2 00 00 00 00 00 00>"
        ))
        val result = C4FapProbe.read { responses.removeFirst() }
        val success = result as C4FapResult.Success
        assertEquals("Provisional", success.diagnosticLabel)
        assertEquals(C4FapReading(true, 100, 400, 1.234, 13, 26, 66051,
            format = C4FapFormat.BR2_C0_PROVISIONAL), success.reading)
    }

    @Test fun br2FallbackRejectsMissingWrongSourceAndOutOfOrderCanFrames() = runTest {
        val cases = listOf(
            br2BenchFrames.dropLast(1),
            br2BenchFrames.mapIndexed { index, frame -> if (index == 3) frame.replaceFirst("688", "7E8") else frame },
            br2BenchFrames.take(2) + br2BenchFrames[3] + br2BenchFrames[2] + br2BenchFrames.drop(4)
        )
        for (frames in cases) {
            val sent = mutableListOf<String>()
            val trace = ObdTrace()
            val responses = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
                "7F 21 11", "OK", "OK", "OK", "688 03 C1 E9 8F", "688 02 50 C0", "688 03 7F 21 11",
                (listOf("688 03 7F 21 78") + frames).joinToString("\r"), "688 01 C2"
            ))
            assertEquals(C4FapResult.Unavailable, C4FapProbe.read(trace = trace) { command ->
                sent += command
                responses.removeFirst()
            })
            assertEquals("82", sent.last())
            assertTrue(trace.snapshot().contains("command=21CB8001 status=invalid_multiframe"))
        }
    }

    @Test fun br2FallbackClosesTheSessionOnRejectedOrIncompleteReads() = runTest {
        val cases = listOf(
            listOf("7F 10 12", "C2") to listOf("81", "10C0", "82"),
            listOf("50 C0", "7F 21 11", "NO DATA", "C2") to listOf("81", "10C0", "21FE", "21CB8001", "82"),
            listOf("50 C0", "7F 21 11", "027\r0: 61 CB 00 00 00 00", "C2") to listOf("81", "10C0", "21FE", "21CB8001", "82")
        )
        for ((replies, expected) in cases) {
            val sent = mutableListOf<String>()
            val responses = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf("7F 21 11", "OK", "OK", "?", "C1") + replies)
            val result = C4FapProbe.read(probeUds = false) { command ->
                sent += command
                responses.removeFirst()
            }
            assertEquals(expected, sent.drop(12))
            assertEquals(if ("NO DATA" in replies) C4FapResult.Transient else C4FapResult.Unavailable, result)
        }
    }

    @Test fun br2FallbackAcceptsDynamicLengthPayloadAndKeepsReadingWhenCloseFails() = runTest {
        val shortFrames = listOf(
            "688101F61CB00000000", "68821000004D21A0102", "6882203000D00000000",
            "6882300000000000004", "6882400640190"
        )
        val trace = ObdTrace()
        val responses = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "OK", "688 03 C1 E9 8F", "688 02 50 C0", "688 03 7F 21 11",
            shortFrames.joinToString("\r"), "NO DATA"
        ))
        val result = C4FapProbe.read(trace = trace) { responses.removeFirst() }
        val success = result as C4FapResult.Success
        assertEquals(C4FapReading(true, 100, 400, 1.234, 13, 26, 66051,
            format = C4FapFormat.BR2_C0_PROVISIONAL), success.reading)
        assertTrue(trace.snapshot().contains("command=21CB8001 status=complete format=BR2_C0_PROVISIONAL"))
        assertTrue(trace.snapshot().contains("command=82 status=no_data"))
    }

    @Test fun br2FallbackManualProbeQueriesIdentityAndUdsWhenBr2Fails() = runTest {
        val sentInSession = mutableListOf<String>()
        val inSessionReplies = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "?", "C1", "50 C0", "7F 21 11", "NO DATA",
            "7F 21 12", "62 F1 80 AA", "62 F1 87 BB", "62 F1 94 CC",
            "62 D5 26 01 00", "62 D5 19 02 00", "NO DATA", "NO DATA", "NO DATA", "NO DATA", "C2"
        ))
        assertEquals(C4FapResult.Transient, C4FapProbe.read(probeUds = true) { command ->
            sentInSession += command
            inSessionReplies.removeFirst()
        })
        assertEquals(
            listOf("81", "10C0", "21FE", "21CB8001", "21CB", "22F180", "22F187", "22F194", "22D526", "22D519", "22D52F", "22D525", "22D521", "22D528", "82"),
            sentInSession.drop(12)
        )

        val sentAfterStartFail = mutableListOf<String>()
        val startFailReplies = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "?", "7F 81 11",
            "62 F1 80 AA", "62 F1 87 BB", "62 F1 94 CC", "62 D5 26 01 00", "62 D5 19 02 00"
        ))
        assertEquals(C4FapResult.Unavailable, C4FapProbe.read(probeUds = true) { command ->
            sentAfterStartFail += command
            startFailReplies.removeFirstOrNull() ?: "NO DATA"
        })
        assertEquals(
            listOf("81", "22F180", "22F187", "22F194", "22D526", "22D519", "22D52F",
                "22D520", "22D530", "22D57F", "22D525", "22D521", "22D528"),
            sentAfterStartFail.drop(12)
        )
    }

    @Test fun shortReverseClosesAnInterruptedFapAndLeavesItEligible() = verifyReverseInterruptsFap(manual = false)

    @Test fun shortReverseReportsTheInterruptionToTheManualReader() = verifyReverseInterruptsFap(manual = true)

    private fun verifyReverseInterruptsFap(manual: Boolean) = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(adapter, power) { adapter.value }
        val port = c4FapPort(fap = null)
        var manualFailure: Throwable? = null
        val refresh = if (manual) launch {
            manualFailure = runCatching { fap.requestRead("ELM", 1, ObdTrace()) }.exceptionOrNull()
        } else null
        runCurrent()
        var failure: Throwable? = null
        val job = launch {
            failure = runCatching {
                ObdProbe.withSession(port) {
                    ObdProbe.exchange(port, null, "0100")
                    ObdDashboardTelemetry.readPendingFap(port, "ELM", fap, power, clockMs = { 0L }) {}
                    ObdProbe.exchange(port, null, "010C")
                }
            }.exceptionOrNull()
        }
        runCurrent()
        assertEquals("21CB\r", port.sent.last())

        power.value = power.value.copy(reverseActive = true)
        runCurrent()
        assertTrue(job.isCompleted)
        assertTrue(failure is IOException)
        if (refresh != null) {
            assertTrue(refresh.isCompleted)
            assertFalse(refresh.isCancelled)
            assertSame(failure, manualFailure)
        }
        assertTrue(port.closed)
        assertFalse(port.sent.contains("010C\r"))
        assertNull(fap.current())

        power.value = power.value.copy(reverseActive = false)
        assertTrue(fap.canReadAutomatically("ELM", 1))
    }

    @Test fun readAutomaticFapPublishesUnavailableOnIoFailureWithoutBlockingSameCycle() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true, powerRevision = 1))
        val fap = C4FapState(adapter, power) { adapter.value }
        val failingPort = object : ObdTransport {
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) { throw IOException("bus dropped") }
            override suspend fun read(): ByteArray = awaitCancellation()
            override fun close() = Unit
        }
        val failed = runCatching {
            ObdDashboardTelemetry.readPendingFap(
                failingPort, "ELM", fap, power,
                publishContext = kotlin.coroutines.EmptyCoroutineContext
            ) {}
        }
        assertTrue(failed.isFailure)
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(C4FapResult.Unavailable, fap.current()?.result)
        assertFalse(fap.canReadAutomatically("ELM", 1))

        val timeoutFap = C4FapState(adapter, power, elapsedMs = { testScheduler.currentTime }) { adapter.value }
        val writeTimedOut = runCatching {
            ObdDashboardTelemetry.readPendingFap(
                object : ObdTransport {
                    override suspend fun connect() = Unit
                    override suspend fun write(bytes: ByteArray) = awaitCancellation()
                    override suspend fun read(): ByteArray = awaitCancellation()
                    override fun close() = Unit
                },
                "ELM", timeoutFap, power,
                publishContext = kotlin.coroutines.EmptyCoroutineContext
            ) {}
        }
        assertTrue(writeTimedOut.exceptionOrNull() is ObdWriteTimeoutException)
        assertEquals(C4FapResult.TimedOut, timeoutFap.current()?.result)
        assertFalse(timeoutFap.canReadAutomatically("ELM", 1))
        advanceTimeBy(30_000)
        assertTrue(timeoutFap.canReadAutomatically("ELM", 1))

        assertEquals("ObdWriteTimeoutException", ObdWriteTimeoutException("AT", RuntimeException()).diagnosticObdType())
        assertEquals("ObdIdentityException", ObdIdentityException().diagnosticObdType())
        assertEquals("ObdUnsupportedGattException", ObdUnsupportedGattException().diagnosticObdType())
    }

    @Test fun liveFapHasOneDeadlineAndClosesBeforeMorePids() = runTest {
        val delegate = c4FapPort(fap = elmRecord(0xCB, IntArray(37)), restore = List(5) { "OK>" })
        val port = object : ObdTransport by delegate {
            override suspend fun read(): ByteArray {
                if (delegate.sent.size >= 7) delay(1_000)
                return delegate.read()
            }
        }

        val result = runCatching {
            ObdProbe.withSession(port) {
                ObdProbe.exchange(port, null, "0100")
                ObdProbe.readC4FapOnTransport(port, ObdTrace())
                ObdProbe.exchange(port, null, "010C")
            }
        }

        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertTrue(delegate.closed)
        assertFalse(delegate.sent.contains("010C\r"))
    }

    private fun c4FapPort(fap: String?, softwareReference: Int = 0x672516, protocol: String = "A6>",
                          restore: List<String> = emptyList()): Port {
        val identity = elmRecord(0xFE, IntArray(24).apply {
            this[4] = 0x03
            this[21] = softwareReference shr 16
            this[22] = softwareReference shr 8 and 0xFF
            this[23] = softwareReference and 0xFF
        })
        return Port(*(listOfNotNull("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 00 00 00>", protocol, "OK>", "OK>", "OK>", "OK>", "OK>", "OK>", "OK>",
            identity, fap) + restore).toTypedArray())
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

    @Test fun c4FapProbeRunsUdsIdentityOnlyWhenEnabledOnKwpNegativeResponse() = runTest {
        val replies = mutableListOf(
            "A6", "OK", "OK", "OK", "OK", "OK", "OK", "OK", "7F 21 12",
            "62 F1 80 AA", "62 F1 87 BB", "62 F1 94 CC", "62 D5 26 01 00", "62 D5 19 02 00"
        )
        val sentWithProbe = mutableListOf<String>()
        val resultWithProbe = C4FapProbe.read(probeUds = true) { cmd ->
            sentWithProbe += cmd
            if (replies.isEmpty()) "NO DATA" else replies.removeAt(0)
        }
        assertEquals(C4FapResult.Unavailable, resultWithProbe)
        assertTrue(sentWithProbe.containsAll(listOf("22F180", "22F187", "22F194", "22D526", "22D519")))

        val quietReplies = mutableListOf("A6", "OK", "OK", "OK", "OK", "OK", "OK", "OK", "7F 21 12")
        val sentQuiet = mutableListOf<String>()
        val resultQuiet = C4FapProbe.read(probeUds = false) { cmd ->
            sentQuiet += cmd
            quietReplies.removeAt(0)
        }
        assertEquals(C4FapResult.Unavailable, resultQuiet)
        assertFalse(sentQuiet.any { it.startsWith("22") })
    }
}
