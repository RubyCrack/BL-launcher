package com.ruben.launcherruby.hardware.obd

import java.util.Locale

internal enum class EcuFailureReason {
    NO_DATA,
    UNABLE_TO_CONNECT,
    BUS_INIT_ERROR,
    CAN_ERROR,
    NEGATIVE_RESPONSE,
    TIMEOUT,
    ADAPTER_TIMEOUT,
    SEND_TIMEOUT,
    UNKNOWN
}

/**
 * Pure decoder for ELM327 / OBD-II Mode 01 diagnostic frames.
 * Decodes standard SAE J1979 PIDs without relying on external services or heap allocations.
 */
internal object ObdHexDecoder {

    // Anchored to line boundaries to prevent false matches against adapter version strings (e.g. "v1.5")
    private val VOLTAGE_REGEX = Regex("""(?i)(?:^|[\r\n])\s*([0-9]{1,2}(?:\.[0-9]{1,2})?)\s*V\s*(?:[\r\n>]|$)""")

    fun parseVoltage(raw: String): Float? {
        val match = VOLTAGE_REGEX.find(raw) ?: return null
        val value = match.groupValues[1].toFloatOrNull() ?: return null
        return if (value in 0.0f..30.0f) value else null
    }

    /**
     * Extracts byte values following Mode 01 PID header (0x41, <PID>).
     * Validates frame integrity: checks byte alignment and ensures the frame
     * has sufficient payload bytes without crossing into other ECU frames.
     */
    fun extractHexBytes(raw: String, pidHex: String, expectedBytes: Int): List<Int>? {
        val pidInt = pidHex.toIntOrNull(16) ?: return null
        val frames = parseFrames(raw)
        for (frame in frames) {
            val payload = extractFramePayload(frame, pidInt, expectedBytes)
            if (payload != null) return payload
        }
        return null
    }

    private fun extractFramePayload(frame: List<Int>, targetPid: Int, expectedBytes: Int): List<Int>? {
        if (frame.isEmpty() || frame[0] == 0x7F) return null

        val payloadStart: Int
        val availableBytes: Int

        when {
            // Standard Mode 01 diagnostic payload (ATH0 default): [0x41, targetPid, payload...]
            frame.size >= 2 && frame[0] == 0x41 && frame[1] == targetPid -> {
                payloadStart = 2
                availableBytes = frame.size - 2
            }
            // Single Frame with ISO-TP PCI length byte: [PCI length 1..7, 0x41, targetPid, payload...]
            frame.size >= 3 && frame[0] in 1..7 && frame[1] == 0x41 && frame[2] == targetPid -> {
                val pciLength = frame[0]
                if (frame.size < 1 + pciLength) return null
                val pciDataBytes = pciLength - 2
                if (pciDataBytes < expectedBytes) return null
                payloadStart = 3
                availableBytes = pciDataBytes
            }
            else -> return null
        }

        if (availableBytes < expectedBytes) return null
        return frame.subList(payloadStart, payloadStart + expectedBytes)
    }

    /**
     * Checks if a standard PID (0x01 to 0x20) is supported based on Mode 01 PID 00 response bitmasks.
     * Evaluates all responding ECUs: if ANY ECU supports the PID, returns true so the telemetry query is issued.
     */
    fun supportedPidMask(raw: String): Int? {
        var mask: Int? = null
        for (frame in parseFrames(raw)) {
            val payload = extractFramePayload(frame, 0x00, 4) ?: continue
            val ecuMask = payload.fold(0) { bits, byte -> (bits shl 8) or byte }
            mask = (mask ?: 0) or ecuMask
        }
        return mask
    }

    fun isPidSupported(mask: Int?, pid: Int): Boolean =
        mask != null && pid in 1..32 && (mask and (1 shl (32 - pid))) != 0

    fun decodeRpm(raw: String): Int? {
        val bytes = extractHexBytes(raw, "0C", 2) ?: return null
        val rpm = ((bytes[0] shl 8) or bytes[1]) / 4
        return rpm
    }

    fun decodeCoolant(raw: String): Int? {
        val bytes = extractHexBytes(raw, "05", 1) ?: return null
        val degC = bytes[0] - 40
        return degC
    }

