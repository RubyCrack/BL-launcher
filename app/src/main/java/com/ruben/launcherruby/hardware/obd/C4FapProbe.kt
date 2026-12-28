package com.ruben.launcherruby.hardware.obd

internal data class C4FapReading(
    val regenerationActive: Boolean,
    val distanceSinceRegenerationKm: Int,
    val averageRegenerationIntervalKm: Int,
    val sootGramsPerLitre: Double,
    val differentialPressureMbar: Int,
    val ashPercent: Int,
    val estimatedReplacementDistanceKm: Int,
    val readAtMillis: Long = 0L,
    val format: C4FapFormat = C4FapFormat.PSA_RE,
    val additive: C4FapAdditive? = null
)

internal data class C4FapAdditive(val remainingMl: Int, val capacityMl: Int, val minimumReached: Boolean)

internal enum class C4FapFormat(val provisional: Boolean) {
    PSA_RE(false), BR2_C0_PROVISIONAL(true), BR2_C0_FF_PROVISIONAL(true)
}

internal sealed interface C4FapResult {
    data class Success(val reading: C4FapReading) : C4FapResult
    data object Unvalidated : C4FapResult
    data object Unavailable : C4FapResult
    data object Transient : C4FapResult
    data object TimedOut : C4FapResult

    val diagnosticLabel: String
        get() = when (this) {
            is Success -> if (reading.format.provisional) "Provisional" else "Success"
            Unvalidated -> "Unvalidated"
            Unavailable -> "Unavailable"
            Transient -> "Transient"
            TimedOut -> "TimedOut"
        }
}

internal object C4FapProbe {
    private val setup = listOf(
        "ATSH6A8", "ATCRA688", "ATCAF1", "ATCFC1", "ATFCSH6A8", "ATFCSD300000", "ATFCSM1"
    )

    suspend fun read(
        probeUds: Boolean = false,
        trace: ObdTrace? = null,
        onDecoded: (C4FapResult) -> Unit = {},
        exchange: suspend (String) -> String
    ): C4FapResult {
        if (!ObdHexDecoder.isCan11BitProtocol(exchange("ATDPN"))) return C4FapResult.Unavailable
        for (command in setup) {
            if (!ObdHexDecoder.isOkReply(exchange(command))) return C4FapResult.Unavailable
        }

        val raw = exchange("21FE")
        val nrc = negativeCode(raw, 0x21)
        if (nrc == 0x11 || (probeUds && noData(raw))) {
            trace?.event("C4_FAP_FALLBACK command=21FE ${replyStatus(raw, 0x21)}")
            return readBr2(probeUds, trace, onDecoded, exchange)
        }
        return when (C4FapDecoder.identity(raw, headers = false)) {
            C4FapDecoder.Identity.B7, C4FapDecoder.Identity.B7_V9 -> readRecord(false, false, trace, exchange)
            C4FapDecoder.Identity.UNKNOWN -> C4FapResult.Unvalidated
            C4FapDecoder.Identity.INVALID -> {
                trace?.event("C4_FAP_REPLY command=21FE ${replyStatus(raw, 0x21)}")
                if (probeUds && nrc != null && nrc != 0x78) diagnostics(false, false, trace, exchange)
                failure(raw, 0x21)
            }
        }
    }

    private suspend fun readRecord(
        headers: Boolean, br2: Boolean, trace: ObdTrace?, request: suspend (String) -> String,
        c0Identity: C4FapDecoder.Identity? = null
    ): C4FapResult {
        val command = if (br2) "21CB8001" else "21CB"
        val raw = request(command)
        val reading = C4FapDecoder.reading(raw, headers, br2, c0Identity)
        val status = when {
            reading != null -> "status=complete format=${reading.format}"
            headers && ObdHexDecoder.parseFrames(raw).any { (it.firstOrNull() ?: 0) and 0xF0 == 0x10 } -> "status=invalid_multiframe"
            else -> replyStatus(raw, 0x21)
        }
        trace?.event("C4_FAP_REPLY command=$command $status")
        if (reading != null) return C4FapResult.Success(reading)
        if (!br2 && c0Identity != null && unsupported(raw)) {
            return readRecord(headers, true, trace, request, c0Identity)
        }
        return failure(raw, 0x21)
    }

