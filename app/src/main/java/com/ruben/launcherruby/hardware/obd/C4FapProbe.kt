package com.ruben.launcherruby.hardware.obd

import kotlinx.coroutines.flow.MutableStateFlow
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

internal data class C4FapReading(
    val regenerationActive: Boolean,
    val distanceSinceRegenerationKm: Int,
    val averageRegenerationIntervalKm: Int,
    val sootGramsPerLitre: Double,
    val differentialPressureMbar: Int,
    val ashPercent: Int,
    val estimatedReplacementDistanceKm: Int,
    val readAtMillis: Long = 0L
)

internal sealed interface C4FapResult {
    data class Success(val reading: C4FapReading) : C4FapResult
    data object Unvalidated : C4FapResult
    data object Unavailable : C4FapResult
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
    private data class Sample(val reading: C4FapReading, val powerRevision: Long) {
        fun forPower(power: McuState): C4FapReading? =
            reading.takeIf { power.powerAwake && power.powerRevision == powerRevision }
    }

    private val sample = MutableStateFlow<Sample?>(null)
    val latestReading = combine(sample, JancarMcuEventMonitor.state) { sample, power -> sample?.forPower(power) }
        .distinctUntilChanged()

    fun currentReading(): C4FapReading? = sample.value?.forPower(JancarMcuEventMonitor.state.value)

    fun publish(reading: C4FapReading, powerRevision: Long) {
        sample.value = Sample(reading.copy(readAtMillis = System.currentTimeMillis()), powerRevision)
    }

    fun clearReading() {
        sample.value = null
    }

    suspend fun read(exchange: suspend (String) -> String): C4FapResult {
        val protocol = exchange("ATDPN").trim()
        if (protocol != "6" && !protocol.equals("A6", ignoreCase = true)) return C4FapResult.Unavailable
        for (command in setup) {
            if (!exchange(command).trim().equals("OK", ignoreCase = true)) return C4FapResult.Unavailable
        }

        val identity = decodeRecord(exchange("21FE"), 0xFE, 24) ?: return C4FapResult.Unavailable
        if (identity[4] != 0x03) return C4FapResult.Unavailable
        if (identity.unsigned(22, 3) !in b7SoftwareReferences) return C4FapResult.Unvalidated

        val data = decodeRecord(exchange("21CB"), 0xCB, 37) ?: return C4FapResult.Unavailable
        return C4FapResult.Success(C4FapReading(
            regenerationActive = data[27] and 0x04 != 0,
            distanceSinceRegenerationKm = data.unsigned(29, 2),
            averageRegenerationIntervalKm = data.unsigned(31, 2),
            sootGramsPerLitre = data.unsigned(10, 2) / 1000.0,
            differentialPressureMbar = data.unsigned(16, 2),
            ashPercent = data[11],
            estimatedReplacementDistanceKm = data.unsigned(13, 3)
        ))
    }

    private fun decodeRecord(raw: String, lid: Int, dataLength: Int): List<Int>? {
        val length = dataLength + 2
        val lines = raw.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.firstOrNull()?.toIntOrNull(16) != length) return null

        // CAF1 with headers off prints 6 bytes in frame zero and up to 7 in each continuation.
        val frame = ArrayList<Int>(length)
        for ((index, chunk) in lines.drop(1).withIndex()) {
            val expected = minOf(length - frame.size, if (index == 0) 6 else 7)
            if (!chunk.startsWith("$index:")) return null
            val bytes = ObdHexDecoder.parseHexLine(chunk.substringAfter(':')) ?: return null
            if (bytes.size != expected) return null
            frame.addAll(bytes)
        }
        if (frame.size != length || frame[0] != 0x61 || frame[1] != lid) return null
        return frame.drop(2)
    }

    private fun List<Int>.unsigned(firstByte: Int, size: Int): Int =
        subList(firstByte - 1, firstByte - 1 + size).fold(0) { value, byte -> (value shl 8) or byte }
}
