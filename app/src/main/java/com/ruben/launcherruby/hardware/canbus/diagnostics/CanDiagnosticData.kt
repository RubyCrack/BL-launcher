package com.ruben.launcherruby.hardware.canbus.diagnostics

import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import java.util.Locale

internal fun fuelContractLog(unit: String): String =
    "fuelUnit=$unit fuelValueStage=oem_decoded fuelConversion=none " +
        "fuelValidation=unvalidated fuelTimestamp=dashboard_delivery"

internal fun fuelContinuityLog(state: com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState, nowMs: Long): String {
    val age = if (state.fuelValueChangedAtMs in 1..nowMs) (nowMs - state.fuelValueChangedAtMs).toString() else "--"
    return "fuelUnchangedForMs=$age fuelRepeatedCallbacks=${state.repeatedFuelCallbacks}"
}

internal data class DashboardDiagnosticData(
    val tripOneKm: Int = UNKNOWN_INT,
    val rangeKm: Int = UNKNOWN_INT,
    val ambientStored: Float = UNKNOWN_FLOAT
) {
    @Volatile private var tripLog: String? = null

    fun merge(tripOneKm: Int, rangeKm: Int, ambientStored: Float): DashboardDiagnosticData {
        val trip = tripOneKm.knownOr(this.tripOneKm)
        val range = rangeKm.knownOr(this.rangeKm)
        val ambient = ambientStored.knownOr(this.ambientStored)
        if (trip == this.tripOneKm && range == this.rangeKm &&
            ambient.toBits() == this.ambientStored.toBits()
        ) return this
        return DashboardDiagnosticData(trip, range, ambient)
    }

    fun toTripLog(): String = tripLog ?: (
        "trip1Km=${tripOneKm.asDiagnosticLogValue()} " +
            "rangeKm=${rangeKm.asDiagnosticLogValue()} " +
            "ambientC=${ambientStored.toAmbientCelsius().asDiagnosticLogValue()}"
        ).also { tripLog = it }
}

internal class FuelSampleDiagnosticGate(
    private val sampleIntervalMs: Long = DEFAULT_SAMPLE_INTERVAL_MS
) {
    data class Decision(
        val shouldLog: Boolean,
        val sampleGapMs: Long = 0L,
        val callbacksSuppressed: Int = 0
    )

    init {
        require(sampleIntervalMs > 0L) { "sampleIntervalMs must be greater than zero" }
    }

    private var lastEmittedAtMs: Long? = null
    private var callbacksSuppressed = 0

    @Synchronized
    fun evaluate(nowMs: Long): Decision {
        val lastAt = lastEmittedAtMs
        if (lastAt != null && nowMs - lastAt < sampleIntervalMs) {
            callbacksSuppressed++
            return SUPPRESSED
        }

        val decision = Decision(
            shouldLog = true,
            sampleGapMs = lastAt?.let { nowMs - it } ?: 0L,
            callbacksSuppressed = callbacksSuppressed
        )
        lastEmittedAtMs = nowMs
        callbacksSuppressed = 0
        return decision
    }

    @Synchronized
    fun reset() {
        lastEmittedAtMs = null
        callbacksSuppressed = 0
    }

    private companion object {
        const val DEFAULT_SAMPLE_INTERVAL_MS = 1_000L
        val SUPPRESSED = Decision(shouldLog = false)
    }
}

internal data class JancarStatusDiagnosticData(
    val powerStatus: Int = UNKNOWN_INT,
    val accOn: Boolean? = null,
    val fastReverse: Boolean? = null,
    val ccdStatus: Int = UNKNOWN_INT,
    val handbrakeStatus: Int = UNKNOWN_INT
) {
    fun toStatusLog(): String =
        "power=${powerStatus.asDiagnosticLogValue()} " +
            "acc=${accOn.asDiagnosticLogValue()} " +
            "fastReverse=${fastReverse.asDiagnosticLogValue()} " +
            "ccd=${ccdStatus.asDiagnosticLogValue()} " +
            "handbrake=${handbrakeStatus.asDiagnosticLogValue()}"
}

