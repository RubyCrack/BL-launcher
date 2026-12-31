package com.ruben.launcherruby.ui.settings

import android.content.Context
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.C4FapResult
import com.ruben.launcherruby.hardware.obd.C4FapSnapshot
import com.ruben.launcherruby.hardware.obd.ObdDtc
import com.ruben.launcherruby.hardware.obd.ObdDtcReport
import com.ruben.launcherruby.hardware.obd.ObdDtcStatus
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Both the settings card and the export use this snapshot, independently of trace rotation. */
internal fun Context.formatObdDiagnostic(attempt: C4FapSnapshot): String = buildString {
    val dateFormat = DateFormat.getDateTimeInstance()
    append(dateFormat.format(Date(attempt.atMillis))).append(" · ")
    val outcome = attempt.result
    append(when (outcome) {
        is C4FapResult.Success -> formatC4FapReading(outcome.reading)
        C4FapResult.Unvalidated -> getString(R.string.settings_obd_c4_fap_unvalidated)
        C4FapResult.Transient, C4FapResult.Unavailable -> getString(R.string.settings_obd_c4_fap_unavailable)
        C4FapResult.TimedOut -> getString(R.string.settings_obd_timeout)
    })
    val previous = attempt.lastReading
    if (outcome !is C4FapResult.Success && previous != null) {
        val date = previous.readAtMillis.takeIf { it > 0L }?.let { dateFormat.format(Date(it)) } ?: "--"
        append("\n\n").appendLine(getString(R.string.settings_obd_c4_fap_last_valid, date))
        append(formatC4FapReading(previous))
    }
    attempt.diagnostics?.let { manual ->
        val extra = formatObdExtraValues(manual.diagnosticValues)
        if (extra.isNotEmpty()) append("\n\n").append(extra)
        val date = dateFormat.format(Date(manual.atMillis))
        append("\n\n").append(getString(R.string.settings_obd_dtc_title, date))
        val module = manual.eolys
        append('\n').append(getString(R.string.settings_obd_eolys_module))
        if (module == null) {
            append(" · ").append(getString(R.string.settings_obd_not_queried))
        } else {
            module.partNumber?.let { append(" · ").append(it) }
            val level = errorText(module.status) ?: module.percent?.let { "$it %" } ?: getString(R.string.settings_obd_pid_no_data)
            append(" · ").append(level)
            if (module.faults != null) append('\n').append(formatDtcReport(module.faults))
            else if (module.partNumber != null && module.status != ObdDtcStatus.UNVALIDATED) {
                append('\n').append(getString(R.string.settings_obd_dtc_pump_missing))
            }
        }
        for (report in manual.dtcs) append('\n').append(formatDtcReport(report))
        if (!manual.dtcs.map { it.mode }.containsAll(ObdDtc.modes)) {
            append('\n').append(getString(R.string.settings_obd_dtc_incomplete))
        }
    }
}

internal fun Context.formatObdExtraValues(values: Map<String, String>): String =
    values.entries.joinToString("\n") { (command, value) ->
        val label = when (command) {
            "22D519" -> R.string.fap_distance
            "22D520" -> R.string.fap_pressure
            "22D521" -> R.string.fap_regeneration
            "22D525" -> R.string.fap_average
            "22D526" -> R.string.fap_mass
            "22D528" -> R.string.fap_authorized
            "22D52F" -> R.string.fap_clogging
            "22D530" -> R.string.fap_replacement
            "22D57F" -> R.string.fap_additive
            else -> return@joinToString "$command · $value"
        }
        "${getString(label)} ($command) · $value"
    }.let { if (it.isEmpty()) it else getString(R.string.fap_raw_values, it) }

private fun Context.formatC4FapReading(reading: C4FapReading): String {
    val regeneration = if (reading.regenerationActive) R.string.settings_obd_c4_fap_active
        else R.string.settings_obd_c4_fap_inactive
    val values = getString(
        R.string.settings_obd_c4_fap_reading,
        getString(regeneration),
        reading.distanceSinceRegenerationKm,
        reading.averageRegenerationIntervalKm,
        reading.sootGramsPerLitre,
        reading.differentialPressureMbar,
        reading.ashPercent,
        reading.estimatedReplacementDistanceKm
    )
    val details = reading.additive?.let {
        val minimum = if (it.minimumReached) R.string.settings_obd_eolys_low else R.string.settings_obd_eolys_above_min
        values + "\n" + getString(R.string.settings_obd_c4_fap_additive, it.remainingMl, it.capacityMl, getString(minimum))
    } ?: values
    return if (reading.format.provisional) getString(R.string.settings_obd_c4_fap_provisional, details) else details
}

private fun Context.formatDtcReport(report: ObdDtcReport): String {
    val category = when (report.mode) {
        "03" -> getString(R.string.settings_obd_dtc_confirmed)
        "07" -> getString(R.string.settings_obd_dtc_pending)
        "0A" -> getString(R.string.settings_obd_dtc_permanent)
        ObdDtc.MODE_PSA -> getString(
            if (report.source == ObdDtc.SOURCE_EOLYS_PUMP) R.string.settings_obd_dtc_pump_memory
            else R.string.settings_obd_dtc_engine_memory
        )
        else -> report.mode
    }
    val result = errorText(report.status) ?: report.codes.joinToString { (code, statusByte) ->
        val label = statusByte?.let { String.format(Locale.ROOT, "%s [0x%02X]", code, it) } ?: code
        if (report.mode != ObdDtc.MODE_PSA || report.source != ObdDtc.SOURCE_ENGINE) return@joinToString label
        when (code) {
            "P1434" -> getString(R.string.settings_obd_dtc_pump, label)
            "P1435" -> getString(R.string.settings_obd_dtc_pump_can, label)
            else -> label
        }
    }.ifEmpty { getString(R.string.settings_obd_dtc_empty) }
    val source = report.source?.let { "CAN $it · " }.orEmpty()
    return "$source$category (${report.mode}) · $result"
}

private fun Context.errorText(status: ObdDtcStatus): String? = when (status) {
    ObdDtcStatus.NO_DATA -> getString(R.string.settings_obd_pid_no_data)
    ObdDtcStatus.REJECTED -> getString(R.string.settings_obd_dtc_rejected)
    ObdDtcStatus.UNVALIDATED -> getString(R.string.settings_obd_eolys_unvalidated)
    ObdDtcStatus.INVALID -> getString(R.string.settings_obd_pid_invalid)
    ObdDtcStatus.OK -> null
}
