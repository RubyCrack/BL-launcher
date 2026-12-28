package com.ruben.launcherruby.hardware.obd

import java.util.Locale

internal enum class EcuFailureReason {
    NO_DATA,
    UNABLE_TO_CONNECT,
    BUS_INIT_ERROR,
    CAN_ERROR,
    NEGATIVE_RESPONSE,
    RESPONSE_PENDING,
    TIMEOUT,
    ADAPTER_TIMEOUT,
    SEND_TIMEOUT,
    UNKNOWN
}

internal enum class ObdMode01Pid(
    val id: Int,
    val unit: String,
    private val byteCount: Int = 1,
    val recordingOnly: Boolean = false
) {
    RPM(0x0C, "rpm", 2),
    MAP(0x0B, "kPa"),
    COOLANT(0x05, "C"),
    INTAKE(0x0F, "C"),
    OIL(0x5C, "C"),
    LOAD(0x04, "%"),
    THROTTLE(0x11, "%"),
    BAROMETRIC(0x33, "kPa"),
    VOLTAGE(0x42, "V", 2),
    SPEED(0x0D, "km/h"),
    FUEL_RATE(0x5E, "L/h", 2, recordingOnly = true),
    FUEL_RAIL_PRESSURE(0x23, "kPa", 2),
    MAF(0x10, "g/s", 2),
    MAP_MAX(0x4F, "kPa", 4, recordingOnly = true),
    MAF_MAX(0x50, "g/s", 4, recordingOnly = true),
    MIL_STATUS(0x01, "DTC", 4),
    MIL_DISTANCE(0x21, "km", 2);

    val command = "01" + id.toString(16).padStart(2, '0').uppercase(Locale.ROOT)
    val scaleLimit: Boolean get() = this == MAP_MAX || this == MAF_MAX
    val sessionOnce: Boolean get() = this == MIL_STATUS || this == MIL_DISTANCE

    fun liveValue(value: Number?): Number? = when (this) {
        OIL -> value?.takeUnless { it.toInt() == -40 }
        VOLTAGE -> value?.takeIf { it.toFloat() in 0f..30f }
        else -> value
    }

    fun variableScale(standard: Number?, maximum: Number?): Double? {
        val value = standard?.toDouble() ?: return null
        val limit = maximum?.toDouble()?.takeIf { it > 0 } ?: return null
        return when (this) {
            MAP -> value * limit / 255.0
            MAF -> value * 100.0 * limit / 65535.0
            else -> null
        }
    }

    fun decode(raw: String): Number? {
        if (scaleLimit) {
            val failure = ObdHexDecoder.detectEcuFailureReason(raw)
            if (failure == EcuFailureReason.NO_DATA ||
                failure == EcuFailureReason.UNABLE_TO_CONNECT ||
                failure == EcuFailureReason.BUS_INIT_ERROR ||
                failure == EcuFailureReason.CAN_ERROR ||
                failure == EcuFailureReason.NEGATIVE_RESPONSE
            ) {
                return null
            }
            var incompleteReply = false
            val frames = ObdHexDecoder.parseFrames(raw) { frame ->
                if (ObdHexDecoder.isPositiveHeader(frame, id)) incompleteReply = true
            }
            if (incompleteReply) return null
            val payloads = ArrayList<List<Int>>(frames.size)
            for (frame in frames) {
                val payload = ObdHexDecoder.extractFramePayload(frame, id, byteCount)
                if (payload != null) payloads += payload
                else if (ObdHexDecoder.isPositiveHeader(frame, id)) return null
            }
            val values = payloads
                .map { bytes -> if (this == MAP_MAX) bytes[3] * 10 else bytes[0] * 10 }
                .distinct()
            return values.singleOrNull()
        }
        if (this == MIL_STATUS) {
            val frames = ObdHexDecoder.extractAllHexBytes(raw, id, byteCount).ifEmpty { return null }
            return frames.sumOf { it[0] and 0x7F }
        }
        if (this == MIL_DISTANCE) {
            val frames = ObdHexDecoder.extractAllHexBytes(raw, id, byteCount).ifEmpty { return null }
            return frames.maxOf { (it[0] shl 8) or it[1] }
        }
        val bytes = ObdHexDecoder.extractHexBytes(raw, id, byteCount) ?: return null
        fun scalar() = if (byteCount == 1) bytes[0] else (bytes[0] shl 8) or bytes[1]
        return when (this) {
            RPM -> scalar() / 4f
            COOLANT, INTAKE, OIL -> scalar() - 40
            LOAD, THROTTLE -> scalar() * 100f / 255f
            MAP, BAROMETRIC, SPEED -> scalar()
            VOLTAGE -> scalar() / 1_000f
            FUEL_RATE -> scalar() / 20.0
            FUEL_RAIL_PRESSURE -> scalar() * 10
            MAF -> scalar() / 100.0
            MAP_MAX, MAF_MAX, MIL_STATUS, MIL_DISTANCE -> error("handled above")
        }
    }

    companion object {
        private val byCommand = entries.associateBy { it.command }
        fun fromCommand(command: String): ObdMode01Pid? = byCommand[command]
    }
}

