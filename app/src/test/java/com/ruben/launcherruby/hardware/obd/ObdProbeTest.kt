package com.ruben.launcherruby.hardware.obd

import android.content.SharedPreferences
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ObdProbeTest {
    @Test fun scaleResponseTimeoutIsSkippedAfterReconnect() = verifyScaleTimeout(writeStalls = false)

    @Test fun scaleWriteTimeoutIsSkippedAfterReconnect() = verifyScaleTimeout(writeStalls = true)

    private fun verifyScaleTimeout(writeStalls: Boolean) = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "recording"
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val failed = mutableMapOf<Pair<String?, String>, Int>()
            val first = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 30 00 01>", "41 20 00 00 00 01>", "41 40 00 02 00 00>", "41 4F 00")
            val timedOut = object : ObdTransport by first {
                override suspend fun write(bytes: ByteArray) {
                    first.write(bytes)
                    if (writeStalls && first.sent.last() == "014F\r") awaitCancellation()
                }
            }
            val second = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 30 00 01>", "41 20 00 00 00 01>", "41 40 00 02 00 00>",
                "41 0C 0F A0>", "41 0B 80>")
            val readings = mutableMapOf<String, ObdPidReading>()
            val firstJob = launch {
                try {
                    ObdDashboardTelemetry.poll(timedOut, adapterVoltageEnabled = { false }, optionalReadFailures = failed) { }
                } catch (_: IOException) { }
            }
            try {
                advanceTimeBy(1_251)
                firstJob.join()
            } finally {
                firstJob.cancelAndJoin()
            }
            val secondJob = launch {
                ObdDashboardTelemetry.poll(second, adapterVoltageEnabled = { false }, optionalReadFailures = failed,
                    onPid = { command, value -> readings[command] = value }) { }
            }
            try {
                runCurrent()
                assertFalse(second.sent.contains("014F\r"))
                assertEquals(ObdPidStatus.INVALID_RESPONSE, readings["014F"]?.status)
                assertEquals(1000f, readings["010C"]?.value)
            } finally {
                secondJob.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun parseAdapterValidatesTransportAndUppercaseMac() {
        assertEquals(
            ObdConnectionKind.BLE to "AA:BB:CC:DD:EE:FF",
            ObdDashboardTelemetry.parseAdapter("BLE|AA:BB:CC:DD:EE:FF")
        )
        assertEquals(
            ObdConnectionKind.CLASSIC to "00:11:22:33:44:55",
            ObdDashboardTelemetry.parseAdapter("CLASSIC|00:11:22:33:44:55")
        )
        assertNull(ObdDashboardTelemetry.parseAdapter("BLE|aa:bb:cc:dd:ee:ff"))
        assertNull(ObdDashboardTelemetry.parseAdapter("BLE|not-a-mac"))
        assertNull(ObdDashboardTelemetry.parseAdapter("USB|AA:BB:CC:DD:EE:FF"))
        assertNull(ObdDashboardTelemetry.parseAdapter("BLE"))
        assertNull(ObdDashboardTelemetry.parseAdapter(""))
        assertNull(ObdDashboardTelemetry.parseAdapter(null))
        assertNull(ObdDashboardTelemetry.parseAdapter("BLE|AA:BB:CC:DD:EE:FF|extra"))
        assertNull(ObdDashboardTelemetry.parseAdapter("BLE|AA:BB:CC:DD:EE:FF\n"))
        assertNull(ObdDashboardTelemetry.parseAdapter("|AA:BB:CC:DD:EE:FF"))
        assertNull(ObdDashboardTelemetry.parseAdapter(" BLE|AA:BB:CC:DD:EE:FF"))
    }

    @Test fun stoppingDuringSpeedSkipsTheNextRecordingOnlyRequest() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            var accepting: String? = "recording"
            every { ObdDiagnosticRecording.acceptingSessionId } answers { accepting }
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 38 00 01>", "41 20 00 00 00 01>", "41 40 00 00 00 04>",
                "41 0C 0F A0>", "41 0B 80>", "41 0D 40>")
            val job = launch {
                ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                    onPid = { command, _ -> if (command == "010D") accepting = null }) { }
            }
            try {
                runCurrent()
                assertEquals("010D\r", port.sent.last())
                assertFalse(port.sent.contains("015E\r"))
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun scaleQueryCanRetryAfterLinkLossButStopsWhenCaptureCloses() = verifyScaleLinkFailure(repeated = false)

    @Test fun repeatedScaleLinkFailureDoesNotBlockRegularPolling() = verifyScaleLinkFailure(repeated = true)

    private fun verifyScaleLinkFailure(repeated: Boolean) = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            var accepting: String? = "recording"
            every { ObdDiagnosticRecording.acceptingSessionId } answers { accepting }
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val failed = mutableMapOf<Pair<String?, String>, Int>()
            val setup = arrayOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 30 00 01>", "41 20 00 00 00 01>", "41 40 00 03 00 00>")
            fun droppedPort(): ObdTransport {
                val first = Port(*setup)
                return object : ObdTransport by first {
                    override suspend fun read(): ByteArray {
                        if (first.sent.last() == "014F\r") throw IOException("Bluetooth disconnected")
                        return first.read()
                    }
                }
            }
            val reply = if (repeated) "41 50 32 00 00 00>" else "41 4F 00 00 00 28>"
            val reconnected = Port(*setup, reply, "41 0C 0F A0>", "41 0B 80>")
            val error = runCatching {
                ObdDashboardTelemetry.poll(droppedPort(), optionalReadFailures = failed) { }
            }.exceptionOrNull()
            assertEquals("Bluetooth disconnected", error?.message)
            if (repeated) {
                val secondError = runCatching {
                    ObdDashboardTelemetry.poll(droppedPort(), optionalReadFailures = failed) { }
                }.exceptionOrNull()
                assertEquals("Bluetooth disconnected", secondError?.cause?.message)
            }
            val expectedScale = if (repeated) "0150" else "014F"
            val job = launch {
                ObdDashboardTelemetry.poll(reconnected, adapterVoltageEnabled = { false }, optionalReadFailures = failed,
                    onPid = { command, _ -> if (command == expectedScale) accepting = null }) { }
            }
            try {
                runCurrent()
                assertEquals(listOf("$expectedScale\r", "010C\r", "010B\r"), reconnected.sent.takeLast(3))
                assertFalse(reconnected.sent.contains(if (repeated) "014F\r" else "0150\r"))
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun fapReadRefreshesScaleLimitForTheActiveRecording() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "recording"
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 30 00 01>", "41 20 00 00 00 01>", "41 40 00 02 00 00>",
                "41 4F 00 00 00 28>", "41 0C 0F A0>", "41 0B 80>",
                "41 4F 00 00 00 28>", "41 0C 0F A0>", "41 0B 80>")
            var firstFap = true
            val job = launch {
                ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }, onEcuLive = {
                    firstFap.also { firstFap = false }
                }) { }
            }
            try {
                runCurrent()
                assertEquals(2, port.sent.count { it == "014F\r" })
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun recordingQueriesAdvertisedScaleLimitsOnce() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "recording"
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 30 00 01>", "41 20 00 00 00 01>", "41 40 00 03 00 00>",
                "41 4F 00 00 00 28>", "41 50 32 00 00 00>",
                "41 0C 0F A0>", "41 0B 80>", "41 0C 0F A0>", "41 0B 80>")
            val readings = mutableMapOf<String, ObdPidReading>()
            val job = launch {
                ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                    onPid = { command, value -> readings[command] = value }) { }
            }
            try {
                advanceTimeBy(251)
                assertEquals(1, port.sent.count { it == "014F\r" })
                assertEquals(1, port.sent.count { it == "0150\r" })
                assertEquals(400, readings["014F"]?.value)
                assertEquals(500, readings["0150"]?.value)
                verify(atLeast = 1) { ObdDiagnosticRecording.log("recording", match {
                    it.contains("OBD_SCALE pid=010B") && it.contains("maximum=400.0") &&
                        it.contains("variableCandidate=200.784") && it.contains("sameEcu=unverified")
                }) }
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun dashboardPollsSupportedPagesAndClearsMissingRpm() = runTest {
        val slowReplies = listOf("41 05 82>", "41 0F 46>", "41 5C 82>", "41 04 FF>",
            "41 11 80>", "41 33 64>", "41 42 36 B0>")
        val replies = listOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 18 32 80 01>", "41 20 00 00 20 01>", "41 40 40 00 00 10>") +
            slowReplies.flatMap { listOf("41 0C 1F 43>", "41 0B BE>", it) } +
            listOf("NO DATA>", "41 0B BE>", "41 05 82>")
        val port = Port(*replies.toTypedArray())
        val readings = mutableListOf<ObdDashboardReading?>()
        val rpmSamples = mutableListOf<ObdPidReading>()
        val job = launch {
            ObdDashboardTelemetry.poll(port, onPid = { command, reading ->
                if (command == "010C") rpmSamples += reading
            }) { readings += it }
        }
        try {
            advanceTimeBy(1_751)
            assertEquals(8, readings.size)
            assertEquals(ObdDashboardReading(
                rpm = 2_000, mapKpa = 190, barometricKpa = 100, coolantC = 90,
                intakeC = 30, oilC = 90, loadPercent = 100f, throttlePercent = 128 * 100f / 255,
                moduleVoltage = 14f
            ), readings[6])
            assertEquals(0.9f, checkNotNull(readings[6]?.boostBar), 0.001f)
            assertNull(checkNotNull(readings.last()).rpm)
            assertEquals(2_000.75f, rpmSamples.first().value)
            assertEquals(ObdPidStatus.NO_DATA, rpmSamples.last().status)
            assertEquals(8, rpmSamples.size)
            assertEquals(8, port.sent.count { it == "010C\r" })
            assertFalse(port.sent.any { it == "010D\r" })
            assertTrue(port.sent.contains("0111\r"))
            assertTrue(port.sent.contains("015C\r"))
        } finally {
            job.cancelAndJoin()
        }
        assertTrue(port.closed)
    }

    @Test fun dashboardDoesNotQueryUnsupportedPidsOrLaterPages() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 00>", "NO DATA>", "41 0C 00 00>", "12.2V>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val job = launch { ObdDashboardTelemetry.poll(port) { readings += it } }
        try {
            advanceTimeBy(251)
            assertEquals(listOf(null, ObdDashboardReading(rpm = 0), ObdDashboardReading(rpm = 0, adapterVoltage = 12.2f)), readings)
            assertEquals(listOf("0100\r", "010C\r", "010C\r", "ATRV\r"), port.sent.drop(5))
        } finally {
            job.cancelAndJoin()
        }
        assertTrue(port.closed)
    }

    @Test fun newPowerCycleClearsRpmBeforeReleasingPreviousTransport() = runTest {
        val initialPort = rpmPort("41 0C 1F 40>")
        val nextPort = rpmPort("41 0C 0F A0>")
        val released = CompletableDeferred<Unit>()
        val portAwaitingRelease = object : ObdTransport by initialPort {
            override suspend fun awaitClosed() { released.await() }
        }
        val power = MutableStateFlow(McuState(powerAwake = true, powerRevision = 1))
        val readings = mutableListOf<ObdDashboardReading?>()
        var sessions = 0
        val samples = flow {
            val port = if (++sessions == 1) portAwaitingRelease else nextPort
            ObdDashboardTelemetry.poll(port) { emit(it) }
        }
        val job = launch { ObdDashboardTelemetry.observe(samples, { readings += it }, power) }
        try {
            runCurrent()
            assertEquals(2_000, readings.last()?.rpm)

            power.value = power.value.copy(powerRevision = 2)
            runCurrent()
            assertNull(readings.last())
            assertTrue(initialPort.closed)
            assertEquals(1, sessions)

            released.complete(Unit)
            runCurrent()
            assertEquals(2, sessions)
            assertEquals(1_000, readings.last()?.rpm)
        } finally {
            released.complete(Unit)
            job.cancelAndJoin()
        }
    }

    @Test fun pidTimeoutClearsRpmBeforeReleasingTransport() = runTest {
        val delegate = rpmPort("41 0C 1F 40>")
        val released = CompletableDeferred<Unit>()
        val port = object : ObdTransport by delegate {
            override suspend fun awaitClosed() { released.await() }
        }
        val readings = mutableListOf<ObdDashboardReading?>()
        val job = launch {
            try {
                ObdDashboardTelemetry.poll(port) { readings += it }
            } catch (_: TimeoutCancellationException) {
                // Expected when the first unanswered request times out.
            }
        }
        try {
            runCurrent()
            assertEquals(2_000, readings.last()?.rpm)
            advanceTimeBy(1_501)
            assertNull(readings.last())
            assertEquals(listOf("0100\r", "010C\r", "ATRV\r", "010C\r"), delegate.sent.drop(5))
            assertTrue(delegate.closed)
            assertFalse(job.isCompleted)
        } finally {
            released.complete(Unit)
            job.join()
        }
    }

    @Test fun atrvTimeoutPublishesPidAndDisablesVoltageForNextConnection() = runTest {
        var enabled = true
        val first = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 00>", "41 0C 1F 40>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val result = runCatching {
            ObdDashboardTelemetry.poll(first, { enabled }, { enabled = false }) { readings += it }
        }
        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(2_000, readings.first()?.rpm)
        assertFalse(enabled)
        assertTrue(first.closed)
        val second = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 00>", "41 0C 0F A0>")
        val retry = launch {
            ObdDashboardTelemetry.poll(second, { enabled }, { enabled = false }) { readings += it }
        }
        try {
            runCurrent()
            assertEquals(1_000, readings.last()?.rpm)
            assertFalse(second.sent.contains("ATRV\r"))
        } finally {
            retry.cancelAndJoin()
        }
    }

    private fun rpmPort(reply: String) = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
        "41 00 00 10 00 00>", reply, "?>")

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
        ObdProbe.run(port, ObdTrace(), queryC4Fap = true) {
            assertTrue(port.closed)
            result = it
        }

        assertEquals(C4FapReading(true, 226, 224, 4.045, 5, 12, 0x12345), (result?.c4FapResult as? C4FapResult.Success)?.reading)
        assertFalse(port.sent.contains("ATRV\r"))
        assertEquals(listOf("ATDPN", "ATSH6A8", "ATCRA688", "ATCAF1", "ATCFC1",
            "ATFCSH6A8", "ATFCSD300000", "ATFCSM1", "21FE", "21CB"),
            port.sent.drop(6).map(String::trim))
    }

    @Test fun c4FapStopsAtUnknownSoftwareAndRejectsTruncatedRecords() = runTest {
        val unknown = c4FapPort(softwareReference = 0xABCDEF, fap = "NO DATA>")
        val incomplete = c4FapPort(fap = elmRecord(0xCB, IntArray(37)).replace("2:", "3:"))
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
        assertEquals("21FE\r", unknown.sent.last())
        assertEquals("21CB\r", incomplete.sent.last())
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
            val result = ObdProbe.readC4FapDuringPolling(port, ObdTrace())
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
            result
        }

        assertTrue(result is C4FapResult.Success)
        assertEquals(listOf("ATD", "ATE0", "ATL0", "ATH0", "ATSP0", "0100", "010C"),
            delegate.sent.takeLast(7).map(String::trim))
    }

    private val br2BenchFrames = listOf(
        "688102761CB00000000", "68821000004D21A0102", "6882203000D00000000",
        "6882300000000000004", "6882400640190000000", "688250000000000"
    )

    @Test fun br2FallbackPublishesTheBenchVectorAndResumesLivePids() = runTest {
        val vector = br2BenchFrames.joinToString("\r", postfix = ">")
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "41 00 00 10 00 00>",
            "A6>", "OK>", "OK>", "OK>", "OK>", "OK>", "OK>", "OK>", "7F 21 11>",
            "OK>", "OK>", "OK>", "68803C1E98F>", "6880250C0>", vector, "68801C2>",
            "OK>", "OK>", "OK>", "OK>", "OK>", "41 00 00 10 00 00>", "41 0C 0E 10>")
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(adapter, power) { adapter.value }

        ObdProbe.withSession(port) {
            ObdProbe.exchange(port, null, "0100")
            assertTrue(ObdDashboardTelemetry.readAutomaticFap(
                port, "ELM", fap, power, publishContext = kotlin.coroutines.EmptyCoroutineContext
            ) {})
            assertEquals(900f, ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C")))
        }

        assertEquals(listOf("21FE", "ATAL", "ATST64", "ATH1", "81", "10C0", "21CB8001", "82", "ATD", "ATE0", "ATL0", "ATH0",
            "ATSP0", "0100", "010C"), port.sent.takeLast(15).map(String::trim))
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
            "02 50 C0 00 00 00 00 00>",
            vector,
            "01 C2 00 00 00 00 00 00>"
        ))
        val result = C4FapProbe.read(probeUds = true) { responses.removeFirst() }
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
                "7F 21 11", "OK", "OK", "OK", "688 03 C1 E9 8F", "688 02 50 C0",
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
            listOf("50 C0", "NO DATA", "C2") to listOf("81", "10C0", "21CB8001", "82"),
            listOf("50 C0", "027\r0: 61 CB 00 00 00 00", "C2") to listOf("81", "10C0", "21CB8001", "82")
        )
        for ((replies, expected) in cases) {
            val sent = mutableListOf<String>()
            val responses = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf("7F 21 11", "OK", "OK", "?", "C1") + replies)
            val result = C4FapProbe.read(probeUds = false) { command ->
                sent += command
                responses.removeFirst()
            }
            assertEquals(expected, sent.drop(12))
            assertEquals(C4FapResult.Unavailable, result)
        }
    }

    @Test fun br2FallbackAcceptsDynamicLengthPayloadAndKeepsReadingWhenCloseFails() = runTest {
        val shortFrames = listOf(
            "688101F61CB00000000", "68821000004D21A0102", "6882203000D00000000",
            "6882300000000000004", "6882400640190"
        )
        val trace = ObdTrace()
        val responses = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "OK", "688 03 C1 E9 8F", "688 02 50 C0",
            shortFrames.joinToString("\r"), "NO DATA"
        ))
        val result = C4FapProbe.read(trace = trace) { responses.removeFirst() }
        val success = result as C4FapResult.Success
        assertEquals(C4FapReading(true, 100, 400, 1.234, 13, 26, 66051,
            format = C4FapFormat.BR2_C0_PROVISIONAL), success.reading)
        assertTrue(trace.snapshot().contains("command=21CB8001 status=complete bytes=29"))
        assertTrue(trace.snapshot().contains("command=82 status=no_data"))
    }

    @Test fun br2FallbackManualProbeQueriesIdentityAndUdsWhenBr2Fails() = runTest {
        val sentInSession = mutableListOf<String>()
        val inSessionReplies = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "?", "C1", "50 C0", "NO DATA",
            "7F 21 11", "7F 21 12", "62 F1 80 AA", "62 F1 87 BB", "62 F1 94 CC",
            "62 D5 26 01 00", "62 D5 19 02 00", "C2"
        ))
        assertEquals(C4FapResult.Unavailable, C4FapProbe.read(probeUds = true) { command ->
            sentInSession += command
            inSessionReplies.removeFirst()
        })
        assertEquals(
            listOf("81", "10C0", "21CB8001", "21FE", "21CB", "22F180", "22F187", "22F194", "22D526", "22D519", "82"),
            sentInSession.drop(12)
        )

        val sentAfterStartFail = mutableListOf<String>()
        val startFailReplies = ArrayDeque(listOf("A6") + List(7) { "OK" } + listOf(
            "7F 21 11", "OK", "OK", "?", "7F 81 11",
            "62 F1 80 AA", "62 F1 87 BB", "62 F1 94 CC", "62 D5 26 01 00", "62 D5 19 02 00"
        ))
        assertEquals(C4FapResult.Unavailable, C4FapProbe.read(probeUds = true) { command ->
            sentAfterStartFail += command
            startFailReplies.removeFirst()
        })
        assertEquals(
            listOf("81", "22F180", "22F187", "22F194", "22D526", "22D519"),
            sentAfterStartFail.drop(12)
        )
    }

    @Test fun shortReverseClosesAnInterruptedFapAndLeavesItEligible() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val fap = C4FapState(adapter, power) { adapter.value }
        val port = c4FapPort(fap = null)
        var failure: Throwable? = null
        val job = launch {
            failure = runCatching {
                ObdProbe.withSession(port) {
                    ObdProbe.exchange(port, null, "0100")
                    ObdDashboardTelemetry.readAutomaticFap(port, "ELM", fap, power) {}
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
            ObdDashboardTelemetry.readAutomaticFap(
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
            ObdDashboardTelemetry.readAutomaticFap(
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

    @Test fun accSleepClosesPendingBluetoothReadAndWakeOpensAFreshSession() = runTest {
        val power = MutableStateFlow(McuState(powerRevision = 1))
        val first = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 00>", "41 0C 0E 10>")
        val second = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 00>", "41 0C 0F A0>")
        var opened = 0
        val session = ObdDashboardSession(backgroundScope, MutableStateFlow("ELM"), power) { _, _ ->
            flow {
                val port = listOf(first, second)[opened++]
                ObdProbe.withSession(port) {
                    ObdProbe.exchange(port, null, "0100")
                    val rpm = ObdMode01Pid.RPM.decode(ObdProbe.exchange(port, null, "010C"))?.toInt()
                    emit(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = rpm)))
                    ObdProbe.exchange(port, null, "010C")
                }
            }
        }
        runCurrent()
        assertEquals(900, session.states.value.reading?.rpm)
        assertFalse(first.closed)
        assertEquals(2, first.sent.count { it == "010C\r" })

        power.value = power.value.copy(powerAwake = false)
        runCurrent()
        assertTrue(first.closed)
        assertEquals(ObdLiveState.unavailable, session.states.value)
        advanceTimeBy(10_000)
        assertEquals(1, opened)

        power.value = power.value.copy(powerAwake = true, powerRevision = 2)
        runCurrent()
        assertEquals(2, opened)
        assertEquals(1_000, session.states.value.reading?.rpm)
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
                ObdProbe.readC4FapDuringPolling(port, ObdTrace())
                ObdProbe.exchange(port, null, "010C")
            }
        }

        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertTrue(delegate.closed)
        assertFalse(delegate.sent.contains("010C\r"))
    }

    @Test fun cachedSlowPidDoesNotTriggerFapWithoutFreshEcuData() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 08 02 00 00>", "41 05 78>", "NO DATA>")
        val readings = mutableListOf<ObdDashboardReading?>()
        var ecuResponses = 0
        val job = launch {
            ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }, onEcuLive = {
                ecuResponses++
                false
            }) { readings += it }
        }
        try {
            advanceTimeBy(251)
            assertEquals(80, readings.last()?.coolantC)
            assertTrue(port.sent.contains("010F\r"))
            assertEquals(1, ecuResponses)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun advertisedVoltageWithRepeatedInvalidRepliesUsesAdapterUntilEcuRecovers() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 00 00 00 01>", "41 40 40 00 00 00>",
            "41 0C 0E 10>", "NO DATA>",
            "41 0C 0E 10>", "41 42 FF FF>", "12.5V>",
            "41 0C 0E 10>", "41 42 36 B0>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val poll = launch { ObdDashboardTelemetry.poll(port) { readings += it } }
        try {
            advanceTimeBy(501)
            assertTrue(readings.any { it?.adapterVoltage == 12.5f })
            assertEquals(14f, readings.last()?.moduleVoltage)
            assertNull(readings.last()?.adapterVoltage)
            assertEquals(1, port.sent.count { it == "ATRV\r" })
        } finally {
            poll.cancelAndJoin()
        }
    }

    @Test fun adapterVoltageRemainsAvailableWhenEcuVoltageIsTheOnlyAdvertisedPid() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 00 00 01>", "41 20 00 00 00 01>", "41 40 40 00 00 00>",
            "NO DATA>", "NO DATA>", "12.5V>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val poll = launch { ObdDashboardTelemetry.poll(port) { readings += it } }
        try {
            advanceTimeBy(251)
            assertEquals(12.5f, readings.last()?.adapterVoltage)
            assertEquals(false, readings.last()?.hasEcuData)
        } finally {
            poll.cancelAndJoin()
        }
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
            "SEARCHING...\r7F 01 78\r41 00 BE 3E B8 11>",
            "41 0C 0F A0>",
            "41 05 78>",
            "41 0D 00>",
            "41 04 80>",
            "12.5V>"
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
            "SEARCHING...\rNO DATA>",
            "12.1V>"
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
        val port = Port("ELM327 v1.5>", "OK>", "OK>", "OK>", "OK>",
            "0: 41 00 BE 3E\rNO DATA\r1: B8 11>", "12.1V>")
        lateinit var result: ObdProbeResult
        ObdProbe.run(port, ObdTrace(), queryEcu = true, onResult = { result = it })
        assertFalse(result.ecuConnected)
        assertEquals(EcuFailureReason.NO_DATA, result.failureReason)
        assertEquals(listOf("0100\r", "ATRV\r"), port.sent.drop(5))
        assertTrue(port.closed)
    }

    @Test fun ecuProbeHandlesUnableToConnectGracefully() = runTest {
        val port = Port(
            "ATZ\rVGATE v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "UNABLE TO CONNECT>",
            "11.8V>"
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
            val replies = Port("ELM327 v1.5>", "OK>", "OK>", "OK>", "OK>")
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

    @Test fun voltageTimeoutKeepsAllEcuMetricsAndClosesUnsynchronizedSession() = runTest {
        // 5 setup replies: ATZ, ATE0, ATL0, ATH0, ATSP0. No reply for ATRV.
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>", "41 00 BE 3E B8 11>",
            "41 0C 0F A0>", "41 05 78>", "41 0D 00>", "41 04 80>"
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertTrue(result!!.ecuConnected)
        assertEquals(EcuFailureReason.TIMEOUT, result!!.failureReason)
        assertEquals(1000, result!!.metrics.rpm)
        assertEquals(80, result!!.metrics.coolantTempC)
        assertEquals(0, result!!.metrics.speedKmh)
        assertEquals(50.2f, result!!.metrics.engineLoadPercent!!, 0.1f)
        assertNull(result!!.metrics.voltage)
        assertEquals(listOf("0100\r", "010C\r", "0105\r", "010D\r", "0104\r", "ATRV\r"), port.sent.drop(5))
        assertTrue(trace.snapshot().contains("TELEMETRY_TIMEOUT"))
        assertTrue(port.closed)
    }

    @Test fun capabilityFailureIsPreservedWhenVoltageReadSubsequentlyTimesOut() = runTest {
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "NO DATA>"
        )
        var result: ObdProbeResult? = null
        ObdProbe.run(port, ObdTrace(), queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertFalse(result!!.ecuConnected)
        assertEquals(EcuFailureReason.NO_DATA, result!!.failureReason)
        assertNull(result!!.metrics.voltage)
        assertTrue(port.closed)
    }

    @Test fun voltageTimeoutTakesPriorityOverEarlierPidFailure() = runTest {
        for (blockWrite in listOf(false, true)) {
            val replies = Port("ELM327 v1.5>", "OK>", "OK>", "OK>", "OK>",
                "41 00 08 10 00 00>", "41 0C 0F A0>", "NO DATA>")
            val port = object : ObdTransport by replies {
                override suspend fun write(bytes: ByteArray) {
                    if (blockWrite && bytes.toString(Charsets.US_ASCII) == "ATRV\r") awaitCancellation()
                    replies.write(bytes)
                }
            }
            lateinit var result: ObdProbeResult
            ObdProbe.run(port, ObdTrace(), queryEcu = true, onResult = { result = it })
            assertTrue(result.ecuConnected)
            assertEquals(if (blockWrite) EcuFailureReason.SEND_TIMEOUT else EcuFailureReason.TIMEOUT, result.failureReason)
            assertEquals(1000, result.metrics.rpm)
            assertNull(result.metrics.coolantTempC)
            assertTrue(replies.closed)
        }
    }

    @Test fun telemetryPidTimeoutTerminatesSessionWithoutQueryingRemainingPids() = runTest {
        // 010C times out (no reply provided for 010C).
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "41 00 BE 3E B8 11>" // Supports 0C, 05, 0D, 04
        )
        val trace = ObdTrace()
        var result: ObdProbeResult? = null
        ObdProbe.run(port, trace, queryEcu = true, onResult = { result = it })
        assertNotNull(result)
        assertTrue(result!!.ecuConnected)
        assertEquals(EcuFailureReason.TIMEOUT, result!!.failureReason)
        assertNull(result!!.metrics.voltage)
        assertNull(result!!.metrics.rpm)
        assertEquals(listOf("0100\r", "010C\r"), port.sent.drop(5))
        assertTrue(port.closed)
    }

    @Test fun ecuProbeReportsPartialResultWhenPidQueriesFailWithCanError() = runTest {
        val port = Port(
            "ATZ\rELM327 v1.5\r>",
            "OK>", "OK>", "OK>", "OK>",
            "41 00 BE 3E B8 11>", // Supports 0C, 05, 0D, 04
            "CAN ERROR\r>",
            "CAN ERROR\r>",
            "CAN ERROR\r>",
            "CAN ERROR\r>",
            "12.5V>"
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

    @Test fun secondaryPidPageWithoutPromptClosesSessionBeforeSendingAnotherCommand() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 00")
        val readings = mutableListOf<ObdDashboardReading?>()

        val result = runCatching { ObdDashboardTelemetry.poll(port) { readings += it } }

        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(listOf("0100\r", "0120\r"), port.sent.drop(5))
        assertEquals(listOf<ObdDashboardReading?>(null), readings)
        assertTrue(port.closed)
    }

    @Test fun secondaryPidPageWithCompletedNoDataKeepsPageZeroPids() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "NO DATA>", "41 0C 1F 40>", "?>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val job = launch { ObdDashboardTelemetry.poll(port) { readings += it } }
        try {
            runCurrent()
            assertEquals(listOf(ObdDashboardReading(rpm = 2_000)), readings)
            assertEquals(listOf("0100\r", "0120\r", "010C\r", "ATRV\r"), port.sent.drop(5))
        } finally {
            job.cancelAndJoin()
        }
        assertTrue(port.closed)
    }

    @Test fun observeRespectsReverseAndPowerStates() = runTest {
        val power = MutableStateFlow(McuState(powerAwake = true, powerRevision = 1))
        val readings = mutableListOf<ObdDashboardReading?>()
        var sessions = 0
        var activeSessions = 0
        val upstream = flow {
            sessions++
            activeSessions++
            try {
                emit(ObdDashboardReading(rpm = sessions * 1_000))
                awaitCancellation()
            } finally {
                activeSessions--
            }
        }
        val job = launch { ObdDashboardTelemetry.observe(upstream, { readings += it }, power) }
        try {
            runCurrent()
            assertEquals(1, sessions)
            assertEquals(1, activeSessions)
            assertEquals(1_000, readings.last()?.rpm)

            // Quick reverse flicker clears UI immediately without tearing down session
            power.value = power.value.copy(reverseActive = true)
            runCurrent()
            assertNull(readings.last())
            assertEquals(1, activeSessions)
            advanceTimeBy(500)
            power.value = power.value.copy(reverseActive = false)
            runCurrent()
            assertEquals(1, sessions)
            assertEquals(1, activeSessions)

            // Sustained reverse tears down session after debounce
            power.value = power.value.copy(reverseActive = true)
            runCurrent()
            assertNull(readings.last())
            advanceTimeBy(1_500)
            runCurrent()
            assertEquals(0, activeSessions)

            // Returning from reverse restarts session, then powerAwake = false tears down immediately
            power.value = power.value.copy(reverseActive = false)
            runCurrent()
            assertEquals(2, sessions)
            assertEquals(2_000, readings.last()?.rpm)

            power.value = power.value.copy(powerAwake = false)
            runCurrent()
            assertNull(readings.last())
            assertEquals(0, activeSessions)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun boostBarHandlesNegativeZeroAndMissingPressures() {
        assertEquals(0f, checkNotNull(ObdDashboardReading(mapKpa = 45, barometricKpa = 100).boostBar), 0.001f)
        assertEquals(0f, checkNotNull(ObdDashboardReading(mapKpa = 100, barometricKpa = 100).boostBar), 0.001f)
        assertEquals(0.9f, checkNotNull(ObdDashboardReading(mapKpa = 190, barometricKpa = 100).boostBar), 0.001f)
        assertNull(ObdDashboardReading(mapKpa = 0, barometricKpa = 100).boostBar)
        assertNull(ObdDashboardReading(mapKpa = 100, barometricKpa = null).boostBar)
    }

    @Test fun invalidVoltageAndOilDoNotRestartAutomaticFap() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 00 00 01>", "41 20 00 00 00 01>", "41 40 40 00 00 10>",
            "41 5C 00>", "41 42 2E E0>", "41 5C 00>", "41 42 1C>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val samples = mutableListOf<ObdPidReading>()
        var fapAttempts = 0
        val job = launch {
            ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                onEcuLive = { fapAttempts++; false },
                onPid = { _, reading -> samples += reading }) { readings += it }
        }
        try {
            advanceTimeBy(751)
            assertEquals(listOf(null, 12f, 12f, null), readings.map { it?.moduleVoltage })
            assertTrue(readings.all { it?.oilC == null })
            assertNull(samples.last().value)
            assertEquals(ObdPidStatus.INVALID_RESPONSE, samples.last().status)
            assertEquals(1, fapAttempts)
            assertEquals(2, port.sent.count { it == "015C\r" })
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun advertisedOilRecoversAfterRepeatedUnavailableReadings() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 00 00 01>", "41 20 00 00 00 01>", "41 40 00 00 00 10>",
            "41 5C 00>", "41 5C 00>", "41 5C 00>", "41 5C 82>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val job = launch {
            ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                clockMs = { testScheduler.currentTime }) { readings += it }
        }
        try {
            advanceTimeBy(30_500)
            assertEquals(3, port.sent.count { it == "015C\r" })
            assertTrue(readings.all { it?.oilC == null })
            runCurrent()
            assertEquals(4, port.sent.count { it == "015C\r" })
            assertEquals(90, readings.last()?.oilC)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun mafPublishesLiveOutsideRecording() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 01 00 00>",
            "41 10 04 B0>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val job = launch {
            ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }) { readings += it }
        }
        try {
            runCurrent()
            assertEquals(listOf(ObdDashboardReading(mafGps = 12.0)), readings)
            assertTrue(port.sent.contains("0110\r"))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun idleMafTimeoutDoesNotPreventRpmAfterReconnect() = runTest {
        val optionalFailures = mutableMapOf<Pair<String?, String>, Int>()
        val setup = arrayOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "41 00 00 11 00 00>")
        val timeout = Port(*setup, "41 0C 0F A0>", "41 10 04")
        val job = launch {
            runCatching { ObdDashboardTelemetry.poll(timeout, optionalReadFailures = optionalFailures) {} }
        }
        advanceTimeBy(1_251)
        job.join()
        assertTrue(timeout.sent.contains("0110\r"))
        val recovered = Port(*setup, "41 0C 0F A0>")
        var reading: ObdDashboardReading? = null
        val retry = launch {
            ObdDashboardTelemetry.poll(recovered, adapterVoltageEnabled = { false },
                optionalReadFailures = optionalFailures) { reading = it }
        }
        try {
            runCurrent()
            assertEquals(1_000, reading?.rpm)
            assertFalse(recovered.sent.contains("0110\r"))
        } finally {
            retry.cancelAndJoin()
        }
    }

    @Test fun recordingMafRetriesOnceAfterTimeout() = runTest {
        mockkObject(ObdDiagnosticRecording)
        every { ObdDiagnosticRecording.acceptingSessionId } returns "rec"
        every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
        val optionalFailures = mutableMapOf<Pair<String?, String>, Int>()
        val setup = arrayOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "41 00 00 11 00 00>")
        val timeout = Port(*setup, "41 0C 0F A0>", "41 10 04")
        val recovered = Port(*setup, "41 0C 0F A0>", "41 10 04 B0>")
        try {
            val job = launch {
                runCatching { ObdDashboardTelemetry.poll(timeout, optionalReadFailures = optionalFailures) {} }
            }
            advanceTimeBy(1_251)
            job.join()
            var reading: ObdDashboardReading? = null
            val retry = launch {
                ObdDashboardTelemetry.poll(recovered, adapterVoltageEnabled = { false },
                    optionalReadFailures = optionalFailures) { reading = it }
            }
            try {
                runCurrent()
                assertTrue(recovered.sent.contains("0110\r"))
                assertEquals(12.0, reading?.mafGps)
            } finally {
                retry.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun pidVoltageEnforcesZeroToThirtyVoltBoundsOnDashboard() = runTest {
        val port = Port(
            "ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 00 00 01>",
            "41 20 00 00 00 01>",
            "41 40 40 00 00 00>",
            "41 42 75 30>", // 30.000V (valid upper bound)
            "41 42 75 31>", // 30.001V (outside dashboard range)
            "41 42 00 00>"  // 0.000V (valid lower bound)
        )
        val readings = mutableListOf<ObdDashboardReading?>()
        val samples = mutableListOf<ObdPidReading>()
        val job = launch {
            ObdDashboardTelemetry.poll(port, onPid = { _, reading -> samples += reading }) { readings += it }
        }
        try {
            advanceTimeBy(501)
            assertEquals(30f, checkNotNull(readings[0]?.moduleVoltage), 0.001f)
            assertNull(readings[1])
            assertNull(samples[1].value)
            assertEquals(ObdPidStatus.INVALID_RESPONSE, samples[1].status)
            assertEquals(0f, checkNotNull(readings[2]?.moduleVoltage), 0.001f)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun obdProbeRunTimesOutWhenSessionLockIsHeldAndAwaitSessionIdleWaits() = runTest {
        val entered = CompletableDeferred<Unit>()
        val busyPort = object : ObdTransport {
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) { entered.complete(Unit) }
            override suspend fun read(): ByteArray = awaitCancellation()
            override fun close() = Unit
        }
        val secondPort = object : ObdTransport {
            var connected = false
            override suspend fun connect() { connected = true }
            override suspend fun write(bytes: ByteArray) = Unit
            override suspend fun read(): ByteArray = awaitCancellation()
            override fun close() = Unit
        }
        val holder = launch { ObdProbe.withSession(busyPort) {} }
        try {
            entered.await()

            var idleCompleted = false
            val idleJob = launch {
                ObdProbe.awaitSessionIdle(timeoutMs = 1_500L)
                idleCompleted = true
            }
            runCurrent()
            assertFalse(idleCompleted)

            var timedOut = false
            val probeJob = launch {
                try {
                    ObdProbe.run(secondPort, ObdTrace())
                } catch (_: TimeoutCancellationException) {
                    timedOut = true
                }
            }
            advanceTimeBy(3_001)
            assertTrue(idleCompleted)
            assertTrue(timedOut)
            assertFalse(secondPort.connected)
            idleJob.join()
            probeJob.join()
        } finally {
            holder.cancelAndJoin()
        }
    }

    @Test fun timedOutExchangeRetainsTheReplyPrefixForDiagnostics() = runTest {
        val port = object : ObdTransport {
            private var sentPartial = false
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) = Unit
            override suspend fun read(): ByteArray {
                if (sentPartial) awaitCancellation()
                sentPartial = true
                return "41 5E 00".toByteArray()
            }
            override fun close() = Unit
        }
        var partial = ""
        val failure = runCatching { ObdProbe.exchange(port, null, "015E", 1250) { partial = it } }.exceptionOrNull()
        assertTrue(failure is TimeoutCancellationException)
        assertEquals("41 5E 00", partial)
    }

    @Test fun forgetRemovesSavedDashboardAdapterPreference() {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { editor.remove(Prefs.Key.OBD_DASHBOARD_ADAPTER) } returns editor

        ObdDashboardTelemetry.forget(prefs)

        verify { editor.remove(Prefs.Key.OBD_DASHBOARD_ADAPTER) }
        verify { editor.apply() }
    }

    @Test fun fuelComparisonStepRespectsSleepIcarAndSpeedFallback() {
        val acc = com.ruben.launcherruby.hardware.canbus.state.FuelAverageAccumulator()
        val sleeping = ObdFuelComparisonCapture.step(
            accumulator = acc,
            nowMs = 1_000L,
            powerAwake = false,
            powerRevision = 2L,
            previousRevision = 1L,
            admitAfterMs = 0L,
            telemetrySource = com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.SOURCE_AUTO,
            can = com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState(connected = true, speed = 50, lastSpeedAtMs = 1_000L),
            obdSpeed = ObdPidReading(45, "km/h", 1_000L, 10L, null, ObdPidStatus.OK)
        )
        assertEquals("", sleeping.logLine)
        assertEquals(1_000L, sleeping.admitAfterMs)

        val obdFallback = ObdFuelComparisonCapture.step(
            accumulator = acc,
            nowMs = 2_000L,
            powerAwake = true,
            powerRevision = 2L,
            previousRevision = 2L,
            admitAfterMs = 1_000L,
            telemetrySource = com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.SOURCE_ICAR,
            can = com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState(connected = true, speed = 50, lastSpeedAtMs = 2_000L),
            obdSpeed = ObdPidReading(45, "km/h", 2_000L, 10L, null, ObdPidStatus.OK)
        )
        assertTrue(obdFallback.logLine.contains("speedSource=OBD"))
        assertTrue(obdFallback.logLine.contains("canStatus=DISABLED"))
    }

    @Test fun repeatedInvalidVoltageIsSkippedAfterThreeFailuresAndAtRvContinues() = runTest {
        val port = Port(
            "ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 00 00 00 01>", "41 40 40 00 00 00>",
            "41 0C 0E 10>", "41 42 12>",
            "41 0C 0E 10>", "41 42 1C>", "14.4V>",
            "41 0C 0E 10>", "41 42 4C>",
            "41 0C 0E 10>",
            "41 0C 0E 10>",
            "41 0C 0E 10>",
            "41 0C 0E 10>",
            "41 0C 0E 10>",
            "41 0C 0E 10>"
        )
        val readings = mutableListOf<ObdDashboardReading?>()
        val poll = launch { ObdDashboardTelemetry.poll(port) { readings += it } }
        try {
            advanceTimeBy(2_001)
            assertEquals(3, port.sent.count { it == "0142\r" })
            assertEquals(0, port.sent.count { it == "015C\r" })
            assertTrue(port.sent.count { it == "010C\r" } >= 8)
            assertEquals(1, port.sent.count { it == "ATRV\r" })
            assertEquals(14.4f, readings.last()?.adapterVoltage)
            assertNull(readings.last()?.moduleVoltage)
        } finally {
            poll.cancelAndJoin()
        }
    }

    @Test fun page0160IsSkippedWhenNotRecording() = runTest {
        val port = Port(
            "ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 00 00 00 01>", "41 40 00 00 00 01>",
            "41 0C 0E 10>", "14.4V>"
        )
        val poll = launch { ObdDashboardTelemetry.poll(port) {} }
        try {
            runCurrent()
            assertTrue(port.sent.contains("010C\r"))
            assertFalse(port.sent.contains("0160\r"))
        } finally {
            poll.cancelAndJoin()
        }
    }

    @Test fun voltageProbeRecoversAfterTemporarySuppression() = runTest {
        val setup = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 00 00 00 01>", "41 40 40 00 00 00>")
        var voltageQueries = 0
        val port = object : ObdTransport by setup {
            override suspend fun read(): ByteArray = when (setup.sent.last()) {
                "010C\r" -> "41 0C 0E 10>".toByteArray()
                "0142\r" -> (if (++voltageQueries <= 3) "41 42 00>" else "41 42 36 B0>").toByteArray()
                else -> setup.read()
            }
        }
        var latest: ObdDashboardReading? = null
        val job = launch {
            ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                clockMs = { testScheduler.currentTime }) { latest = it }
        }
        try {
            advanceTimeBy(30_500)
            assertEquals(3, voltageQueries)
            assertNull(latest?.moduleVoltage)
            advanceTimeBy(1)
            assertEquals(4, voltageQueries)
            assertEquals(14f, latest?.moduleVoltage)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun milDiagnosticsAreQueriedOnceAndPage0160IsProbedWhenAdvertised() = runTest {
        mockkObject(ObdDiagnosticRecording)
        val logged = mutableListOf<String>()
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "rec"
            every { ObdDiagnosticRecording.log("rec", any()) } answers { logged += secondArg<String>() }
            val port = Port(
                "ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 80 10 00 01>", "41 20 80 00 00 01>", "41 40 00 00 00 01>", "41 60 00 00 00 00>",
                "41 0C 0E 10>", "41 01 82 07 65 00>", "41 21 00 2D>",
                "41 0C 0E 10>",
                "41 0C 0E 10>"
            )
            val pids = mutableMapOf<String, ObdPidReading>()
            val poll = launch {
                ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                    onPid = { cmd, reading -> pids[cmd] = reading }) {}
            }
            try {
                advanceTimeBy(501)
                assertEquals(1, port.sent.count { it == "0160\r" })
                assertEquals(1, port.sent.count { it == "0101\r" })
                assertEquals(1, port.sent.count { it == "0121\r" })
                assertEquals(2, pids["0101"]?.value)
                assertEquals(true, pids["0101"]?.milOn)
                assertEquals(45, pids["0121"]?.value)
                assertTrue(logged.any { it.contains("OBD_MIL milOn=true dtcCount=2") })
                assertTrue(logged.any { it.contains("OBD_PID pid=0160") })
                assertTrue(logged.any { it == "OBD_EXTENDED_SUPPORTED commands=none" })
            } finally {
                poll.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun extendedCapabilityPageIsCapturedWhenRecordingStartsOnALiveLink() =
        verifyExtendedCapabilityCapture(hasRpm = true)

    @Test fun extendedCapabilityPageIsCapturedWithoutLocallyImplementedPids() =
        verifyExtendedCapabilityCapture(hasRpm = false)

    @Test fun recordingCanFetchCapabilitiesWhileVoltagePollingIsBackedOff() = runTest {
        mockkObject(ObdDiagnosticRecording)
        var recording: String? = null
        every { ObdDiagnosticRecording.acceptingSessionId } answers { recording }
        every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 00 00 01>", "41 20 00 00 00 01>", "41 40 40 00 00 01>",
            "41 42 1C>", "41 42 1C>", "41 42 1C>", "41 60 80 00 00 00>")
        val job = launch {
            ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false },
                clockMs = { testScheduler.currentTime }) {}
        }
        try {
            advanceTimeBy(501)
            assertEquals(3, port.sent.count { it == "0142\r" })
            assertFalse(port.sent.contains("015C\r"))
            assertFalse(port.sent.contains("0160\r"))
            recording = "rec"
            advanceTimeBy(250)
            assertTrue(port.sent.contains("0160\r"))
        } finally {
            job.cancelAndJoin()
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    private fun verifyExtendedCapabilityCapture(hasRpm: Boolean) = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            var recording: String? = null
            every { ObdDiagnosticRecording.acceptingSessionId } answers { recording }
            val logged = mutableListOf<String>()
            every { ObdDiagnosticRecording.log(any(), any()) } answers { logged += secondArg<String>() }
            val initialMask = if (hasRpm) "41 00 00 10 00 01>" else "41 00 00 00 00 01>"
            val replies = if (hasRpm) arrayOf("41 0C 0E 10>", "41 60 80 00 00 00>", "41 0C 0E 10>", "41 0C 0E 10>")
                else arrayOf("41 60 80 00 00 00>")
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                initialMask, "41 20 00 00 00 01>", "41 40 00 00 00 01>", *replies)
            val job = launch { ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }) {} }
            try {
                runCurrent()
                assertFalse(port.sent.contains("0160\r"))
                recording = "rec"
                advanceTimeBy(501)
                assertEquals(1, port.sent.count { it == "0160\r" })
                assertTrue(logged.any { it == "OBD_EXTENDED_SUPPORTED commands=0161" })
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun milOnlyProfileRetriesAfterTheNextPowerCycle() = runTest {
        val optionalFailures = mutableMapOf<Pair<String?, String>, Int>()
        val setup = arrayOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>", "41 00 80 00 00 00>")
        val timeout = Port(*setup, "41 01 82")
        val sameCycle = Port(*setup)
        val recovered = Port(*setup, "41 01 82 07 65 00>")
        var failure: Throwable? = null
        val failingJob = launch {
            failure = runCatching { ObdDashboardTelemetry.poll(timeout, optionalReadFailures = optionalFailures) {} }.exceptionOrNull()
        }
        advanceTimeBy(1_251)
        failingJob.join()
        assertTrue(timeout.sent.contains("0101\r"))
        assertNotNull(failure)
        assertEquals(2, optionalFailures["power:0" to "0101"])
        val skippedJob = launch {
            ObdDashboardTelemetry.poll(sameCycle, optionalReadFailures = optionalFailures, powerRevision = 0) {}
        }
        runCurrent()
        skippedJob.cancelAndJoin()
        assertFalse(sameCycle.sent.contains("0101\r"))
        var mil: ObdPidReading? = null
        var publishedMil: ObdPidReading? = null
        val job = launch {
            ObdDashboardTelemetry.poll(recovered, optionalReadFailures = optionalFailures, powerRevision = 1,
                onPid = { command, reading -> if (command == "0101") mil = reading }) { publishedMil = mil }
        }
        try {
            runCurrent()
            assertEquals(2, mil?.value)
            assertEquals(true, mil?.milOn)
            assertEquals(mil, publishedMil)
            assertTrue(job.isActive)
            assertFalse(optionalFailures.containsKey("power:0" to "0101"))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun milOnlyProfileRechecksUnavailableReadings() = runTest {
        val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 80 00 00 00>", "NO DATA>", "41 01 82 07 65 00>")
        var mil: ObdPidReading? = null
        val job = launch {
            ObdDashboardTelemetry.poll(port, clockMs = { testScheduler.currentTime },
                onPid = { command, reading -> if (command == "0101") mil = reading }) {}
        }
        try {
            runCurrent()
            assertEquals(ObdPidStatus.NO_DATA, mil?.status)
            advanceTimeBy(30_001)
            assertEquals(2, port.sent.count { it == "0101\r" })
            assertEquals(true, mil?.milOn)
            advanceTimeBy(60_000)
            assertEquals(2, port.sent.count { it == "0101\r" })
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun recordingStartedDuringDiscoveryLogsLaterCapabilityPages() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            var recording: String? = null
            every { ObdDiagnosticRecording.acceptingSessionId } answers { recording }
            val logged = mutableListOf<String>()
            every { ObdDiagnosticRecording.log("rec", any()) } answers { logged += secondArg<String>() }
            val delegate = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 10 00 01>", "41 20 00 00 00 01>", "41 40 00 00 00 00>", "41 0C 0E 10>")
            val port = object : ObdTransport by delegate {
                override suspend fun read(): ByteArray {
                    if (delegate.sent.last() == "0100\r") recording = "rec"
                    return delegate.read()
                }
            }
            val job = launch { ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }) {} }
            try {
                runCurrent()
                assertTrue(logged.any { it.startsWith("OBD_PID pid=0120 ") })
                assertTrue(logged.any { it.startsWith("OBD_PID pid=0140 ") })
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun recordingOnlySpeedKeepsPollingWithoutDashboardPids() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "rec"
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 08 00 00>", "41 0D 40>", "41 0D 41>")
            val values = mutableListOf<Number?>()
            val job = launch {
                ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }, onPid = { cmd, reading ->
                    if (cmd == "010D") values += reading.value
                }) {}
            }
            try {
                advanceTimeBy(251)
                assertEquals(listOf(64, 65), values)
                assertTrue(job.isActive)
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun recordingCapturesRawDpfRepliesAndPollsAdvertisedThrottleAndFuelRail() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "rec"
            val logged = mutableListOf<String>()
            every { ObdDiagnosticRecording.log(any(), any()) } answers { logged += secondArg<String>() }
            // 0100: 0111 (bit 17) + 0120 (bit 32)
            // 0120: 0123 (bit 3) + 0140 (bit 32)
            // 0140: 0160 (bit 32=0x01)
            // 0160: 017A (bit 26=0x00000040) + 017C (bit 28=0x00000010)
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 00 80 01>", "41 20 20 00 00 01>", "41 40 00 00 00 01>",
                "41 60 00 00 00 50>", "41 7A 01 00 64 00 00 00 00>", "41 7C 01 01>",
                "41 11 80>", "41 23 0A F0>")
            val readings = mutableListOf<ObdDashboardReading?>()
            val job = launch { ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }) { readings += it } }
            try {
                advanceTimeBy(251)
                assertTrue(port.sent.contains("0111\r"))
                assertEquals(1, port.sent.count { it == "017A\r" })
                assertEquals(1, port.sent.count { it == "017C\r" })
                assertEquals(28_000, readings.last()?.fuelRailKpa)
                assertTrue(logged.any { it.startsWith("OBD_PID pid=017A ") && "status=ok value=-- unit=raw" in it })
                assertTrue(logged.any { it.startsWith("OBD_PID pid=017C ") && "status=invalid_response" in it })
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun autoConnectKeepsCheckingBluetoothAtLowerFrequencyAfterInitialRetries() = runTest {
        mockkObject(ObdDiagnosticRecording)
        io.mockk.mockkStatic(android.os.SystemClock::class)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns null
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            every { android.os.SystemClock.elapsedRealtime() } answers { testScheduler.currentTime }
            var adapterChecks = 0
            val states = mutableListOf<ObdLiveState?>()
            val fap = C4FapState(
                kotlinx.coroutines.flow.MutableStateFlow(null),
                kotlinx.coroutines.flow.MutableStateFlow(com.ruben.launcherruby.utils.McuState()),
                selectedAdapter = { null }
            )
            val readings = ObdDashboardTelemetry.readings(
                context = mockk(relaxed = true),
                saved = "BLE|00:11:22:33:44:55",
                fap = fap,
                power = kotlinx.coroutines.flow.MutableStateFlow(com.ruben.launcherruby.utils.McuState()),
                optionalReadFailures = mutableMapOf(),
                adapterProvider = { adapterChecks++; null },
                ioDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),
                logObd = {}
            )
            val job = launch { readings.collect { states += it } }
            try {
                advanceTimeBy(180_000L)
                assertEquals(12, adapterChecks)
                advanceTimeBy(45_001L)
                assertEquals(13, adapterChecks)
                assertEquals(13, states.count { it?.failure == ObdLiveFailure.BLUETOOTH_UNAVAILABLE })
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            io.mockk.unmockkStatic(android.os.SystemClock::class)
            unmockkObject(ObdDiagnosticRecording)
        }
    }

    @Test fun railPressureTimeoutRecoversWithoutInterruptingRpmAfterReconnect() = runTest {
        val setup = arrayOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 20 00 00 00>")
        val failures = mutableMapOf<Pair<String?, String>, Int>()
        val initial = Port(*setup, "41 0C 0E 10>", "41 23 0A")
        val timeout = launch {
            runCatching { ObdDashboardTelemetry.poll(initial, optionalReadFailures = failures) {} }
        }
        advanceTimeBy(1_251)
        timeout.join()
        assertTrue(initial.closed)
        assertTrue(initial.sent.contains("0123\r"))

        val reconnected = Port(*setup, "41 0C 0E 10>", *Array(120) { "41 0C 1F 40>" }, "41 23 0A F0>")
        val readings = mutableListOf<ObdDashboardReading?>()
        val job = launch {
            ObdDashboardTelemetry.poll(reconnected, adapterVoltageEnabled = { false },
                optionalReadFailures = failures, clockMs = { testScheduler.currentTime }) { readings += it }
        }
        try {
            advanceTimeBy(29_999)
            assertEquals(900, readings.first()?.rpm)
            assertEquals(2_000, readings.last()?.rpm)
            assertEquals(120, readings.size)
            assertFalse(reconnected.sent.contains("0123\r"))
            advanceTimeBy(1)
            runCurrent()
            assertEquals(1, reconnected.sent.count { it == "0123\r" })
            assertEquals(28_000, readings.last()?.fuelRailKpa)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun railPressureRepeatedTimeoutStaysSkippedAfterOneReconnectRetry() = runTest {
        val setup = arrayOf("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
            "41 00 00 10 00 01>", "41 20 20 00 00 00>")
        val failures = mutableMapOf<Pair<String?, String>, Int>()
        val first = Port(*setup, "41 0C 0E 10>", "41 23 0A")
        val firstJob = launch {
            runCatching { ObdDashboardTelemetry.poll(first, optionalReadFailures = failures) {} }
        }
        advanceTimeBy(1_251)
        firstJob.join()
        assertEquals(1, first.sent.count { it == "0123\r" })

        val second = Port(*setup, "41 0C 0E 10>", *Array(120) { "41 0C 1F 40>" }, "41 23 0A")
        val secondJob = launch {
            runCatching {
                ObdDashboardTelemetry.poll(second, adapterVoltageEnabled = { false },
                    optionalReadFailures = failures, clockMs = { testScheduler.currentTime }) {}
            }
        }
        advanceTimeBy(31_500)
        secondJob.join()
        assertEquals(1, second.sent.count { it == "0123\r" })

        val third = Port(*setup, *Array(130) { "41 0C 1F 40>" })
        val thirdJob = launch {
            ObdDashboardTelemetry.poll(third, adapterVoltageEnabled = { false },
                optionalReadFailures = failures, clockMs = { testScheduler.currentTime }) {}
        }
        try {
            advanceTimeBy(32_000)
            assertEquals(0, third.sent.count { it == "0123\r" })
        } finally {
            thirdJob.cancelAndJoin()
        }
    }

    @Test fun dpfExtendedTimeoutDoesNotPoison0160FailureCount() = runTest {
        mockkObject(ObdDiagnosticRecording)
        try {
            every { ObdDiagnosticRecording.acceptingSessionId } returns "rec"
            every { ObdDiagnosticRecording.log(any(), any()) } returns Unit
            val failures = mutableMapOf<Pair<String?, String>, Int>()
            // 0160 announces 017A only; 017A times out (partial reply with no '>').
            val port = Port("ELM327 v2.3>", "OK>", "OK>", "OK>", "OK>",
                "41 00 00 00 00 01>", "41 20 00 00 00 01>", "41 40 00 00 00 01>",
                "41 60 00 00 00 40>", "41 7A 00")
            val job = launch {
                runCatching { ObdDashboardTelemetry.poll(port, adapterVoltageEnabled = { false }, optionalReadFailures = failures) {} }
            }
            advanceTimeBy(1_500)
            job.join()
            assertEquals(null, failures["rec" to "0160"])
            assertEquals(2, failures["rec" to "017A"])
        } finally {
            unmockkObject(ObdDiagnosticRecording)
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
            replies.removeAt(0)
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
