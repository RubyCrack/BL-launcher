package com.ruben.launcherruby.hardware.obd

import org.junit.Assert.assertEquals
import org.junit.Test

class ObdDtcTest {
    @Test fun psaRequiresCorrectSourceAndAStatusBytePerCode() {
        val raw = "601 05 57 01 14 34 27\r688 05 57 01 14 35 80"
        assertEquals(ObdDtcReport("17", "688", listOf(ObdDtcCode("P1435", 0x80)), ObdDtcStatus.OK),
            ObdDtc.decodePsa("688", raw))
        assertEquals(ObdDtcStatus.INVALID, ObdDtc.decodePsa("688", "688 04 57 01 14 34").status)
        assertEquals(ObdDtcStatus.INVALID, ObdDtc.decodePsa("601", "688 02 57 00").status)
    }

    @Test fun interleavedRepliesKeepTheirCanIdAndIgnorePadding() {
        val raw = "03\rSEARCHING...\r7E8 10 0A 43 04 14 34 14 35\r7E9 02 43 00 AA AA AA AA AA\r" +
            "7E8 21 98 11 C1 21 AA AA AA\r>"
        assertEquals(listOf(
            ObdDtcReport("03", "7E8", listOf("P1434", "P1435", "B1811", "U0121").map { ObdDtcCode(it) }, ObdDtcStatus.OK),
            ObdDtcReport("03", "7E9", emptyList(), ObdDtcStatus.OK)
        ), ObdDtc.decode("03", raw))
    }

    @Test fun pendingResponseCanPrecedeFinalReplyForTheSameMode() {
        val raw = "7e8 03 7f 07 78\r7e80447014abc\r7ea 03 7F 07 11"
        assertEquals(listOf(
            ObdDtcReport("07", "7E8", listOf(ObdDtcCode("C0ABC")), ObdDtcStatus.OK),
            ObdDtcReport("07", "7EA", emptyList(), ObdDtcStatus.REJECTED)
        ), ObdDtc.decode("07", raw))
    }

    @Test fun noReplyIsDistinctFromZeroPermanentCodes() {
        assertEquals(ObdDtcStatus.NO_DATA, ObdDtc.decode("0A", "NO DATA\r>").single().status)
        assertEquals(ObdDtcReport("0A", "7E8", emptyList(), ObdDtcStatus.OK),
            ObdDtc.decode("0A", "7E8 02 4A 00").single())
    }

    @Test fun psaReplyIgnoresSearchingLine() {
        assertEquals(ObdDtcStatus.NO_DATA, ObdDtc.decodePsa("601", "SEARCHING...\rNO DATA\r>").status)
        assertEquals(ObdDtcStatus.OK, ObdDtc.decodePsa("601", "SEARCHING...\r601 02 57 00\r>").status)
    }

    @Test fun incompleteOrUnrelatedRepliesNeverProduceCodesOrAnAllClear() {
        for (raw in listOf(
            "688 02 43 00", "43 00", "7E8 02 47 00", "7E8 03 7F 07 11", "7E8 03 7F 03 78",
            "7E8 04 43 01 14", "7E8 04 43 01 00 00", "7E8 04 43 00 14 35", "7E8 02 43 01",
            "7E8 02 43 00\r7E8 02 43 00", "7E8 10 08 43 03 14 34 14 35\r7E8 22 14 45",
            "7E8 10 08 43 03 14 34 14 35\r7E9 21 14 45", "7E8 04 43 01 1 4 34"
        )) {
            for (report in ObdDtc.decode("03", raw)) {
                assertEquals(raw, ObdDtcStatus.INVALID, report.status)
                assertEquals(raw, emptyList<ObdDtcCode>(), report.codes)
            }
        }
    }

    @Test fun fatalAdapterStatusFailsClosedAndOkLineIsIgnored() {
        for (status in listOf("CAN ERROR", "BUFFER FULL", "STOPPED", "LV RESET")) {
            val eobd = ObdDtc.decode("03", "7E8 02 43 00\r$status>")
            assertEquals(status, listOf(ObdDtcReport("03", null, emptyList(), ObdDtcStatus.INVALID)), eobd)
            assertEquals(status, ObdDtcStatus.INVALID, ObdDtc.decodePsa("601", "601 02 57 00\r$status>").status)
        }
        assertEquals(ObdDtcReport("03", "7E8", emptyList(), ObdDtcStatus.OK),
            ObdDtc.decode("03", "7E8 02 43 00\rOK>").single())
        assertEquals(ObdDtcStatus.INVALID, ObdDtc.decodePsa("601", "60103 61 D4 59").status)
    }
}