    private suspend fun readBr2(
        probeUds: Boolean,
        trace: ObdTrace?,
        onDecoded: (C4FapResult) -> Unit,
        exchange: suspend (String) -> String
    ): C4FapResult {
        exchange("ATAL")
        exchange("ATST64")
        val headers = ObdHexDecoder.isOkReply(exchange("ATH1"))
        trace?.event("C4_FAP_BR2_CAN headers=$headers")
        suspend fun request(command: String): String {
            val reply = exchange(command)
            if (!headers) return reply
            val rows = reply.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            if (ObdHexDecoder.hasFatalAdapterStatus(rows)) return reply
            // ATH1 exposes the PCI bytes. Keep only the engine ECU's CAN frames and adapter status lines.
            return rows.mapNotNull { line ->
                when {
                    ObdCanReply.matchesSource(line, ObdDtc.SOURCE_ENGINE) ->
                        ObdCanReply.stripSource(line, ObdDtc.SOURCE_ENGINE)
                    line.equals("NO DATA", ignoreCase = true) -> line
                    else -> null
                }
            }.joinToString("\n").ifBlank { "INVALID SOURCE" }
        }

        val start = request("81")
        if (!hasShortReply(start, 0xC1)) {
            trace?.event("C4_FAP_REPLY command=81 ${replyStatus(start, 0x81)}")
            if (probeUds) diagnostics(false, headers, trace, exchange)
            return failure(start, 0x81)
        }
        val session = request("10C0")
        val sessionOpen = hasShortReply(session, 0x50, 0xC0)
        var triedBr2 = false
        var knownV9 = false
        val result = if (sessionOpen) {
            // Several petrol profiles also answer 21CB8001 on 688. Never override a conflicting identity.
            val raw = request("21FE")
            val identity = C4FapDecoder.identity(raw, headers)
            knownV9 = headers && identity == C4FapDecoder.Identity.B7_V9
            trace?.event("C4_FAP_C0 identity=$identity")
            when (identity) {
                C4FapDecoder.Identity.B7, C4FapDecoder.Identity.B7_V9 ->
                    readRecord(headers, false, trace, ::request, identity)
                C4FapDecoder.Identity.UNKNOWN -> C4FapResult.Unvalidated
                C4FapDecoder.Identity.INVALID -> {
                    if (unsupported(raw)) {
                        triedBr2 = true
                        readRecord(headers, true, trace, ::request)
                    } else failure(raw, 0x21)
                }
            }
        } else {
            trace?.event("C4_FAP_REPLY command=10C0 ${replyStatus(session, 0x10)}")
            failure(session, 0x10)
        }
        // Save the result before optional traffic. A missing prompt must abort the whole transport.
        onDecoded(result)
        // V9 uses KWP for faults and rejects the optional UDS reads, even if the FAP record fails.
        if (probeUds && knownV9) {
            trace?.addDtcs(listOf(ObdDtc.decodePsa(ObdDtc.SOURCE_ENGINE, exchange("17FF00"))))
        } else if (probeUds && sessionOpen && result !is C4FapResult.Success) {
            if (triedBr2) request("21CB")
            diagnostics(true, headers, trace, exchange)
        }
        val stop = request("82")
        if (!hasShortReply(stop, 0xC2)) {
            trace?.event("C4_FAP_REPLY command=82 ${replyStatus(stop, 0x82)}")
        }
        if (probeUds && !sessionOpen) diagnostics(false, headers, trace, exchange)
        return result
    }

    private suspend fun diagnostics(c0: Boolean, headers: Boolean, trace: ObdTrace?, request: suspend (String) -> String) {
        // 22D526 has different meanings even between MD1CS003 profiles. Keep the diagnostic values unscaled.
        val commands = if (c0) C0_COMMANDS else DIRECT_COMMANDS
        trace?.event("FAP_DIAGNOSTIC session=${if (c0) "C0" else "direct"} units=raw")
        for (command in commands) {
            val reply = request(command)
            C4FapDecoder.diagnosticValue(command, reply, headers)?.let { trace?.putFapValue(command, it) }
            trace?.event("FAP_RAW command=$command reply=${reply.trim()}")
        }
    }

    private fun unsupported(raw: String): Boolean = noData(raw) || when (negativeCode(raw, 0x21)) {
        0x11, 0x12, 0x31 -> true
        else -> false
    }

    private fun failure(raw: String, service: Int): C4FapResult =
        if (noData(raw) || negativeCode(raw, service) == 0x21) C4FapResult.Transient else C4FapResult.Unavailable

    private fun noData(raw: String) = raw.isBlank() || raw.trim().equals("NO DATA", ignoreCase = true)

    private fun hasShortReply(raw: String, vararg prefix: Int): Boolean =
        ObdHexDecoder.parseFrames(raw).any { frame ->
            val pci = frame.firstOrNull()
            val start = if (pci != null && pci in prefix.size..7 && frame.size >= 1 + pci) 1 else 0
            frame.size <= (if (start == 1) 8 else 7) &&
                prefix.withIndex().all { (index, byte) -> frame.getOrNull(start + index) == byte }
        }

    private fun negativeCode(raw: String, service: Int): Int? {
        var pending: Int? = null
        for (frame in ObdHexDecoder.parseFrames(raw)) {
            val code = ObdHexDecoder.extractFramePayload(frame, service, 1, service = 0x7F)?.first() ?: continue
            if (code != 0x78) return code
            pending = code
        }
        return pending
    }

    private fun replyStatus(raw: String, service: Int): String {
        val code = negativeCode(raw, service)
        return when {
            code != null -> "status=negative nrc=%02X".format(code)
            noData(raw) -> "status=no_data"
            else -> "status=invalid_reply"
        }
    }

    private val COMMON = listOf("22F180", "22F187", "22F194", "22D526", "22D519", "22D52F")
    private val C0_COMMANDS = COMMON + listOf("22D525", "22D521", "22D528")
    private val DIRECT_COMMANDS = COMMON + listOf("22D520", "22D530", "22D57F", "22D525", "22D521", "22D528")
}
