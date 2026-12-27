package com.ruben.launcherruby.hardware.obd

import org.junit.Assert.*
import org.junit.Test

class ObdHexDecoderTest {
    @Test fun indexedFramesWrapOnlyWithinAnUnfinishedDeclaredRecord() {
        val rows = (0..16).joinToString("\r") { "${(it and 15).toString(16)}: 01" }
        assertEquals(listOf(List(17) { 1 }), ObdHexDecoder.parseFrames("011\r$rows"))
        assertEquals(listOf(List(16) { 1 }, listOf(1)), ObdHexDecoder.parseFrames("010\r$rows"))
    }

    @Test fun successfulBusInitializationDoesNotMaskALaterCanError() {
        assertEquals(EcuFailureReason.CAN_ERROR,
            ObdHexDecoder.detectEcuFailureReason("BUS INIT: OK\rCAN ERROR\r>"))
        assertEquals(EcuFailureReason.BUS_INIT_ERROR,
            ObdHexDecoder.detectEcuFailureReason("BUS INIT: ...\rERROR\r>"))
    }

    @Test fun finalRejectionSupersedesPendingAndTruncatedPciCannotSupplyAReason() {
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE,
            ObdHexDecoder.detectEcuFailureReason("7F 01 78\r7F 01 12"))
        assertEquals(EcuFailureReason.UNKNOWN,
            ObdHexDecoder.detectEcuFailureReason("02 7F 01 78"))
    }

    @Test fun splitHexByteIsRejected() {
        assertNull(ObdMode01Pid.RPM.decode("41 0 C0 FA0"))
        assertEquals(1000f, ObdMode01Pid.RPM.decode("410C0FA0"))
        assertEquals(0, ObdHexDecoder.supportedPidMask("41 00 00 00 00 00"))
    }

    @Test fun invalidNewSequenceDoesNotJoinPreviousEcu() {
        assertNull(ObdHexDecoder.extractHexBytes("0: 41 00 BE 3E\r0: ZZ\r1: B8 11\r>", 0x00, 4))
    }

    @Test fun extractHexBytesMatchesHeaderAndSkipsInvalidPrefix() {
        assertEquals(listOf(0x0F, 0xA0), ObdHexDecoder.extractHexBytes("41 0C 0F A0", 0x0C, 2))
        assertEquals(listOf(0x37), ObdHexDecoder.extractHexBytes("41 42 37 18", 0x42, 1))
    }

    @Test
    fun parseVoltageExtractsNumericValueFromVariousFormats() {
        assertEquals(12.4f, ObdHexDecoder.parseVoltage("12.4V")!!, 0.01f)
        assertEquals(14.2f, ObdHexDecoder.parseVoltage("ATRV\r14.2V\r>")!!, 0.01f)
        assertEquals(11.9f, ObdHexDecoder.parseVoltage(" 11.9 v ")!!, 0.01f)
        assertEquals(13.0f, ObdHexDecoder.parseVoltage("13V")!!, 0.01f)
        assertNull(ObdHexDecoder.parseVoltage("?"))
        assertNull(ObdHexDecoder.parseVoltage("NO DATA"))
        assertNull(ObdHexDecoder.parseVoltage("99.9V")) // Exceeds 30V automotive sanity bound
        assertNull(ObdHexDecoder.parseVoltage("-5.0V"))
        assertNull(ObdHexDecoder.parseVoltage("- 12.4V"))
        assertNull(ObdHexDecoder.parseVoltage("Adapter 12 v1.5")) // False positive prevented
    }

    @Test
    fun textStatusLinesDoNotInjectPhantomNibbles() {
        // "SEARCHING..." has 3 hex chars ('E','A','C'). If not filtered, it shifts alignment by 1 nibble.
        val searchingResponse = "SEARCHING...\r41 00 BE 3E B8 11\r>"
        val bytes = ObdHexDecoder.extractHexBytes(searchingResponse, 0x00, 4)
        assertNotNull(bytes)
        assertEquals(listOf(0xBE, 0x3E, 0xB8, 0x11), bytes)

        // "BUS INIT: ...ERROR" contains status text that must be dropped
        val busInitResponse = "BUS INIT: ...ERROR\r41 0C 0F A0\r>"
        assertEquals(1000f, ObdMode01Pid.RPM.decode(busInitResponse))
    }

    @Test
    fun decodeRpmCalculatesRpmCorrectly() {
        // ((0x0F * 256) + 0xA0) / 4 = (3840 + 160) / 4 = 1000 RPM
        assertEquals(1000f, ObdMode01Pid.RPM.decode("41 0C 0F A0"))
        // Compact without spaces
        assertEquals(1000f, ObdMode01Pid.RPM.decode("410C0FA0"))
        // Ralentí habitual DV6: 800 RPM ((0x0C * 256) + 0x80) / 4 = 3200 / 4 = 800
        assertEquals(800f, ObdMode01Pid.RPM.decode("41 0C 0C 80\r>"))
        // Engine off: 0 RPM
        assertEquals(0f, ObdMode01Pid.RPM.decode("41 0C 00 00"))
        // Invalid or corrupted
        assertNull(ObdMode01Pid.RPM.decode("41 0C 0F")) // Truncated
        assertNull(ObdMode01Pid.RPM.decode("NO DATA"))
        assertNull(ObdMode01Pid.RPM.decode("?"))
    }

    @Test
    fun multiFrameIsoTpResponsesDoNotShiftByteOffsets() {
        // Multi-frame ISO-TP response with frame sequence counters (0:, 1:)
        val multiFrame = "0: 41 00 BE 3E B8 11\r1: AA BB CC DD EE FF\r>"
        val bytes = ObdHexDecoder.extractHexBytes(multiFrame, 0x00, 4)
        assertNotNull(bytes)
        assertEquals(4, bytes!!.size)
        assertEquals(0xBE, bytes[0])
        assertEquals(0x3E, bytes[1])
        assertEquals(0xB8, bytes[2])
        assertEquals(0x11, bytes[3])
    }

    @Test
    fun isPidSupportedEvaluatesStandardPidBitmaskCorrectly() {
        // BE 3E B8 11 in binary:
        // Byte 0: 0xBE = 1011 1110 -> PIDs 01, 03, 04, 05, 06, 07 supported; 02, 08 unsupported
        // Byte 1: 0x3E = 0011 1110 -> PIDs 0B, 0C, 0D, 0E, 0F supported; 09, 0A, 10 unsupported
        val rawPid00 = "41 00 BE 3E B8 11"
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x04)) // Engine Load (bit 4 of byte 0)
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x05)) // Coolant Temp (bit 3 of byte 0)
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x0C)) // RPM (bit 4 of byte 1)
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x0D)) // Speed (bit 3 of byte 1)

        assertFalse(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x02)) // Freeze frame DTC
        assertFalse(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x08))
        assertFalse(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0x09))
        assertFalse(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(rawPid00), 0xFF)) // Out of 01-20 range
    }

    @Test
    fun decodeCoolantCalculatesDegreesCelsiusCorrectly() {
        // 0x78 = 120 -> 120 - 40 = 80 °C
        assertEquals(80, ObdMode01Pid.COOLANT.decode("41 05 78"))
        // Compact without spaces: 0x82 = 130 -> 130 - 40 = 90 °C
        assertEquals(90, ObdMode01Pid.COOLANT.decode("410582"))
        // Freezing: 0x28 = 40 -> 40 - 40 = 0 °C
        assertEquals(0, ObdMode01Pid.COOLANT.decode("41 05 28"))
        // Sub-zero: 0x1E = 30 -> 30 - 40 = -10 °C
        assertEquals(-10, ObdMode01Pid.COOLANT.decode("41 05 1E"))
        assertNull(ObdMode01Pid.COOLANT.decode("NO DATA"))
        assertNull(ObdMode01Pid.COOLANT.decode("41 05")) // Truncated
    }

    @Test
    fun decodeSpeedCalculatesKmhCorrectly() {
        // 0x32 = 50 km/h
        assertEquals(50, ObdMode01Pid.SPEED.decode("41 0D 32"))
        // 0x00 = 0 km/h
        assertEquals(0, ObdMode01Pid.SPEED.decode("410D00"))
        // Highway: 0x78 = 120 km/h
        assertEquals(120, ObdMode01Pid.SPEED.decode("41 0D 78\r>"))
        assertNull(ObdMode01Pid.SPEED.decode("NO DATA"))
    }

    @Test
    fun decodeEngineLoadCalculatesPercentCorrectly() {
        // 0x80 = 128 -> 128 * 100 / 255 = 50.196%
        assertEquals(50.2f, ObdMode01Pid.LOAD.decode("41 04 80")!!.toFloat(), 0.1f)
        // 0xFF = 255 -> 100%
        assertEquals(100.0f, ObdMode01Pid.LOAD.decode("4104FF")!!.toFloat(), 0.01f)
        // 0x00 = 0%
        assertEquals(0.0f, ObdMode01Pid.LOAD.decode("41 04 00")!!.toFloat(), 0.01f)
        assertNull(ObdMode01Pid.LOAD.decode("NO DATA"))
    }

    @Test
    fun recordingPidsDecodeFuelRateAndMassAirFlowInTheirOwnUnits() {
        assertEquals("015E", ObdMode01Pid.FUEL_RATE.command)
        assertEquals("L/h", ObdMode01Pid.FUEL_RATE.unit)
        assertEquals(12.85, ObdMode01Pid.FUEL_RATE.decode("41 5E 01 01"))
        assertEquals("0110", ObdMode01Pid.MAF.command)
        assertEquals("g/s", ObdMode01Pid.MAF.unit)
        assertEquals(2.57, ObdMode01Pid.MAF.decode("41 10 01 01"))
    }

    @Test
    fun recordingScaleLimitsRequireCompleteRepliesAndPositiveMaximum() {
        val mapMax = ObdMode01Pid.MAP_MAX.decode("41 4F 01 02 03 28")
        val mafMax = ObdMode01Pid.MAF_MAX.decode("41 50 32 00 00 00")
        assertEquals(400, mapMax)
        assertEquals(500, mafMax)
        assertNull(ObdMode01Pid.MAP_MAX.decode("41 4F 01 02 03"))
        assertEquals(200.0, ObdMode01Pid.MAP.variableScale(127.5, mapMax)!!, 0.0001)
        assertEquals(250.0, ObdMode01Pid.MAF.variableScale(327.675, mafMax)!!, 0.0001)
        assertNull(ObdMode01Pid.MAP.variableScale(100, 0))
        assertNull(ObdMode01Pid.MAF.variableScale(null, mafMax))
        // Multi-ECU identical values succeed; conflicting values fail closed.
        assertEquals(400, ObdMode01Pid.MAP_MAX.decode("41 4F 00 00 00 28\r41 4F 01 02 03 28\r>"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("41 4F 00 00 00 00\r41 4F 00 00 00 28\r>"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("006\r0: 41 4F 00 00 00 28\r006\r0: 41 4F 00 00 00 32\r>"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("008\r0: 41 4F 00 00 00 28\r"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("41 4F 00 00 00 28\r008\r0: 41 4F 00 00\r>"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("005\r0: 41 4F 00 00 00 28\r>"))
        assertEquals(400, ObdMode01Pid.MAP_MAX.decode("006\r0: 41 4F 00 00 00 28 FF\r>"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("41 4F 00 00\r41 4F 00 00 00 28\r>"))
        assertNull(ObdMode01Pid.MAP_MAX.decode("CAN ERROR\r41 4F 00 00 00 28\r>"))
        assertEquals(500, ObdMode01Pid.MAF_MAX.decode("41 50 32 00 00 00\r41 50 32 01 02 03\r>"))
        assertNull(ObdMode01Pid.MAF_MAX.decode("41 50 00 00 00 00\r41 50 32 00 00 00\r>"))
    }

    @Test
    fun milStatusAndDistanceDecodePerSaeJ1979() {
        assertEquals(0, ObdMode01Pid.MIL_STATUS.decode("41 01 00 07 65 00"))
        assertEquals(false, ObdHexDecoder.decodeMilOn("41 01 00 07 65 00"))
        assertEquals(0, ObdMode01Pid.MIL_STATUS.decode("41 01 80 07 65 00"))
        assertEquals(true, ObdHexDecoder.decodeMilOn("41 01 80 07 65 00"))
        assertEquals(2, ObdMode01Pid.MIL_STATUS.decode("41 01 82 07 65 00"))
        assertEquals(true, ObdHexDecoder.decodeMilOn("41 01 82 07 65 00"))
        // Multi-ECU aggregation: a clean secondary module must not mask an engine fault.
        assertEquals(2, ObdMode01Pid.MIL_STATUS.decode("41 01 00 00 00 00\r41 01 82 07 65 00\r>"))
        assertEquals(true, ObdHexDecoder.decodeMilOn("41 01 00 00 00 00\r41 01 82 07 65 00\r>"))
        assertNull(ObdMode01Pid.MIL_STATUS.decode("41 01 82 07 65"))
        assertNull(ObdHexDecoder.decodeMilOn("41 01 82 07 65"))
        assertEquals(0x012C, ObdMode01Pid.MIL_DISTANCE.decode("41 21 01 2C"))
        assertEquals(45, ObdMode01Pid.MIL_DISTANCE.decode("41 21 00 00\r41 21 00 2D\r>"))
        assertEquals(65_535, ObdMode01Pid.MIL_DISTANCE.decode("41 21 FF FF"))
        assertNull(ObdMode01Pid.MIL_DISTANCE.decode("41 21 01"))
    }

    @Test
    fun fuelRailPressureDecodesKpaPerSaeJ1979() {
        assertEquals(28_000, ObdMode01Pid.FUEL_RAIL_PRESSURE.decode("41 23 0A F0>"))
        assertNull(ObdMode01Pid.FUEL_RAIL_PRESSURE.decode("41 23 0A"))
    }

    @Test
    fun detectEcuFailureReasonExtractsTypedEnum() {
        assertEquals(EcuFailureReason.NO_DATA, ObdHexDecoder.detectEcuFailureReason("NO DATA"))
        assertEquals(EcuFailureReason.UNABLE_TO_CONNECT, ObdHexDecoder.detectEcuFailureReason("UNABLE TO CONNECT"))
        assertEquals(EcuFailureReason.BUS_INIT_ERROR, ObdHexDecoder.detectEcuFailureReason("BUS INIT: ...ERROR"))
        assertEquals(EcuFailureReason.CAN_ERROR, ObdHexDecoder.detectEcuFailureReason("CAN ERROR"))
        assertEquals(EcuFailureReason.UNKNOWN, ObdHexDecoder.detectEcuFailureReason("41 00 BE 3E B8 11"))
    }

    @Test
    fun truncatedFrameFromOneEcuIsNotCompletedWithBytesFromAnotherEcu() {
        // ECU 1 sends truncated RPM frame (only 1 payload byte 0x0F instead of 2).
        // ECU 2 sends valid RPM frame (0x0E 0x20 = 904 RPM).
        // Truncated frame must be rejected without borrowing bytes from ECU 2.
        val multiEcuWithTruncation = "41 0C 0F\r41 0C 0E 20\r>"
        val rpm = ObdMode01Pid.RPM.decode(multiEcuWithTruncation)
        assertEquals(904f, rpm)
    }

    @Test
    fun isolatedTruncatedFrameReturnsNull() {
        assertNull(ObdMode01Pid.RPM.decode("41 0C 0F\r>"))
        assertNull(ObdHexDecoder.extractHexBytes("41 00 BE 3E\r>", 0x00, 4))
    }

    @Test
    fun unalignedHexNibblesAcrossBytesDoNotMatchHeader() {
        // "04 10 CC" has characters '4' and '1' adjacent in text, but they span byte boundaries.
        // It must NOT match Mode 01 PID 0C (0x41, 0x0C).
        assertNull(ObdMode01Pid.RPM.decode("04 10 CC\r>"))
    }

    @Test
    fun multiEcuResponsesDoNotCrossFrameBoundaries() {
        val multiEcu = "41 00 BE 3E B8 11\r41 00 80 00 00 00\r>"
        val bytes = ObdHexDecoder.extractHexBytes(multiEcu, 0x00, 4)
        assertNotNull(bytes)
        assertEquals(listOf(0xBE, 0x3E, 0xB8, 0x11), bytes)
    }

    @Test
    fun isoTpAssemblyRejectsMissingSequenceFrames() {
        // Line 0 followed by line 2 (line 1 is missing) -> must be rejected as an incomplete sequence
        val missingLine1 = "0: 41 00 BE 3E\r2: B8 11\r>"
        assertNull(ObdHexDecoder.extractHexBytes(missingLine1, 0x00, 4))

        // Contiguous sequence: 0 followed by 1 -> accepted
        val contiguous = "0: 41 00 BE 3E\r1: B8 11\r>"
        assertEquals(listOf(0xBE, 0x3E, 0xB8, 0x11), ObdHexDecoder.extractHexBytes(contiguous, 0x00, 4))

        // Aborted multi-frame sequence interrupted by adapter error must NOT flush frame 0
        assertNull(ObdHexDecoder.extractHexBytes("0: 41 00 BE 3E B8 11\rNO DATA\r>", 0x00, 4))
        assertNull(ObdHexDecoder.extractHexBytes("0: 41 4F 00 00 00 28\rCAN ERROR\r>", 0x4F, 4))
    }

    @Test
    fun isPidSupportedCombinesCapabilitiesAcrossMultipleEcus() {
        // ECU 1 (e.g. TCM) only supports Speed (PID 0D: byte 1 bit 3 = 0x08)
        // ECU 2 (e.g. Engine ECM) supports RPM (PID 0C: byte 1 bit 4 = 0x10), Coolant (PID 05), Load (PID 04)
        val multiEcuPids00 = "41 00 00 08 00 00\r41 00 BE 36 B8 11\r>"

        // RPM is supported by ECU 2 (not ECU 1)
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(multiEcuPids00), 0x0C))
        // Coolant is supported by ECU 2 (not ECU 1)
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(multiEcuPids00), 0x05))
        // Speed is supported only by ECU 1
        assertTrue(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(multiEcuPids00), 0x0D))
        // Unsupported PID across both (e.g. PID 02 Freeze Frame DTC: bit 6 of byte 0)
        assertFalse(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(multiEcuPids00), 0x02))
    }

    @Test
    fun negativeResponsesAndMalformedFramesAreNotAcceptedAsPositiveMode01() {
        // Malformed frame starting with Negative Response header (7F 01)
        // containing '41 00' at offset 2 must NOT be treated as a positive 0100 response
        val malformedNegativeResponse = "7F 01 41 00 BE 1F AA BB\r>"
        assertNull(ObdHexDecoder.extractHexBytes(malformedNegativeResponse, 0x00, 4))
        assertFalse(ObdHexDecoder.isPidSupported(ObdHexDecoder.supportedPidMask(malformedNegativeResponse), 0x0C))

        // Standard negative response: 7F 01 11 (Service Not Supported)
        val nrc11 = "7F 01 11\r>"
        assertNull(ObdHexDecoder.extractHexBytes(nrc11, 0x00, 4))
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason(nrc11))

        // Negative response to RPM: 7F 01 12 (SubFunction Not Supported)
        val nrcRpm = "7F 01 12\r>"
        assertNull(ObdMode01Pid.RPM.decode(nrcRpm))
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason(nrcRpm))

        // Malformed data with 41 0C at arbitrary offset
        val randomOffset = "12 34 41 0C 0F A0\r>"
        assertNull(ObdMode01Pid.RPM.decode(randomOffset))

        // Valid Single Frame with ISO-TP PCI length byte (e.g. 04 41 0C 0F A0)
        val pciSingleFrame = "04 41 0C 0F A0\r>"
        assertEquals(1000f, ObdMode01Pid.RPM.decode(pciSingleFrame))
    }

    @Test
    fun singleFramePciLengthMustCoverServicePidAndDataBytes() {
        // Declared length 1 byte (only covers 0x41), must NOT decode RPM from remaining buffer noise
        assertNull(ObdMode01Pid.RPM.decode("01 41 0C 1A F8\r>"))

        // Declared length 3 bytes (0x41, 0x0C + 1 byte data = 3 total bytes), insufficient for 2-byte RPM
        assertNull(ObdMode01Pid.RPM.decode("03 41 0C 1A F8\r>"))

        // Declared length 3 bytes is sufficient for 1-byte Coolant (0x41, 0x05 + 1 byte = 3 bytes)
        // 0x78 = 120 -> 120 - 40 = 80 °C
        assertEquals(80, ObdMode01Pid.COOLANT.decode("03 41 05 78 AA AA\r>"))

        // Declared length 4 bytes covers RPM (0x41, 0x0C + 2 bytes = 4 bytes) with trailing CAN padding (AA AA AA)
        // ((0x0F * 256) + 0xA0) / 4 = 1000 RPM
        assertEquals(1000f, ObdMode01Pid.RPM.decode("04 41 0C 0F A0 AA AA AA\r>"))

        // Declared length 4 bytes, but physically truncated in buffer before declared length
        assertNull(ObdMode01Pid.RPM.decode("04 41 0C 0F\r>"))

        // Declared length 6 bytes for PID 00 bitmask (0x41, 0x00 + 4 bytes = 6 bytes)
        val pciPid00 = "06 41 00 BE 3E B8 11 AA\r>"
        val bytes = ObdHexDecoder.extractHexBytes(pciPid00, 0x00, 4)
        assertNotNull(bytes)
        assertEquals(listOf(0xBE, 0x3E, 0xB8, 0x11), bytes)
    }

    @Test
    fun detectEcuFailureReasonValidatesCompleteNegativeResponseFrames() {
        // Truncated positive response with bytes 7F 01 in payload must NOT be classified as negative response
        assertEquals(EcuFailureReason.UNKNOWN, ObdHexDecoder.detectEcuFailureReason("41 00 7F 01\r>"))

        // Negative response with variable/multiple spaces between tokens must be recognized
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason("7F  01 12\r>"))
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason("7F   01   12\r>"))

        // Standard valid negative responses with NRC code
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason("7F 01 11\r>"))
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason("7F 01 12\r>"))

        // ISO-TP Single Frame negative response with NRC code
        assertEquals(EcuFailureReason.NEGATIVE_RESPONSE, ObdHexDecoder.detectEcuFailureReason("03 7F 01 12\r>"))

        // Truncated negative response missing NRC code must NOT be classified as valid negative response
        assertEquals(EcuFailureReason.UNKNOWN, ObdHexDecoder.detectEcuFailureReason("7F 01\r>"))
    }
}
