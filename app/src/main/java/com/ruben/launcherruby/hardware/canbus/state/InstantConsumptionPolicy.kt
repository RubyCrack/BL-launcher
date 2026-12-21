package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient

enum class ConsumptionSource { RAISE_PSA }
enum class ConsumptionValidation { UNVALIDATED }
enum class ConsumptionAvailability {
    AVAILABLE, DISABLED, DISCONNECTED, UNKNOWN_UNIT, NO_SAMPLE, INVALID_SAMPLE, INVALID_TIMESTAMP, STALE
}

data class InstantConsumptionReading(
    val litersPer100Km: Float,
    val source: ConsumptionSource,
    val validation: ConsumptionValidation = ConsumptionValidation.UNVALIDATED
)

data class InstantConsumptionResolution(
    val reading: InstantConsumptionReading?,
    val canStatus: ConsumptionAvailability
) {
    fun toDiagnosticLog(): String =
        "consumptionSource=${reading?.source?.name?.lowercase() ?: "none"} " +
            "consumptionValidation=${reading?.validation?.name?.lowercase() ?: "not_available"} " +
            "consumptionStatus=${if (reading != null) "available" else "unavailable"} " +
            "canStatus=${canStatus.name.lowercase()}"
}

/** OEM decoded units are known for this profile; physical accuracy remains unvalidated. */
internal object InstantConsumptionPolicy {
    const val LITERS_PER_100_KM = "L/100km"
    const val UNKNOWN_UNIT = "unknown"
    private const val MIN_DISPLAY_SPEED_KMH = 30

    fun forDisplay(result: InstantConsumptionResolution, speedKmh: Double?): InstantConsumptionResolution =
        if (result.reading == null || (speedKmh != null && speedKmh.isFinite() && speedKmh > MIN_DISPLAY_SPEED_KMH)) {
            result
        } else result.copy(reading = null)

    fun unitFor(config: JancarCanBoxConfig): String = if (
        config.psaRaiseProfileFromSelection || (
            config.isPsaC4LRaise20102012() &&
                config.protocol == "睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf"
        )
    ) LITERS_PER_100_KM else UNKNOWN_UNIT

    fun resolve(
        nowMs: Long,
        canEnabled: Boolean,
        can: JancarCanBusClient.NativeCanState
    ): InstantConsumptionResolution {
        val canStatus = when {
            !canEnabled -> ConsumptionAvailability.DISABLED
            !can.connected -> ConsumptionAvailability.DISCONNECTED
            can.fuelUnit != LITERS_PER_100_KM -> ConsumptionAvailability.UNKNOWN_UNIT
            else -> sampleStatus(can.instantFuelSample, can.lastFuelSampleAtMs, nowMs)
        }
        val reading = if (canStatus == ConsumptionAvailability.AVAILABLE) {
            val normalized = if (can.instantFuelSample == 0f) 0f else can.instantFuelSample
            InstantConsumptionReading(normalized, ConsumptionSource.RAISE_PSA)
        } else null
        return InstantConsumptionResolution(reading, canStatus)
    }

    private fun sampleStatus(value: Float, atMs: Long, nowMs: Long): ConsumptionAvailability = when {
        atMs == 0L -> ConsumptionAvailability.NO_SAMPLE
        atMs < 0L || atMs > nowMs -> ConsumptionAvailability.INVALID_TIMESTAMP
        !value.isFinite() || value < 0f || value > 6553.4f -> ConsumptionAvailability.INVALID_SAMPLE
        nowMs - atMs > 5_000L -> ConsumptionAvailability.STALE
        else -> ConsumptionAvailability.AVAILABLE
    }
}
