package com.ruben.launcherruby.hardware.obd

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class C4FapReading(
    val regenerationActive: Boolean,
    val distanceSinceRegenerationKm: Int,
    val averageRegenerationIntervalKm: Int,
    val sootGramsPerLitre: Double,
    val differentialPressureMbar: Int,
    val ashPercent: Int,
    val estimatedReplacementDistanceKm: Int,
    val readAtMillis: Long = 0L,
    val format: C4FapFormat = C4FapFormat.PSA_RE
)

internal enum class C4FapFormat { PSA_RE, BR2_C0_PROVISIONAL }

internal sealed interface C4FapResult {
    data class Success(val reading: C4FapReading) : C4FapResult
    data object Unvalidated : C4FapResult
    data object Unavailable : C4FapResult
    data object TimedOut : C4FapResult

    val diagnosticLabel: String
        get() = when (this) {
            is Success -> if (reading.format == C4FapFormat.BR2_C0_PROVISIONAL) "Provisional" else "Success"
            Unvalidated -> "Unvalidated"
            Unavailable -> "Unavailable"
            TimedOut -> "TimedOut"
        }
}

internal object C4FapProbe {
    // PSA-RE 67f7581, diag/AEE2010.ev/CMM/EDC17C10_BR2/{ecu.yml,lids/FE.yml,lids/CB.yml}.
    private val b7SoftwareReferences = setOf(
        0x672516, 0x672769, 0x673028, 0x673030, 0x673106, 0x673197, 0x673723, 0x673925,
        0x778044, 0x779054, 0x779051, 0x778107, 0x781209, 0x788796, 0x788897, 0x789118,
        0x673400, 0x789114, 0x789486, 0x790469, 0x790350, 0x791246, 0x791248, 0x791768,
        0x791940, 0x791859, 0x791772, 0x792356, 0x792270, 0x915982, 0x918678, 0x921990,
        0x926534
    )
    private val setup = listOf(
        "ATSH6A8", "ATCRA688", "ATCAF1", "ATCFC1", "ATFCSH6A8", "ATFCSD300000", "ATFCSM1"
    )
    suspend fun read(
        probeUds: Boolean = false,
        trace: ObdTrace? = null,
        exchange: suspend (String) -> String
    ): C4FapResult {
        val protocol = exchange("ATDPN").trim()
        if (protocol != "6" && !protocol.equals("A6", ignoreCase = true)) return C4FapResult.Unavailable
        for (command in setup) {
            if (!exchange(command).trim().equals("OK", ignoreCase = true)) return C4FapResult.Unavailable
        }

        val rawIdentity = exchange("21FE")
        val negativeCode = negativeCode(rawIdentity, 0x21)
        if (negativeCode == 0x11) {
            trace?.event("C4_FAP_FALLBACK command=21FE nrc=11 format=BR2_C0_PROVISIONAL")
            return readBr2(trace, exchange)
        }
        val identity = decodeRecord(rawIdentity, 0xFE, 24) ?: run {
            trace?.event("C4_FAP_REPLY command=21FE ${replyStatus(rawIdentity, 0x21)}")
            if (probeUds && negativeCode != null && negativeCode != 0x78) {
                for (command in UDS_IDENTITY_COMMANDS) {
                    try {
                        exchange(command)
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        break
                    }
                }
            }
            return C4FapResult.Unavailable
        }
        if (identity[4] != 0x03) return C4FapResult.Unavailable
        if (identity.unsigned(22, 3) !in b7SoftwareReferences) return C4FapResult.Unvalidated

        val record = exchange("21CB")
        val data = decodeRecord(record, 0xCB, 37) ?: run {
            trace?.event("C4_FAP_REPLY command=21CB ${replyStatus(record, 0x21)}")
            return C4FapResult.Unavailable
        }
        return C4FapResult.Success(decodeFapReading(data, offset = 0, format = C4FapFormat.PSA_RE))
    }

    private suspend fun readBr2(trace: ObdTrace?, exchange: suspend (String) -> String): C4FapResult {
        val start = exchange("81")
        if (!hasShortReply(start, 0xC1)) {
            trace?.event("C4_FAP_REPLY command=81 ${replyStatus(start, 0x81)}")
            return C4FapResult.Unavailable
        }
        val session = exchange("10C0")
        val data = if (hasShortReply(session, 0x50, 0xC0)) {
            val record = exchange("21CB8001")
            val decoded = decodeRecord(record, 0xCB, 37)
            val status = if (decoded == null) replyStatus(record, 0x21) else "status=complete"
            trace?.event("C4_FAP_REPLY command=21CB8001 $status")
            decoded
        } else {
            trace?.event("C4_FAP_REPLY command=10C0 ${replyStatus(session, 0x10)}")
            null
        }

        // After a transport exception the owner closes the unsynchronized stream.
        val stop = exchange("82")
        if (!hasShortReply(stop, 0xC2)) {
            trace?.event("C4_FAP_REPLY command=82 ${replyStatus(stop, 0x82)}")
            return C4FapResult.Unavailable
        }
        if (data == null) return C4FapResult.Unavailable
        return C4FapResult.Success(decodeFapReading(data, offset = -3, format = C4FapFormat.BR2_C0_PROVISIONAL))
    }

    private fun decodeFapReading(data: List<Int>, offset: Int, format: C4FapFormat): C4FapReading =
        C4FapReading(
            regenerationActive = data[27 + offset] and 0x04 != 0,
            distanceSinceRegenerationKm = data.unsigned(29 + offset, 2),
            averageRegenerationIntervalKm = data.unsigned(31 + offset, 2),
            sootGramsPerLitre = data.unsigned(10 + offset, 2) / 1000.0,
            differentialPressureMbar = data.unsigned(16 + offset, 2),
            ashPercent = data[11 + offset],
            estimatedReplacementDistanceKm = data.unsigned(13 + offset, 3),
            format = format
        )

    private fun decodeRecord(raw: String, lid: Int, dataLength: Int): List<Int>? {
        val failure = ObdHexDecoder.detectEcuFailureReason(raw)
        if (failure == EcuFailureReason.NO_DATA ||
            failure == EcuFailureReason.UNABLE_TO_CONNECT ||
            failure == EcuFailureReason.BUS_INIT_ERROR ||
            failure == EcuFailureReason.CAN_ERROR
        ) return null
        val length = dataLength + 2
        val hasDeclaredLength = raw.lineSequence().map(String::trim).any {
            it.length == 3 && it.toIntOrNull(16) == length
        }
        if (!hasDeclaredLength) return null
        var incomplete = false
        val frames = ObdHexDecoder.parseFrames(raw) { incomplete = true }
        if (incomplete) return null
        val frame = frames.firstOrNull { candidate ->
            candidate.size == length && candidate[0] == 0x61 && candidate[1] == lid
        } ?: return null
        return frame.drop(2)
    }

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
            raw.isBlank() || raw.trim().equals("NO DATA", ignoreCase = true) -> "status=no_data"
            else -> "status=invalid_reply"
        }
    }

    private fun List<Int>.unsigned(firstByte: Int, size: Int): Int =
        subList(firstByte - 1, firstByte - 1 + size).fold(0) { value, byte -> (value shl 8) or byte }

    private val UDS_IDENTITY_COMMANDS = listOf("22F180", "22F187", "22F194")
}