internal class PsaHvacSetpointCalibration private constructor(
    private val offsetC: Float
) {
    fun resolve(value: Float, unit: Int, min: Float, max: Float): HvacSetpoint {
        if (!value.isKnownTelemetry() || unit !in 0..1 ||
            !min.isKnownTelemetry() || !max.isKnownTelemetry() || min >= max
        ) return HvacSetpoint()
        // PSA HvacInfo determines LO/HI from its range, before unit conversion or calibration.
        if (value < min) return HvacSetpoint(limit = HvacSetpoint.Limit.LO)
        if (value > max) return HvacSetpoint(limit = HvacSetpoint.Limit.HI)
        val celsius = if (unit == 1) (value - 32f) * 5f / 9f else value
        return HvacSetpoint(celsius = celsius - offsetC)
    }

    companion object {
        fun from(config: JancarCanBoxConfig): PsaHvacSetpointCalibration {
            val needsRaiseCorrection =
                config.brand.equals("Citroen", ignoreCase = true) &&
                    config.model.equals("C4L", ignoreCase = true) &&
                    config.year.filter(Char::isDigit) == "20102012" &&
                    config.canbox.equals("Raise", ignoreCase = true)
            return PsaHvacSetpointCalibration(
                offsetC = if (needsRaiseCorrection) PSA_RAISE_SETPOINT_OFFSET_C else 0f
            )
        }
    }
}

internal data class HvacSetpoint(
    val celsius: Float = UNKNOWN_FLOAT,
    val limit: Limit? = null
) {
    enum class Limit { LO, HI }
    fun toLog(): String = limit?.name ?: celsius.asDiagnosticLogValue()
}

internal data class HvacDiagnosticData(
    val power: Int = UNKNOWN_INT,
    val ac: Int = UNKNOWN_INT,
    val maxAc: Int = UNKNOWN_INT,
    val recirculation: Int = UNKNOWN_INT,
    val autoRecirculation: Int = UNKNOWN_INT,
    val dual: Int = UNKNOWN_INT,
    val frontDemist: Int = UNKNOWN_INT,
    val rearDemist: Int = UNKNOWN_INT,
    val leftTemp: HvacSetpoint = HvacSetpoint(),
    val rightTemp: HvacSetpoint = HvacSetpoint(),
    val oemLeftTemp: Float = UNKNOWN_FLOAT,
    val oemRightTemp: Float = UNKNOWN_FLOAT,
    val leftUnit: Int = UNKNOWN_INT,
    val rightUnit: Int = UNKNOWN_INT,
    val leftMin: Float = UNKNOWN_FLOAT,
    val leftMax: Float = UNKNOWN_FLOAT,
    val rightMin: Float = UNKNOWN_FLOAT,
    val rightMax: Float = UNKNOWN_FLOAT,
    val fanLevel: Int = UNKNOWN_INT,
    val airflowMode: Int = UNKNOWN_INT,
    val outsideTemp: Float = UNKNOWN_FLOAT
) {
    fun toLog(): String =
        "power=${power.asDiagnosticLogValue()} ac=${ac.asDiagnosticLogValue()} " +
            "maxAc=${maxAc.asDiagnosticLogValue()} recirc=${recirculation.asDiagnosticLogValue()} " +
            "autoRecirc=${autoRecirculation.asDiagnosticLogValue()} dual=${dual.asDiagnosticLogValue()} " +
            "frontDemist=${frontDemist.asDiagnosticLogValue()} " +
            "rearDemist=${rearDemist.asDiagnosticLogValue()} " +
            "leftC=${leftTemp.toLog()} rightC=${rightTemp.toLog()} " +
            "oemLeft=${oemLeftTemp.asDiagnosticLogValue()} oemRight=${oemRightTemp.asDiagnosticLogValue()} " +
            "leftUnit=${leftUnit.asDiagnosticLogValue()} rightUnit=${rightUnit.asDiagnosticLogValue()} " +
            "leftMin=${leftMin.asDiagnosticLogValue()} leftMax=${leftMax.asDiagnosticLogValue()} " +
            "rightMin=${rightMin.asDiagnosticLogValue()} rightMax=${rightMax.asDiagnosticLogValue()} " +
            "fan=${fanLevel.asDiagnosticLogValue()} airflow=${airflowMode.asDiagnosticLogValue()} " +
            "outsideC=${outsideTemp.asDiagnosticLogValue()}"
}

internal data class AlarmDiagnosticEntry(
    val title: Boolean,
    val text: String
)

internal data class AlarmDiagnosticGroup(
    val groupId: Int,
    val entries: List<AlarmDiagnosticEntry>
)

internal fun List<AlarmDiagnosticGroup>.toAlertLog(): String? {
    val activeGroups = mapNotNull { group ->
        val items = group.entries.filterNot { it.title }.map { it.text }.filter { it.isNotBlank() }
        if (items.isEmpty()) return@mapNotNull null
        val title = group.entries.firstOrNull { it.title }?.text.orEmpty().ifBlank { "--" }
        "group=${group.groupName()} title=${title.asToken()} items=${items.joinToString("+") { it.asToken() }}"
    }
    return activeGroups.joinToString(" | ").ifBlank { null }
}

