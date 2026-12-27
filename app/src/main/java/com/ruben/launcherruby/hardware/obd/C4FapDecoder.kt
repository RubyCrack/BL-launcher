package com.ruben.launcherruby.hardware.obd

internal object C4FapDecoder {
    private const val FAP_DATA_LENGTH = 37
    private const val BR2_MIN_DATA_LENGTH = 29

    // PSA-RE 67f7581, diag/AEE2010.ev/CMM/EDC17C10_BR2/{ecu.yml,lids/FE.yml,lids/CB.yml}.
    private val b7SoftwareReferences = setOf(
        0x672516, 0x672769, 0x673028, 0x673030, 0x673106, 0x673197, 0x673723, 0x673925,
        0x778044, 0x779054, 0x779051, 0x778107, 0x781209, 0x788796, 0x788897, 0x789118,
        0x673400, 0x789114, 0x789486, 0x790469, 0x790350, 0x791246, 0x791248, 0x791768,
        0x791940, 0x791859, 0x791772, 0x792356, 0x792270, 0x915982, 0x918678, 0x921990,
        0x926534
    )

    enum class Identity { B7, UNKNOWN, INVALID }

    fun identity(raw: String, headers: Boolean): Identity {
        val data = record(raw, headers, 0xFE, 24) ?: return Identity.INVALID
        return if (data[4] == 0x03 && data.unsigned(22, 3) in b7SoftwareReferences) Identity.B7
        else Identity.UNKNOWN
    }

    fun reading(raw: String, headers: Boolean, format: C4FapFormat): C4FapReading? {
        val br2 = format == C4FapFormat.BR2_C0_PROVISIONAL
        val data = record(raw, headers, 0xCB, if (br2) BR2_MIN_DATA_LENGTH else FAP_DATA_LENGTH, !br2)
            ?: return null
        return decodeFapReading(data, if (br2) -3 else 0, format)
    }

    // These DIDs fit in a single frame. Their scales depend on the ECU profile.
    fun diagnosticValue(command: String, raw: String, headers: Boolean): String? {
        if (!command.startsWith("22D5")) return null
        val did = command.takeLast(2).toIntOrNull(16) ?: return null
        val size = if (command == "22D521" || command == "22D528") 1 else 2
        return raw.lineSequence().mapNotNull { line ->
            val text = line.trim()
            if (headers && !text.startsWith("688")) return@mapNotNull null
            val frame = ObdHexDecoder.parseHexLine(if (headers) text.drop(3) else text) ?: return@mapNotNull null
            val data = when {
                frame.first() == size + 3 && frame.size in (size + 4)..8 -> frame.drop(1).take(size + 3)
                !headers && frame.size == size + 3 -> frame
                else -> return@mapNotNull null
            }
            if (data[0] != 0x62 || data[1] != 0xD5 || data[2] != did) return@mapNotNull null
            data.drop(3).joinToString(" ") { "%02X".format(it) }
        }.distinct().singleOrNull()
    }

    private fun record(raw: String, headers: Boolean, lid: Int, size: Int, exact: Boolean = true): List<Int>? {
        if (!headers) return decodeRecord(raw, lid, size, exact)
        val data = decodeCanRecord(raw, lid) ?: return null
        return data.takeIf { if (exact) it.size == size else it.size >= size }
    }

    private fun decodeCanRecord(raw: String, lid: Int): List<Int>? {
        val frames = ObdHexDecoder.parseFrames(raw).dropWhile {
            ObdHexDecoder.extractFramePayload(it, 0x21, 1, service = 0x7F)?.first() == 0x78
        }
        val first = frames.firstOrNull() ?: return null
        if (first.size != 8 || (first[0] and 0xF0) != 0x10) return null
        val length = ((first[0] and 0x0F) shl 8) or first[1]
        if (length < 7 || first[2] != 0x61 || first[3] != lid) return null
        val payload = first.drop(2).toMutableList()
        for ((index, frame) in frames.drop(1).withIndex()) {
            val remaining = length - payload.size
            if (remaining <= 0 || frame.size !in (minOf(7, remaining) + 1)..8 ||
                frame[0] != (0x20 + ((index + 1) and 0x0F))) return null
            payload.addAll(frame.drop(1).take(remaining))
        }
        return payload.takeIf { it.size == length }?.drop(2)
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

    private fun decodeRecord(
        raw: String,
        lid: Int,
        minDataLength: Int,
        exactLength: Boolean = true
    ): List<Int>? {
        val failure = ObdHexDecoder.detectEcuFailureReason(raw)
        if (failure == EcuFailureReason.NO_DATA ||
            failure == EcuFailureReason.UNABLE_TO_CONNECT ||
            failure == EcuFailureReason.BUS_INIT_ERROR ||
            failure == EcuFailureReason.CAN_ERROR
        ) return null
        val minLength = minDataLength + 2
        val declaredLengths = raw.lineSequence().map(String::trim).mapNotNull { line ->
            line.takeIf { it.length == 3 }?.toIntOrNull(16)
        }.filter { if (exactLength) it == minLength else it >= minLength }.toSet()
        if (declaredLengths.isEmpty()) return null
        var incomplete = false
        val frames = ObdHexDecoder.parseFrames(raw) { incomplete = true }
        if (incomplete) return null
        val frame = frames.firstOrNull { candidate ->
            candidate.size in declaredLengths && candidate[0] == 0x61 && candidate[1] == lid
        } ?: return null
        return frame.drop(2)
    }

    private fun List<Int>.unsigned(firstByte: Int, size: Int): Int =
        subList(firstByte - 1, firstByte - 1 + size).fold(0) { value, byte -> (value shl 8) or byte }
}