    fun decodeSpeed(raw: String): Int? {
        val bytes = extractHexBytes(raw, "0D", 1) ?: return null
        val kmh = bytes[0]
        return kmh
    }

    fun decodeEngineLoad(raw: String): Float? {
        val bytes = extractHexBytes(raw, "04", 1) ?: return null
        val load = (bytes[0] * 100.0f) / 255.0f
        return load
    }

    fun detectEcuFailureReason(raw: String): EcuFailureReason {
        val upper = raw.uppercase(Locale.US)
        return when {
            "NO DATA" in upper -> EcuFailureReason.NO_DATA
            "UNABLE TO CONNECT" in upper -> EcuFailureReason.UNABLE_TO_CONNECT
            "BUS INIT" in upper && "ERROR" in upper -> EcuFailureReason.BUS_INIT_ERROR
            "CAN ERROR" in upper -> EcuFailureReason.CAN_ERROR
            hasValidNegativeResponse(raw) -> EcuFailureReason.NEGATIVE_RESPONSE
            else -> EcuFailureReason.UNKNOWN
        }
    }

    private fun hasValidNegativeResponse(raw: String): Boolean {
        for (frame in parseFrames(raw)) {
            val isNegative = when {
                frame.size >= 3 && frame[0] == 0x7F && frame[1] == 0x01 -> true
                frame.size >= 4 && frame[0] in 3..7 && frame.size >= 1 + frame[0] &&
                    frame[1] == 0x7F && frame[2] == 0x01 -> true
                else -> false
            }
            if (isNegative) return true
        }
        return false
    }

    /**
     * Parses a raw ELM327 response into discrete frames, preserving frame boundaries.
     * Groups ISO-TP multi-frame lines (0:, 1:, ...) together into a single assembled frame.
     */
    fun parseFrames(raw: String): List<List<Int>> {
        val frames = mutableListOf<List<Int>>()
        var currentIsoTp: MutableList<Int>? = null
        var expectedIsoTpSeq = -1

        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val colonIdx = trimmed.indexOf(':')
            val isIsoTp = colonIdx in 1..2 && trimmed.substring(0, colonIdx).all {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
            }

            if (isIsoTp) {
                val seqNum = trimmed.substring(0, colonIdx).toIntOrNull(16) ?: -1
                val payloadStr = trimmed.substring(colonIdx + 1)
                val lineBytes = parseHexLine(payloadStr)
                if (lineBytes == null) {
                    currentIsoTp = null
                    expectedIsoTpSeq = -1
                    continue
                }
                if (seqNum == 0) {
                    currentIsoTp?.let { if (it.isNotEmpty()) frames += it }
                    currentIsoTp = lineBytes.toMutableList()
                    expectedIsoTpSeq = 1
                } else if (currentIsoTp != null && seqNum == expectedIsoTpSeq) {
                    currentIsoTp.addAll(lineBytes)
                    expectedIsoTpSeq = (expectedIsoTpSeq + 1) and 0x0F
                } else {
                    // Missing sequence lines or orphan frame: reject incomplete sequence
                    currentIsoTp = null
                    expectedIsoTpSeq = -1
                }
            } else {
                if (trimmed.any { it in 'g'..'z' || it in 'G'..'Z' || it == '?' || it == '.' }) continue
                currentIsoTp?.let { if (it.isNotEmpty()) frames += it }
                currentIsoTp = null
                expectedIsoTpSeq = -1

                val lineBytes = parseHexLine(trimmed)
                if (lineBytes != null && lineBytes.isNotEmpty()) {
                    frames += lineBytes
                }
            }
        }
        currentIsoTp?.let { if (it.isNotEmpty()) frames += it }
        return frames
    }

    private fun parseHexLine(str: String): List<Int>? {
        val bytes = ArrayList<Int>(str.length / 2)
        var high: Int? = null
        for (ch in str) {
            if (ch.isWhitespace() || ch == '>') {
                if (high != null) return null
                continue
            }
            val digit = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'A'..'F' -> ch - 'A' + 10
                in 'a'..'f' -> ch - 'a' + 10
                else -> return null
            }
            if (high == null) high = digit
            else {
                bytes.add((high shl 4) or digit)
                high = null
            }
        }
        return bytes.takeIf { high == null && it.isNotEmpty() }
    }
}
