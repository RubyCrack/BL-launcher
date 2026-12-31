package com.ruben.launcherruby.hardware.obd

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class C4EolysProbeTest {
    private val commands = mutableListOf<String>()
    private val replies = mutableMapOf(
        "10C0" to "601 02 50 C0",
        "21D7" to "601 07 61 D7 96 85 74 97 80",
        "21D0" to "NO DATA",
        "21D4" to "601 03 61 D4 59",
        "17FF00" to "601 10 08 57 02 14 34 27 98\r601 21 11 80",
        "1081" to "601 02 50 81"
    )

    private suspend fun exchange(command: String): String {
        commands += command
        if (command.startsWith("AT")) return "OK"
        return replies[command] ?: throw IOException("lost prompt")
    }

    @Test fun identifiedE5ReadsPercentAndFaultsWithTheirStatusThenExits() = runBlocking {
        val report = C4EolysProbe.read(wallClockMs = { 2_000L }, exchange = ::exchange)
        assertEquals(C4EolysReport("9685749780", 89, ObdDtcStatus.OK,
            ObdDtcReport("17", "601", listOf(ObdDtcCode("P1434", 0x27), ObdDtcCode("B1811", 0x80)), ObdDtcStatus.OK),
            readAtMillis = 2_000L), report)
        assertEquals(listOf("ATSH6C1", "ATCRA601", "ATCAF1", "ATCFC1", "ATFCSH6C1", "ATFCSD300000", "ATFCSM1",
            "10C0", "21D7", "21D4", "17FF00", "1081"), commands)
    }

    @Test fun tiE6UsesD0AndDistinguishesZeroPercentFromNoFaultReply() = runBlocking {
        replies["21D7"] = "601 03 7F 21 12"
        replies["21D0"] = "601 07 61 D0 98 02 96 11 80"
        replies["21D4"] = "601 03 61 D4 00"
        replies["17FF00"] = "NO DATA"
        val report = C4EolysProbe.read(exchange = ::exchange)
        assertEquals("9802961180", report.partNumber)
        assertEquals(0, report.percent)
        assertEquals(ObdDtcStatus.NO_DATA, report.faults?.status)
    }

    @Test fun unknownOrForeignReferencesNeverAuthorizeLevelOrFaultQueries() = runBlocking {
        val cases = listOf(
            "688 07 61 D7 96 85 74 97 80" to C4EolysReport(status = ObdDtcStatus.INVALID),
            "601 07 61 D7 96 85 74 97 8A" to C4EolysReport(partNumber = "968574978A", status = ObdDtcStatus.UNVALIDATED),
            "601 07 61 D0 96 85 74 97 80" to C4EolysReport(status = ObdDtcStatus.INVALID),
            "601 07 61 D7 96 85 74 97 89" to C4EolysReport(partNumber = "9685749789", status = ObdDtcStatus.UNVALIDATED)
        )
        for ((raw, expected) in cases) {
            replies["21D7"] = raw
            assertEquals(expected, C4EolysProbe.read(exchange = ::exchange))
            assertEquals("1081", commands.last())
        }
        assertFalse("21D4" in commands || "17FF00" in commands)
    }

    @Test fun invalidPercentageDoesNotHideValidZeroFaultResponse() = runBlocking {
        replies["21D4"] = "601 03 61 D4 65"
        replies["17FF00"] = "601 02 57 00"
        val report = C4EolysProbe.read(exchange = ::exchange)
        assertNull(report.percent)
        assertNull(report.readAtMillis)
        assertEquals(ObdDtcStatus.INVALID, report.status)
        assertEquals(ObdDtcReport("17", "601", emptyList(), ObdDtcStatus.OK), report.faults)
    }

    @Test fun lostPromptPreservesCompletedReadsAndSendsNothingFurther() = runBlocking {
        for (command in listOf("1081", "17FF00")) {
            replies.remove(command)
            var saved: C4EolysReport? = null
            try {
                C4EolysProbe.read(onReading = { saved = it }, wallClockMs = { 2_000L }, exchange = ::exchange)
                fail()
            } catch (_: IOException) {
                assertEquals(89, saved?.percent)
                assertEquals(2_000L, saved?.readAtMillis)
                assertEquals(command == "1081", saved?.faults != null)
                assertEquals(command, commands.last())
            }
        }
    }

    @Test fun fatalStatusFailsClosedAndTimeoutOnLevelPreservesValidatedPart() = runBlocking {
        replies["21D4"] = "601 03 61 D4 59\rCAN ERROR"
        val report = C4EolysProbe.read(exchange = ::exchange)
        assertEquals(ObdDtcStatus.INVALID, report.status)
        assertNull(report.percent)

        replies.remove("21D4")
        var saved: C4EolysReport? = null
        try {
            C4EolysProbe.read({ saved = it }) { command ->
                if (command.startsWith("AT")) "$command\rOK" else exchange(command)
            }
            fail()
        } catch (_: IOException) {
            assertEquals("9685749780", saved?.partNumber)
            assertNull(saved?.percent)
        }
    }
}
