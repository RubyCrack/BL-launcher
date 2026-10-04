package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient

enum class ConsumptionSource { TORQUE, RAISE_PSA }
enum class ConsumptionValidation { UNVALIDATED, REFERENCE_VERIFIED }
enum class ConsumptionAvailability {
    AVAILABLE, DISABLED, DISCONNECTED, TIMED_OUT, UNKNOWN_UNIT, NO_SAMPLE, INVALID_SAMPLE, INVALID_TIMESTAMP, STALE
}

data class InstantConsumptionReading(
    val litersPer100Km: Float,
    val source: ConsumptionSource,
    val validation: ConsumptionValidation = ConsumptionValidation.UNVALIDATED
)

data class InstantConsumptionResolution(
    val reading: InstantConsumptionReading?,
    val torqueStatus: ConsumptionAvailability,
    val canStatus: ConsumptionAvailability
) {
    fun toDiagnosticLog(): String =
        "consumptionSource=${reading?.source?.name?.lowercase() ?: "none"} " +
            "consumptionValidation=${reading?.validation?.name?.lowercase() ?: "not_available"} " +
            "consumptionStatus=${if (reading != null) "available" else "unavailable"} " +
            "torqueStatus=${torqueStatus.name.lowercase()} canStatus=${canStatus.name.lowercase()}"
}

/** OEM decoded units are known for this profile; physical accuracy remains unvalidated. */
internal object InstantConsumptionPolicy {
    const val LITERS_PER_100_KM = "L/100km"
    const val UNKNOWN_UNIT = "unknown"

    fun unitFor(config: JancarCanBoxConfig): String = if (
        config.brand.equals("Citroen", ignoreCase = true) &&
        config.model.equals("C4L", ignoreCase = true) &&
        config.year.filter(Char::isDigit) == "20102012" &&
        config.canbox.equals("Raise", ignoreCase = true) &&
        config.protocol == "睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf"
    ) LITERS_PER_100_KM else UNKNOWN_UNIT

    fun freshValue(value: Float, sampledAtMs: Long, nowMs: Long): Float? =
        value.takeIf { sampleStatus(value, sampledAtMs, nowMs) == ConsumptionAvailability.AVAILABLE }

    fun direct(decodedFuel: Float, unit: String, deliveredAtMs: Long, nowMs: Long): Float? =
        if (unit == LITERS_PER_100_KM && decodedFuel <= 6553.4f)
            freshValue(decodedFuel, deliveredAtMs, nowMs) else null

    fun resolve(
        nowMs: Long,
        torqueEnabled: Boolean,
        torqueTimedOut: Boolean,
        torqueSample: TorqueTelemetryParser.ConsumptionSample?,
        canEnabled: Boolean,
        can: JancarCanBusClient.NativeCanState
    ): InstantConsumptionResolution {
        val torqueStatus = when {
            !torqueEnabled -> ConsumptionAvailability.DISABLED
            torqueTimedOut -> ConsumptionAvailability.TIMED_OUT
            else -> sampleStatus(torqueSample?.value ?: Float.NaN, torqueSample?.sampledAtMs ?: 0L, nowMs)
        }
        val canStatus = when {
            !canEnabled -> ConsumptionAvailability.DISABLED
            !can.connected -> ConsumptionAvailability.DISCONNECTED
            can.fuelUnit != LITERS_PER_100_KM -> ConsumptionAvailability.UNKNOWN_UNIT
            can.instantFuelSample > 6553.4f -> ConsumptionAvailability.INVALID_SAMPLE
            else -> sampleStatus(can.instantFuelSample, can.lastFuelSampleAtMs, nowMs)
        }
        val reading = when {
            torqueStatus == ConsumptionAvailability.AVAILABLE ->
                InstantConsumptionReading(requireNotNull(torqueSample).value, ConsumptionSource.TORQUE)
            canStatus == ConsumptionAvailability.AVAILABLE ->
                InstantConsumptionReading(can.instantFuelSample, ConsumptionSource.RAISE_PSA)
            else -> null
        }
        return InstantConsumptionResolution(reading, torqueStatus, canStatus)
    }

    private fun sampleStatus(value: Float, atMs: Long, nowMs: Long): ConsumptionAvailability = when {
        atMs == 0L -> ConsumptionAvailability.NO_SAMPLE
        atMs < 0L || atMs > nowMs -> ConsumptionAvailability.INVALID_TIMESTAMP
        !value.isFinite() || value < 0f -> ConsumptionAvailability.INVALID_SAMPLE
        nowMs - atMs > 5_000L -> ConsumptionAvailability.STALE
        else -> ConsumptionAvailability.AVAILABLE
    }
}
