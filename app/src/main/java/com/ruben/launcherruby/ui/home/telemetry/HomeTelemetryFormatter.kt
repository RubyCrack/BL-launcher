package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.core.events.LauncherEventBus
import java.util.Locale

object HomeTelemetryFormatter {

    private const val KM_PER_MILE = 1.609344

    fun kmToMiles(km: Float): Float = (km / KM_PER_MILE).toFloat()

    fun kmToMiles(km: Double): Double = km / KM_PER_MILE

    fun formatBoost(boost: Float): String {
        if (isUnknownTelemetry(boost)) return "-- bar"
        return String.format(Locale.US, "%.1f bar", boost.coerceAtLeast(0f))
    }

    /** Autonomía (km) del cluster de combustible. Sin dato o negativo → "--". */
    fun formatRange(rangeKm: Int): String =
        if (isKnownTelemetry(rangeKm) && rangeKm >= 0) "$rangeKm km" else "--"

    /** Velocidad del vehículo. Cero es detenido; null o negativo significa sin muestra válida. */
    fun formatSpeed(speedKmh: Int?, inKm: Boolean = true): String =
        if (speedKmh == null || speedKmh < 0) "--"
        else (if (inKm) speedKmh else kotlin.math.round(kmToMiles(speedKmh.toDouble())).toInt()).toString()

    fun speedUnit(inKm: Boolean): String = if (inKm) "km/h" else "mph"

    /** Converts only the displayed trip distance; stored totals remain in km. */
    fun formatTripDistance(km: Double, inKm: Boolean = true): String =
        String.format(Locale.US, "%.1f", if (inKm) km else kmToMiles(km))

    /** Velocidad media del ordenador de viaje. Sin recorrido aún → "--". */
    fun formatTripAvgSpeed(kmh: Double, inKm: Boolean = true): String =
        if (kmh <= 0.0 || kmh.isNaN()) "--"
        else kotlin.math.round(if (inKm) kmh else kmToMiles(kmh)).toInt().toString()

    /** Tiempo transcurrido del ordenador de viaje, formato H:MM. */
    fun formatTripTime(elapsedMillis: Long): String {
        val totalMinutes = elapsedMillis / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return String.format(Locale.US, "%d:%02d", hours, minutes)
    }

    // Variantes que devuelven NaN para "sin dato": el gauge lo pinta como "--" en vez de fijar el
    // valor desconocido al mínimo de la escala (p.ej. aceite→40°C, voltaje→10V).
    fun intValueOrNaN(value: Int): Float =
        if (isKnownTelemetry(value)) value.toFloat() else Float.NaN

    fun floatValueOrNaN(value: Float): Float =
        if (isUnknownTelemetry(value)) Float.NaN else value

    fun isKnownTelemetry(value: Int): Boolean =
        value != CarTelemetryManager.UNKNOWN_INT

    fun isUnknownTelemetry(value: Float): Boolean =
        value.isNaN()

    fun resolveStatus(state: CarTelemetryManager.CarState): LauncherEventBus.TelemetryStatus {
        val hasCanbus = !state.canTimedOut && (
            isKnownTelemetry(state.canRpm) ||
                isKnownTelemetry(state.canSpeed) ||
                isKnownTelemetry(state.temperaturaExterior) ||
                isKnownTelemetry(state.lucesEncendidas) ||
                isKnownTelemetry(state.puertaAbierta)
            )
        return if (hasCanbus) LauncherEventBus.TelemetryStatus.CANBUS
            else LauncherEventBus.TelemetryStatus.UNKNOWN
    }

    fun resolveDetail(
        state: CarTelemetryManager.CarState,
        status: LauncherEventBus.TelemetryStatus
    ): String =
        when (status) {
            LauncherEventBus.TelemetryStatus.CANBUS ->
                canbusDataSummary(state)
            LauncherEventBus.TelemetryStatus.TIMEOUT ->
                "Telemetría perdida"
            LauncherEventBus.TelemetryStatus.UNKNOWN -> "Esperando datos CAN"
        }

    private fun canbusDataSummary(state: CarTelemetryManager.CarState): String {
        val rpm = state.canRpm.takeIf(::isKnownTelemetry)?.toString() ?: "s/d"
        val speed = state.canSpeed.takeIf(::isKnownTelemetry)?.let { "$it km/h" } ?: "s/d"
        return "CANBus · Vel $speed · RPM $rpm"
    }

    internal fun resolveBatteryVoltage(
        primary: Float,
        secondary: Float?,
        adapter: Float?
    ): Float? = primary.takeIf { it in 6f..32f }
        ?: secondary?.takeIf { it in 6f..32f }
        ?: adapter?.takeIf { it in 6f..32f }
}
