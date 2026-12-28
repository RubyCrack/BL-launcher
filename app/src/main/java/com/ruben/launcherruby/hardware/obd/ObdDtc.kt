package com.ruben.launcherruby.hardware.obd

internal enum class ObdDtcStatus { OK, NO_DATA, REJECTED, UNVALIDATED, INVALID }

internal data class ObdDtcCode(val code: String, val statusByte: Int? = null)

internal data class ObdDtcReport(
    val mode: String,
    val source: String?,
    val codes: List<ObdDtcCode>,
    val status: ObdDtcStatus
)

internal object ObdDtc {
    const val MODE_PSA = "17"
    const val SOURCE_ENGINE = "688"
    const val SOURCE_EOLYS_PUMP = "601"
    val modes = listOf("03", "07", "0A")

    fun decode(mode: String, raw: String): List<ObdDtcReport> {
        require(mode in modes)
        val lines = raw.trim().removeSuffix(">").lineSequence().map { it.trim().uppercase() }
            .filterNot { it.isEmpty() || it == mode || it == "SEARCHING..." }
            .toList()
        if (ObdHexDecoder.hasFatalAdapterStatus(lines)) {
            return listOf(ObdDtcReport(mode, null, emptyList(), ObdDtcStatus.INVALID))
        }
        val filtered = lines.filterNot { it == "OK" }
        if (filtered.isEmpty() || filtered == listOf("NO DATA")) {
            return listOf(ObdDtcReport(mode, null, emptyList(), ObdDtcStatus.NO_DATA))
        }
        return filtered.groupBy { line ->
            line.take(3).takeIf { it.toIntOrNull(16) in 0x7E8..0x7EF && ObdCanReply.matchesSource(line, it) }
        }.map { (source, rows) -> decodeSource(mode, source, rows, command = mode) }
    }

    fun decodePsa(source: String, raw: String): ObdDtcReport =
        decodeSource(MODE_PSA, source, raw.lineSequence().toList(), command = "17FF00")

    private fun decodeSource(mode: String, source: String?, rows: List<String>, command: String): ObdDtcReport {
        val invalid = ObdDtcReport(mode, source, emptyList(), ObdDtcStatus.INVALID)
        if (source == null) return invalid
        val service = mode.toInt(16)
        val reply = ObdCanReply(source, service, rows, command)
        val payload = reply.payload ?: return invalid.copy(status = reply.failure ?: ObdDtcStatus.INVALID)
        // KWP-PSA2000 service 17 adds a status byte to each DTC. Preserve it without guessing its meaning.
        val width = if (mode == MODE_PSA) 3 else 2
        if (payload.size < 2 || payload.size != 2 + payload[1] * width) return invalid
        val codes = payload.drop(2).chunked(width).map { record ->
            val (high, low) = record
            if (high == 0 && low == 0) return invalid
            val code = "PCBU"[high shr 6] + "%02X%02X".format(high and 0x3F, low)
            ObdDtcCode(code, record.getOrNull(2))
        }
        return ObdDtcReport(mode, source, codes, ObdDtcStatus.OK)
    }
}
