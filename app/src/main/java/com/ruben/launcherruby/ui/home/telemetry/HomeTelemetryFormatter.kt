package com.ruben.launcherruby.ui.home.telemetry

import android.os.SystemClock
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.core.events.LauncherEventBus
import java.util.Locale

object HomeTelemetryFormatter {

    fun formatBoost(boost: Float): String {
        if (isUnknownTelemetry(boost)) return "-- bar"
        return String.format(Locale.US, "%.1f bar", boost.coerceAtLeast(0f))
    }

    /** Autonomía (km) del cluster de combustible. Sin dato o negativo → "--". */
    fun formatRange(rangeKm: Int): String =
        if (isKnownTelemetry(rangeKm) && rangeKm >= 0) "$rangeKm km" else "--"

    /** Velocidad CAN/OBD. Cero es detenido; null o negativo significa sin muestra válida. */
    fun formatSpeed(speedKmh: Int?): String =
        if (speedKmh != null && speedKmh >= 0) speedKmh.toString() else "--"

    /** Distancia del ordenador de viaje (TripComputer), en km con 1 decimal. */
    fun formatTripDistance(km: Double): String =
        String.format(Locale.US, "%.1f", km)

    /** Velocidad media del ordenador de viaje. Sin recorrido aún → "--". */
    fun formatTripAvgSpeed(kmh: Double): String =
        if (kmh <= 0.0 || kmh.isNaN()) "--" else kmh.toInt().toString()

    /** Tiempo transcurrido del ordenador de viaje, formato H:MM. */
    fun formatTripTime(elapsedMillis: Long): String {
        val totalMinutes = elapsedMillis / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return String.format(Locale.US, "%d:%02d", hours, minutes)
    }

    fun intValueOrZero(value: Int): Float =
        if (isKnownTelemetry(value)) value.toFloat() else 0f

    fun floatValueOrZero(value: Float): Float =
        if (isUnknownTelemetry(value)) 0f else value

    // Variantes que devuelven NaN para "sin dato": el gauge lo pinta como "--" en vez de fijar el
    // valor desconocido al mínimo de la escala (p.ej. aceite→40°C, voltaje→10V).
    fun intValueOrNaN(value: Int): Float =
        if (isKnownTelemetry(value)) value.toFloat() else Float.NaN

    fun floatValueOrNaN(value: Float): Float =
        if (isUnknownTelemetry(value)) Float.NaN else value

    /** Estado de puertas (CAN). Abierta es la única condición de alerta. */
    fun formatDoorStatus(mask: Int): String =
        when (telemetryBooleanOrNull(mask)) {
            true -> "DOOR OPEN"
            false -> "DOORS OK"
            null -> "--"
        }

    /** Estado de luces (CAN). Informativo, sin coloreado de alerta. */
    fun formatLightsStatus(mask: Int): String =
        when (telemetryBooleanOrNull(mask)) {
            true -> "LIGHTS ON"
            false -> "LIGHTS OFF"
            null -> "--"
        }

    fun telemetryBooleanOrNull(value: Int): Boolean? =
        when (value) {
            1 -> true
            0 -> false
            else -> null
        }

    fun isKnownTelemetry(value: Int): Boolean =
        value != CarTelemetryManager.UNKNOWN_INT

    fun isUnknownTelemetry(value: Float): Boolean =
        value.isNaN()

    fun resolveStatus(state: CarTelemetryManager.CarState): LauncherEventBus.TelemetryStatus {
        val hasTorque = !state.obdTimedOut && (
            isKnownTelemetry(state.obdRpm) ||
                isKnownTelemetry(state.obdSpeed) ||
                !isUnknownTelemetry(state.turboBoost) ||
                !isUnknownTelemetry(state.engineLoad) ||
                isKnownTelemetry(state.coolantTemp) ||
                !isUnknownTelemetry(state.batteryVoltage) ||
                isKnownTelemetry(state.intakeTemp) ||
                isKnownTelemetry(state.oilTemp)
            )
        val hasCanbus = !state.canTimedOut && (
            isKnownTelemetry(state.canRpm) ||
                isKnownTelemetry(state.canSpeed) ||
                isKnownTelemetry(state.temperaturaExterior) ||
                isKnownTelemetry(state.lucesEncendidas) ||
                isKnownTelemetry(state.puertaAbierta)
            )
        return when {
            hasTorque && hasCanbus -> LauncherEventBus.TelemetryStatus.HYBRID
            hasTorque -> LauncherEventBus.TelemetryStatus.TORQUE
            hasCanbus -> LauncherEventBus.TelemetryStatus.CANBUS
            else -> LauncherEventBus.TelemetryStatus.UNKNOWN
        }
    }

    fun resolveDetail(
        state: CarTelemetryManager.CarState,
        status: LauncherEventBus.TelemetryStatus,
        lastObdEventMs: Long = 0L
    ): String =
        when (status) {
            LauncherEventBus.TelemetryStatus.TORQUE ->
                "Torque OK ${torqueDataSummary(state, lastObdEventMs)}"
            LauncherEventBus.TelemetryStatus.HYBRID ->
                "Hybrid OK ${torqueDataSummary(state, lastObdEventMs)}"
            LauncherEventBus.TelemetryStatus.CANBUS ->
                canbusDataSummary(state)
            LauncherEventBus.TelemetryStatus.TIMEOUT ->
                "Telemetría perdida"
            LauncherEventBus.TelemetryStatus.UNKNOWN ->
                if (state.torqueInstalled) "Torque instalado, esperando datos" else "Torque no instalado"
        }

    private fun torqueDataSummary(state: CarTelemetryManager.CarState, lastObdEventMs: Long): String {
        val pid = state.lastObdPidName.ifBlank { "DATA" }
        val rpm = state.obdRpm.takeIf(::isKnownTelemetry)?.let { "RPM $it" }
        val speed = state.obdSpeed.takeIf(::isKnownTelemetry)?.let { "${it}km/h" }
        val age = lastObdEventMs.takeIf { it > 0L }?.let {
            "${((SystemClock.elapsedRealtime() - it) / 1000L).coerceAtLeast(0L)}s"
        }
        return listOfNotNull(pid, rpm, speed, age).joinToString(" · ")
    }

    private fun canbusDataSummary(state: CarTelemetryManager.CarState): String {
        val rpm = state.canRpm.takeIf(::isKnownTelemetry)?.toString() ?: "s/d"
        val speed = state.canSpeed.takeIf(::isKnownTelemetry)?.let { "$it km/h" } ?: "s/d"
        return "CANBus · Vel $speed · RPM $rpm"
    }
}
