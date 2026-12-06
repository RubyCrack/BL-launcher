package com.ruben.launcherruby.hardware.obd

import android.content.Context
import android.os.SystemClock
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.state.FuelAverageAccumulator
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionPolicy
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.delay

/** Session-only estimate for captures made while the dashboard average isn't visible. */
internal class ObdFuelComparisonCapture(context: Context, private val id: String) {
    private val profiles = ProfilePrefsManager(context)

    suspend fun record(readObdSpeed: () -> ObdPidReading?) {
        val accumulator = FuelAverageAccumulator()
        var revision = JancarMcuEventMonitor.state.value.powerRevision
        var admitAfter = SystemClock.elapsedRealtime()
        var lastSampleLogged = 0L
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val power = JancarMcuEventMonitor.state.value
            val source = if (power.powerAwake) {
                CarTelemetryManager.normalizeTelemetrySource(
                    profiles.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE)
                )
            } else {
                CarTelemetryManager.SOURCE_ICAR
            }
            val outcome = step(
                accumulator = accumulator,
                nowMs = now,
                powerAwake = power.powerAwake,
                powerRevision = power.powerRevision,
                previousRevision = revision,
                admitAfterMs = admitAfter,
                telemetrySource = source,
                can = JancarCanBusClient.state.value,
                obdSpeed = readObdSpeed()
            )
            revision = outcome.revision
            admitAfter = outcome.admitAfterMs
            if (power.powerAwake && (lastSampleLogged == 0L || now - lastSampleLogged >= 5_000)) {
                lastSampleLogged = now
                ObdDiagnosticRecording.log(id, outcome.logLine)
            }
            delay(1_000)
        }
    }

    internal data class StepOutcome(
        val revision: Long,
        val admitAfterMs: Long,
        val logLine: String
    )

    internal companion object {
        fun step(
            accumulator: FuelAverageAccumulator,
            nowMs: Long,
            powerAwake: Boolean,
            powerRevision: Long,
            previousRevision: Long,
            admitAfterMs: Long,
            telemetrySource: String,
            can: JancarCanBusClient.NativeCanState,
            obdSpeed: ObdPidReading?
        ): StepOutcome {
            if (!powerAwake || powerRevision != previousRevision) {
                accumulator.pause()
                val nextAdmit = nowMs
                if (!powerAwake) {
                    return StepOutcome(powerRevision, nextAdmit, "")
                }
                return sampleStep(accumulator, nowMs, powerRevision, nextAdmit, telemetrySource, can, obdSpeed)
            }
            return sampleStep(accumulator, nowMs, powerRevision, admitAfterMs, telemetrySource, can, obdSpeed)
        }

        private fun sampleStep(
            accumulator: FuelAverageAccumulator,
            nowMs: Long,
            powerRevision: Long,
            admitAfterMs: Long,
            telemetrySource: String,
            can: JancarCanBusClient.NativeCanState,
            obdSpeed: ObdPidReading?
        ): StepOutcome {
            val enabled = CarTelemetryManager.normalizeTelemetrySource(telemetrySource) != CarTelemetryManager.SOURCE_ICAR
            val instant = InstantConsumptionPolicy.resolve(nowMs, enabled && can.lastFuelSampleAtMs >= admitAfterMs, can)
            val obd = obdSpeed?.takeIf { it.receivedAtMs >= admitAfterMs && nowMs - it.receivedAtMs in 0..2_000L }
                ?.value?.toDouble()
            val canSpeed = can.speed.takeIf {
                enabled && can.connected && can.lastSpeedAtMs >= admitAfterMs &&
                    nowMs - can.lastSpeedAtMs in 0..2_000L && it >= 0
            }?.toDouble()
            accumulator.sample(nowMs, canSpeed ?: obd, instant.reading?.litersPer100Km?.toDouble())
            val line = "FUEL_COMPARISON_AVERAGE sampleElapsedMs=$nowMs canStatus=${instant.canStatus} " +
                "speedSource=${if (canSpeed != null) "CAN" else if (obd != null) "OBD" else "NONE"} " +
                "average=${accumulator.average ?: "--"} distanceKm=${accumulator.distanceKm} fuelLiters=${accumulator.liters}"
            return StepOutcome(powerRevision, admitAfterMs, line)
        }
    }
}