/**
 * Pure decoder for ELM327 / OBD-II Mode 01 diagnostic frames.
 * Decodes standard SAE J1979 PIDs from a completed adapter reply.
 */
internal object ObdHexDecoder {

    // Anchored to line boundaries to prevent false matches against adapter version strings (e.g. "v1.5")
    private val VOLTAGE_REGEX = Regex("""(?i)(?:^|[\r\n])\s*([0-9]{1,2}(?:\.[0-9]{1,2})?)\s*V\s*(?:[\r\n>]|$)""")
    private val BUS_INIT_ERROR = Regex("""BUS INIT[\s:.]*ERROR\b""")

    fun parseVoltage(raw: String): Float? {
        val match = VOLTAGE_REGEX.find(raw) ?: return null
        val value = match.groupValues[1].toFloatOrNull() ?: return null
        return if (value in 0.0f..30.0f) value else null
    }

    /** Aggregates MIL lamp status across all responding ECUs for Mode 01 PID 01. */
    fun decodeMilOn(raw: String): Boolean? {
        val frames = extractAllHexBytes(raw, 0x01, 4).ifEmpty { return null }
        return frames.any { it[0] and 0x80 != 0 }
    }

    /**
     * Extracts byte values following Mode 01 PID header (0x41, <PID>).
     * Validates frame integrity: checks byte alignment and ensures the frame
     * has sufficient payload bytes without crossing into other ECU frames.
     */
    fun extractHexBytes(raw: String, pid: Int, expectedBytes: Int): List<Int>? =
        parseFrames(raw).firstNotNullOfOrNull { frame -> extractFramePayload(frame, pid, expectedBytes) }

    fun extractAllHexBytes(raw: String, pid: Int, expectedBytes: Int): List<List<Int>> =
        parseFrames(raw).mapNotNull { frame -> extractFramePayload(frame, pid, expectedBytes) }

    internal fun isPositiveHeader(frame: List<Int>, identifier: Int, service: Int = 0x41): Boolean =
        (frame.size >= 2 && frame[0] == service && frame[1] == identifier) ||
            (frame.size >= 3 && frame[0] in 1..7 && frame[1] == service && frame[2] == identifier)

