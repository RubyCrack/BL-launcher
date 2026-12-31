package com.ruben.launcherruby.hardware.obd

internal data class C4EolysReport(
    val partNumber: String? = null,
    val percent: Int? = null,
    val status: ObdDtcStatus,
    val faults: ObdDtcReport? = null,
    val readAtMillis: Long? = null
)

internal object C4EolysProbe {
    // PSA-RE 67f7581, AEE2004.ev/ADDGO, B7 variants of PADDGO_E5 and PADDGO_TI_E6.
    private val references = mapOf(
        0xD7 to setOf("9685749780", "9671981380", "9684643280", "9672070780", "9684575780",
            "9672070880", "9671981280", "9673949080", "9672071080"),
        0xD0 to setOf("9805752580", "9802961180")
    )
    private val setup = listOf("ATSH6C1", "ATCRA601", "ATCAF1", "ATCFC1", "ATFCSH6C1", "ATFCSD300000", "ATFCSM1")

    suspend fun read(
        onReading: (C4EolysReport) -> Unit = {},
        wallClockMs: () -> Long = System::currentTimeMillis,
        exchange: suspend (String) -> String
    ): C4EolysReport {
        for (command in setup) {
            if (!ObdHexDecoder.isOkReply(exchange(command))) {
                return C4EolysReport(status = ObdDtcStatus.REJECTED)
            }
        }
        val session = ObdCanReply(ObdDtc.SOURCE_EOLYS_PUMP, 0x10, exchange("10C0").lines(), "10C0")
        if (session.payload?.getOrNull(1) != 0xC0) return C4EolysReport(status = session.failure ?: ObdDtcStatus.INVALID)
        val level = readLevel(onReading, wallClockMs, exchange)
        onReading(level)
        val result = if (level.partNumber != null && level.status != ObdDtcStatus.UNVALIDATED) {
            level.copy(faults = ObdDtc.decodePsa(ObdDtc.SOURCE_EOLYS_PUMP, exchange("17FF00"))).also(onReading)
        } else level
        // A missing prompt leaves the stream unsynchronized. Only close after completed exchanges.
        exchange("1081")
        return result
    }

    private suspend fun readLevel(
        onReading: (C4EolysReport) -> Unit,
        wallClockMs: () -> Long,
        exchange: suspend (String) -> String
    ): C4EolysReport {
        var failure = ObdDtcStatus.NO_DATA
        var unvalidatedPart: String? = null
        for ((lid, knownParts) in references) {
            val command = "21%02X".format(lid)
            val id = ObdCanReply(ObdDtc.SOURCE_EOLYS_PUMP, 0x21, exchange(command).lines(), command)
            val part = id.payload?.takeIf { it.size == 7 && it[1] == lid }
                ?.drop(2)?.joinToString("") { "%02X".format(it) }
            if (part == null) {
                val reason = id.failure ?: ObdDtcStatus.INVALID
                if (failure == ObdDtcStatus.NO_DATA || reason == ObdDtcStatus.INVALID) failure = reason
                continue
            }
            if (part !in knownParts) {
                unvalidatedPart = part
                continue
            }
            // Publish the validated part before querying 21D4 so a timeout does not discard it.
            onReading(C4EolysReport(part, null, ObdDtcStatus.NO_DATA))
            val level = ObdCanReply(ObdDtc.SOURCE_EOLYS_PUMP, 0x21, exchange("21D4").lines(), "21D4")
            val percent = level.payload?.takeIf { it.size == 3 && it[1] == 0xD4 && it[2] <= 100 }?.last()
            val status = if (percent == null) level.failure ?: ObdDtcStatus.INVALID else ObdDtcStatus.OK
            return C4EolysReport(part, percent, status, readAtMillis = percent?.let { wallClockMs() })
        }
        return if (unvalidatedPart != null) C4EolysReport(partNumber = unvalidatedPart, status = ObdDtcStatus.UNVALIDATED)
        else C4EolysReport(status = failure)
    }
}
