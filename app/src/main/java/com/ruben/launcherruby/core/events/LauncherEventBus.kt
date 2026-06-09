package com.ruben.launcherruby.core.events

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.location.Location
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object LauncherEventBus {

    enum class TelemetryStatus {
        UNKNOWN,
        CANBUS,
        TORQUE,
        HYBRID,
        TIMEOUT
    }

    data class HealthState(
        val telemetryStatus: TelemetryStatus = TelemetryStatus.UNKNOWN,
        val telemetryDetail: String = "--",
        val lastTelemetryAtMs: Long = 0L,
        val thermalActive: Boolean = false,
        val thermalTempC: Int? = null,
        val lastGpsFixAtMs: Long = 0L,
        val lastGpsAccuracyM: Float? = null,
        val lastGpsProvider: String? = null,
        // FIX-M7: Velocidad GPS en km/h para fallback de HMI adaptativo
        // cuando no hay telemétrica CAN/OBD.
        val lastGpsSpeedKmh: Int = 0
    )

    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health.asStateFlow()

    fun updateTelemetry(status: TelemetryStatus, detail: String = "--") {
        val now = SystemClock.elapsedRealtime()
        _health.update { previous ->
            val statusChanged = previous.telemetryStatus != status
            val detailChanged = previous.telemetryDetail != detail
            val shouldRefreshTimestamp =
                status != TelemetryStatus.TIMEOUT &&
                        now - previous.lastTelemetryAtMs >= TELEMETRY_TIMESTAMP_THROTTLE_MS
            if (!statusChanged && !detailChanged && !shouldRefreshTimestamp) return@update previous

            previous.copy(
                telemetryStatus = status,
                telemetryDetail = detail,
                lastTelemetryAtMs = if (statusChanged || shouldRefreshTimestamp) now else previous.lastTelemetryAtMs
            )
        }
    }

    fun updateThermal(active: Boolean, tempC: Int?) {
        _health.update { previous ->
            // FIX: evita copy() y emisión si el estado no cambió.
            // En hardware con thermal throttling frecuente este callback puede dispararse
            // repetidamente con los mismos valores, generando copies y GC pressure innecesarios.
            if (previous.thermalActive == active && previous.thermalTempC == tempC) return@update previous
            previous.copy(
                thermalActive = active,
                thermalTempC = tempC
            )
        }
    }

    fun updateGps(location: Location) {
        val now = SystemClock.elapsedRealtime()
        _health.update { previous ->
            // FIX: throttle GPS en el bus. GPS a 1Hz en Dispatchers.IO puede emitir aunque
            // ningún dato útil haya cambiado para la UI. Si el último fix fue hace menos de
            // GPS_THROTTLE_MS y accuracy+provider no cambiaron, se descarta la actualización.
            // Evita copies de HealthState y emissions de StateFlow en el Main Thread
            // por cada fix GPS aunque la cabeza del usuario no se haya movido.
            val newAccuracy = location.takeIf { it.hasAccuracy() }?.accuracy
            val newProvider = location.provider
            val newSpeedKmh = if (location.hasSpeed()) (location.speed * 3.6f).toInt() else previous.lastGpsSpeedKmh
            val elapsed = now - previous.lastGpsFixAtMs

            if (elapsed < GPS_THROTTLE_MS &&
                newAccuracy == previous.lastGpsAccuracyM &&
                newProvider == previous.lastGpsProvider &&
                newSpeedKmh == previous.lastGpsSpeedKmh
            ) return@update previous

            previous.copy(
                lastGpsFixAtMs = now,
                lastGpsAccuracyM = newAccuracy,
                lastGpsProvider = newProvider,
                lastGpsSpeedKmh = newSpeedKmh
            )
        }
    }

    private const val TELEMETRY_TIMESTAMP_THROTTLE_MS = 1_000L

    // Throttle GPS: descarta updates si vienen en <500ms y no cambia accuracy/provider.
    // Ajustable según el intervalo real configurado en Prefs.Default.GPS_INTERVALO (2000ms).
    private const val GPS_THROTTLE_MS = 500L
}