    internal fun extractFramePayload(frame: List<Int>, identifier: Int, expectedBytes: Int, service: Int = 0x41): List<Int>? {
        val payloadStart: Int
        val availableBytes: Int

        when {
            // Headerless ELM reply or an ISO-TP single frame with a PCI length byte.
            frame.size >= 2 && frame[0] == service && frame[1] == identifier -> {
                payloadStart = 2
                availableBytes = frame.size - 2
            }
            frame.size in 3..8 && frame[0] in 1..7 && frame[1] == service && frame[2] == identifier -> {
                val pciLength = frame[0]
                if (frame.size < 1 + pciLength) return null
                val pciDataBytes = pciLength - 2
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
    fun supportedPidMask(raw: String, basePid: Int = 0): Int? {
        var mask: Int? = null
        for (frame in parseFrames(raw)) {
            val payload = extractFramePayload(frame, basePid, 4) ?: continue
            val ecuMask = payload.fold(0) { bits, byte -> (bits shl 8) or byte }
            mask = (mask ?: 0) or ecuMask
        }
        return mask
    }

    fun isPidSupported(mask: Int?, pid: Int): Boolean =
        mask != null && pid in 1..32 && (mask and (1 shl (32 - pid))) != 0

    internal fun hasFatalAdapterStatus(lines: List<String>): Boolean = lines.any { raw ->
        val upper = raw.uppercase(Locale.US)
        "CAN ERROR" in upper ||
            "BUFFER FULL" in upper ||
            "STOPPED" in upper ||
            "UNABLE TO CONNECT" in upper ||
            "LV RESET" in upper ||
            "DATA ERROR" in upper ||
            BUS_INIT_ERROR.containsMatchIn(upper)
    }

    internal fun isOkReply(raw: String): Boolean =
        raw.lineSequence().any { it.trim().equals("OK", ignoreCase = true) }

    internal fun isCan11BitProtocol(raw: String): Boolean {
        val line = raw.lineSequence()
            .map(String::trim)
            .filterNot { it.isEmpty() || it.equals("ATDPN", ignoreCase = true) }
            .lastOrNull() ?: return false
        return line == "6" || line.equals("A6", ignoreCase = true)
    }

    fun detectEcuFailureReason(raw: String): EcuFailureReason {
        val upper = raw.uppercase(Locale.US)
        return when {
            "NO DATA" in upper -> EcuFailureReason.NO_DATA
            "UNABLE TO CONNECT" in upper -> EcuFailureReason.UNABLE_TO_CONNECT
            BUS_INIT_ERROR.containsMatchIn(upper) -> EcuFailureReason.BUS_INIT_ERROR
            "CAN ERROR" in upper -> EcuFailureReason.CAN_ERROR
            else -> negativeResponseReason(raw)
        }
    }

    private fun negativeResponseReason(raw: String): EcuFailureReason {
        var reason = EcuFailureReason.UNKNOWN
        for (frame in parseFrames(raw)) {
            val payload = extractFramePayload(frame, 0x01, 1, service = 0x7F) ?: continue
            if (payload[0] != 0x78) return EcuFailureReason.NEGATIVE_RESPONSE
            reason = EcuFailureReason.RESPONSE_PENDING
        }
        return reason
    }

    /**
     * Parses a raw ELM327 response into discrete frames, preserving frame boundaries.
     * Groups ISO-TP multi-frame lines (0:, 1:, ...) together into a single assembled frame.
     */
    fun parseFrames(raw: String, onIncompleteFrame: (List<Int>) -> Unit = {}): List<List<Int>> {
        val frames = mutableListOf<List<Int>>()
        var currentIsoTp: MutableList<Int>? = null
        var expectedIsoTpSeq = -1
        var declaredIsoTpLength: Int? = null
        fun finishIndexedFrame() {
            val payload = currentIsoTp ?: return
            val length = declaredIsoTpLength
            if (length == null) frames += payload
            else if (length > 0 && payload.size >= length) frames += payload.take(length)
            else onIncompleteFrame(payload)
            declaredIsoTpLength = null
        }

        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val colonIdx = trimmed.indexOf(':')
            val isIsoTp = colonIdx in 1..2 && trimmed.substring(0, colonIdx).all {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
            }
            val isIsoTpLength = trimmed.length == 3 && trimmed.all {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
            }

            if (isIsoTp) {
                val seqNum = trimmed.substring(0, colonIdx).toIntOrNull(16) ?: -1
                val payloadStr = trimmed.substring(colonIdx + 1)
                val lineBytes = parseHexLine(payloadStr)
                if (lineBytes == null) {
                    currentIsoTp?.let(onIncompleteFrame)
                    currentIsoTp = null
                    expectedIsoTpSeq = -1
                    declaredIsoTpLength = null
                    continue
                }
                val rollover = expectedIsoTpSeq == 0 && (currentIsoTp?.size ?: 0) < (declaredIsoTpLength ?: 0)
                if (seqNum == 0 && !rollover) {
                    finishIndexedFrame()
                    currentIsoTp = lineBytes.toMutableList()
                    expectedIsoTpSeq = 1
                } else if (currentIsoTp != null && seqNum == expectedIsoTpSeq) {
                    currentIsoTp.addAll(lineBytes)
                    expectedIsoTpSeq = (expectedIsoTpSeq + 1) and 0x0F
                } else {
                    // Missing sequence lines or orphan frame: reject incomplete sequence
                    currentIsoTp?.let(onIncompleteFrame)
                    currentIsoTp = null
                    expectedIsoTpSeq = -1
                    declaredIsoTpLength = null
                }
            } else if (isIsoTpLength) {
                finishIndexedFrame()
                currentIsoTp = null
                expectedIsoTpSeq = -1
                declaredIsoTpLength = trimmed.toInt(16)
            } else {
                val single = parseHexLine(trimmed)
                if (single != null || trimmed == ">") {
                    finishIndexedFrame()
                    single?.let { frames += it }
                } else currentIsoTp?.let(onIncompleteFrame)
                currentIsoTp = null
                expectedIsoTpSeq = -1
                declaredIsoTpLength = null
            }
        }
        finishIndexedFrame()
        return frames
    }

    // Exactly one ISO-TP response from one CAN ID, with PCI bytes still present (ATH1).
    internal fun assembleCanPayload(frames: List<List<Int>>): List<Int>? {
        val first = frames.firstOrNull() ?: return null
        val pci = first.firstOrNull() ?: return null
        if (pci in 1..7) {
            if (frames.size != 1 || first.size !in (pci + 1)..8) return null
            return first.subList(1, pci + 1)
        }
        if (first.size != 8 || (pci and 0xF0) != 0x10) return null
        val length = ((pci and 0x0F) shl 8) or first[1]
        if (length <= 7) return null
        val payload = first.drop(2).toMutableList()
        for ((index, frame) in frames.drop(1).withIndex()) {
            val remaining = length - payload.size
            if (remaining <= 0 || frame.size !in (minOf(7, remaining) + 1)..8 ||
                frame[0] != (0x20 + ((index + 1) and 0x0F))) return null
            payload.addAll(frame.drop(1).take(remaining))
        }
        return payload.takeIf { it.size == length }
    }

    internal fun parseHexLine(str: String): List<Int>? {
        val clean = str.trimEnd().removeSuffix(">")
        val bytes = ArrayList<Int>(clean.length / 2)
        var high: Int? = null
        for (ch in clean) {
            if (ch.isWhitespace()) {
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
