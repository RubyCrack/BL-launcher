package com.ruben.launcherruby.ui.home.telemetry

import android.content.Context
import androidx.annotation.StringRes
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionReading
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionValidation
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal object VehicleReadingsFormatter {
    fun formatRange(rangeKm: Int, compact: Boolean): String {
        val formatted = HomeTelemetryFormatter.formatRange(rangeKm)
        return if (compact || formatted != "--") formatted else "— km"
    }

    fun formatInstant(consumption: InstantConsumptionReading?, compact: Boolean): String {
        if (consumption == null) return if (compact) "--" else "— L/100 km"
        val prefix = if (consumption.validation == ConsumptionValidation.UNVALIDATED) "≈ " else ""
        val pattern = if (compact) "%.1f" else "%.1f L/100 km"
        return prefix + String.format(Locale.getDefault(), pattern, consumption.litersPer100Km)
    }

    @StringRes
    fun instantHelpRes(consumption: InstantConsumptionReading?): Int = when (consumption?.source) {
        ConsumptionSource.RAISE_PSA -> R.string.classic_consumption_can_help
        null -> R.string.classic_consumption_unavailable_help
    }

    @StringRes
    fun averageLabelRes(average: AverageConsumptionReading?): Int = when {
        average?.historical == true -> R.string.classic_average_historical
        average?.estimated == true -> R.string.classic_average_estimated
        else -> R.string.classic_average_title
    }

    fun formatAverage(context: Context, average: AverageConsumptionReading?, compact: Boolean): String {
        if (average == null) return if (compact) "--" else context.getString(R.string.classic_average_empty)
        if (compact) {
            val prefix = if (average.estimated) "≈ " else ""
            return prefix + String.format(Locale.getDefault(), "%.1f", average.litersPer100Km)
        }
        val resId = if (average.estimated) R.string.classic_average_value else R.string.classic_average_reported_value
        return context.getString(resId, average.litersPer100Km)
    }

    fun formatAverageContentDescription(
        context: Context,
        average: AverageConsumptionReading?,
        displayedValue: String
    ): String {
        if (average == null) return context.getString(R.string.classic_average_unavailable)
        val resId = if (average.estimated) {
            R.string.classic_average_description
        } else {
            R.string.classic_average_reported_description
        }
        val valueText = if (displayedValue.contains("L/100 km")) displayedValue else "$displayedValue L/100 km"
        val timestamp = DateFormat.getDateTimeInstance().format(Date(average.recordedAtMs))
        return context.getString(resId, valueText, timestamp)
    }
}