internal fun quantizeSteeringAngle(angle: Int, step: Int = STEERING_STEP): Int {
    if (angle == UNKNOWN_INT || step <= 0) return angle
    return Math.floorDiv(angle, step) * step
}

internal fun isValidAlarmGroupCount(count: Int): Boolean = count in 0..MAX_ALARM_GROUPS

internal fun isValidAlarmEntryCount(count: Int): Boolean = count in 0..MAX_ALARM_ENTRIES

private fun AlarmDiagnosticGroup.groupName(): String = when (groupId) {
    0 -> "warnings"
    1 -> "functions"
    2 -> "diagnostics"
    else -> groupId.toString()
}

private fun String.asToken(): String =
    trim().replace(Regex("\\s+"), "_").replace('|', '_')

private fun Int.knownOr(previous: Int): Int = if (this == UNKNOWN_INT) previous else this

private fun Float.knownOr(previous: Float): Float = if (isKnownTelemetry()) this else previous

private fun Float.isKnownTelemetry(): Boolean = isFinite() && this > INVALID_FLOAT_SENTINEL

private fun Float.toAmbientCelsius(): Float =
    if (isKnownTelemetry()) this - AMBIENT_OFFSET_C else UNKNOWN_FLOAT

internal fun Int.asDiagnosticLogValue(): String = if (this == UNKNOWN_INT) "--" else toString()

internal fun Float.asDiagnosticLogValue(): String =
    if (!isKnownTelemetry()) "--" else String.format(Locale.US, "%.1f", this)

internal fun Float.asBatteryVoltageLogValue(): String =
    if (!isKnownTelemetry()) "--" else String.format(Locale.US, "%.1fV", this)

private fun Boolean?.asDiagnosticLogValue(): String = this?.toString() ?: "--"

internal const val MAX_ALARM_GROUPS = 8
internal const val MAX_ALARM_ENTRIES = 64
private const val STEERING_STEP = 25
private const val AMBIENT_OFFSET_C = 40f
private const val PSA_RAISE_SETPOINT_OFFSET_C = 2f
private const val INVALID_FLOAT_SENTINEL = -500f
internal const val UNKNOWN_INT = Int.MIN_VALUE
internal val UNKNOWN_FLOAT = Float.NaN

internal fun signalDiagnosticLines(
    can: com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState,
    icar: com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState,
    now: Long
): List<String> = listOf(
        "CAN_SIGNALS source=dashboard deliveryAgeMs=${diagnosticAge(now, can.lastDashboardAtMs)} " +
            "speedKmh=${can.speed.asDiagnosticLogValue()} speedAgeMs=${diagnosticAge(now, can.lastSpeedAtMs)} " +
            "rpm=${can.rpm.asDiagnosticLogValue()} rpmAgeMs=${diagnosticAge(now, can.lastRpmAtMs)} " +
            "coolantC=${can.coolantTemp.asDiagnosticLogValue()} coolantAgeMs=${diagnosticAge(now, can.lastCoolantAtMs)} " +
            "fuelDeliveryAgeMs=${diagnosticAge(now, can.lastFuelSampleAtMs)} valueValidation=unvalidated " +
            "leftTurn=${can.leftTurn.asDiagnosticLogValue()} rightTurn=${can.rightTurn.asDiagnosticLogValue()} " +
            "hazard=${can.hazard.asDiagnosticLogValue()} doorMask=${can.cabin.simpleDoorMask().asDiagnosticLogValue()} " +
            "timestampScope=oem_delivery",
        "ICAR_SIGNALS source=icar_cache deliveryAgeMs=${diagnosticAge(now, icar.lastSampleAtMs)} " +
            "speedKmh=${icar.speed.asDiagnosticLogValue()} speedAgeMs=${diagnosticAge(now, icar.lastSpeedAtMs)} " +
            "rpm=${icar.rpm.asDiagnosticLogValue()} rpmAgeMs=${diagnosticAge(now, icar.lastRpmAtMs)} " +
            "steering=${icar.steeringAngle.asDiagnosticLogValue()} battery=${icar.batteryVoltage.asBatteryVoltageLogValue()} " +
            "batteryAgeMs=${diagnosticAge(now, icar.lastBatteryAtMs)} doorMask=${icar.doorMask.asDiagnosticLogValue()} " +
            "lightMask=${icar.lightMask.asDiagnosticLogValue()} valueValidation=unvalidated timestampScope=oem_delivery",
)

internal fun diagnosticAge(nowMs: Long, eventMs: Long): String =
    if (eventMs <= 0L) "--" else (nowMs - eventMs).coerceAtLeast(0L).toString()
