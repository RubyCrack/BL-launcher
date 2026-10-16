package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.diagnostics.performance.StartupHealthStatus
import com.ruben.launcherruby.core.diagnostics.performance.StartupHealthSummary
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.utils.McuState
import java.util.Locale

internal object SettingsHealthFormatter {
    data class NativeCanSnapshot(
        val connected: Boolean = false,
        val rpm: Int = Int.MIN_VALUE,
        val speed: Int = Int.MIN_VALUE,
        val ambientTemp: Int = Int.MIN_VALUE,
        val leftTurn: Int = Int.MIN_VALUE,
        val rightTurn: Int = Int.MIN_VALUE,
        val hazard: Int = Int.MIN_VALUE,
        val lastDashboardAtMs: Long = 0L,
        val lastLightAtMs: Long = 0L,
        val lastEvent: String = "idle"
    )

    data class IcarSnapshot(
        val connected: Boolean = false,
        val rpm: Int = Int.MIN_VALUE,
        val speed: Int = Int.MIN_VALUE,
        val doorMask: Int = Int.MIN_VALUE,
        val lightMask: Int = Int.MIN_VALUE,
        val lastSampleAtMs: Long = 0L,
        val lastEvent: String = "idle"
    )

    fun startup(summary: StartupHealthSummary, locale: Locale): String {
        val status = when (summary.status) {
            StartupHealthStatus.HEALTHY -> "CORRECTO"
            StartupHealthStatus.DEGRADED -> "PARCIAL"
            StartupHealthStatus.SLOW -> "LENTO"
            StartupHealthStatus.INCOMPLETE -> "INCOMPLETO"
        }
        if (summary.status == StartupHealthStatus.DEGRADED) return "$status · Servicios OEM no disponibles"
        if (summary.status == StartupHealthStatus.INCOMPLETE) {
            val missing = when (summary.missingMilestones.firstOrNull()) {
                StartupMilestone.FIRST_FRAME_PRESENTED -> "pantalla"
                StartupMilestone.HOME_ESSENTIALS_READY -> "funciones"
                StartupMilestone.MAP_INITIALIZED -> "mapa"
                StartupMilestone.DEFERRED_CLIENTS_READY -> "servicios"
                else -> "datos"
            }
            return "$status · Falta $missing"
        }
        val frame = summary.firstFrameMs?.toLong() ?: 0L
        val mapSeconds = (summary.mapMs ?: 0.0) / 1_000.0
        return String.format(locale, "%s · Pantalla %d ms · Mapa %.1f s", status, frame, mapSeconds)
    }

    fun telemetryLabel(status: LauncherEventBus.TelemetryStatus): String = when (status) {
        LauncherEventBus.TelemetryStatus.TORQUE -> "TORQUE OK"
        LauncherEventBus.TelemetryStatus.HYBRID -> "HYBRID OK"
        LauncherEventBus.TelemetryStatus.CANBUS -> "CANBUS OK"
        LauncherEventBus.TelemetryStatus.TIMEOUT -> "SIN DATOS"
        LauncherEventBus.TelemetryStatus.UNKNOWN -> "--"
    }

    fun withTelemetryAge(label: String, lastAtMs: Long, nowElapsedMs: Long): String {
        if (lastAtMs <= 0L || label == "NO INSTALADO" || label == "--") return label
        return "$label · ${age((nowElapsedMs - lastAtMs) / 1_000L)}"
    }

    fun age(ageSeconds: Long): String {
        val clamped = ageSeconds.coerceAtLeast(0L)
        return if (clamped < AGE_MINUTE_SECONDS) "${clamped}s" else "${clamped / AGE_MINUTE_SECONDS}m"
    }

    fun sourceAge(timestampMs: Long, nowElapsedMs: Long): String =
        timestampMs.takeIf { it > 0L }?.let { " · ${age((nowElapsedMs - it) / 1_000L)}" } ?: ""

    fun thermal(level: ThermalLevel, tempC: Int?): String = when (level) {
        ThermalLevel.HOT -> "ACTIVO ${tempC ?: "--"}°"
        ThermalLevel.WARM -> "CALIENTE ${tempC ?: "--"}° · 20 FPS"
        ThermalLevel.NORMAL -> tempC?.let { "OK ${it}°" } ?: "OK"
    }

    fun nativeCan(state: NativeCanSnapshot, nowElapsedMs: Long): String {
        val data = listOfNotNull(
            state.rpm.asKnownOrNull()?.let { "RPM $it" },
            state.speed.asKnownOrNull()?.let { "${it}km/h" },
            state.ambientTemp.asKnownOrNull()?.let { "${it}°" },
            nativeCanLights(state)
        ).joinToString(" · ")
        return when {
            (state.lastDashboardAtMs > 0L || state.lastLightAtMs > 0L) && data.isNotBlank() ->
                "OK $data${sourceAge(maxOf(state.lastDashboardAtMs, state.lastLightAtMs), nowElapsedMs)}"
            state.connected -> "CONECTADO ${state.lastEvent.uppercase()}"
            else -> "OFF ${state.lastEvent.uppercase()}"
        }
    }

    fun mcu(state: McuState): String {
        val key = if (state.lastKeyEventCode >= 0) "K${state.lastKeyEventCode}/${state.lastKeyEventType}" else "K--"
        return listOf(
            if (state.accActive) "ACC ON" else "ACC OFF",
            if (state.reverseActive) "REV ON" else "REV OFF",
            if (state.brakeActive) "BRK ON" else "BRK OFF",
            if (state.zlinkPowerOn) "ZL ON" else "ZL OFF",
            key
        ).joinToString(" · ")
    }

    fun vehicleSources(nativeCan: NativeCanSnapshot, icar: IcarSnapshot): String {
        val parts = buildList {
            nativeCan.speed.asKnownOrNull()?.let { add("CAN ${it}km/h") }
            icar.speed.asKnownOrNull()?.let { add("ICar ${it}km/h") }
            (nativeCan.rpm.asKnownOrNull() ?: icar.rpm.asKnownOrNull())?.let { add("RPM $it") }
        }
        if (parts.isNotEmpty()) return parts.joinToString(" · ")
        return if (nativeCan.connected || icar.connected) "CONECTADO SIN MUESTRAS" else "SIN DATOS"
    }

    fun icar(state: IcarSnapshot, nowElapsedMs: Long): String {
        val data = listOfNotNull(
            state.rpm.asKnownOrNull()?.let { "RPM $it" },
            state.speed.asKnownOrNull()?.let { "${it}km/h" },
            doorMask(state.doorMask),
            lightMask(state.lightMask)
        ).joinToString(" · ")
        return when {
            state.lastSampleAtMs > 0L && data.isNotBlank() -> "OK $data${sourceAge(state.lastSampleAtMs, nowElapsedMs)}"
            state.connected -> "CONECTADO ${state.lastEvent.uppercase()}"
            else -> "OFF ${state.lastEvent.uppercase()}"
        }
    }

    fun doorMask(mask: Int): String? {
        val value = mask.asKnownOrNull() ?: return null
        if (value == 0) return "DOORS OK"
        val labels = listOf(
            DOOR_DRIVER to "DRV", DOOR_PASSENGER to "PAS", DOOR_REAR_LEFT to "RL",
            DOOR_REAR_RIGHT to "RR", DOOR_TRUNK to "TRUNK", DOOR_HOOD to "HOOD"
        ).mapNotNull { (bit, label) -> label.takeIf { value and bit != 0 } }
        return labels.takeIf { it.isNotEmpty() }?.joinToString("+") ?: "DOOR $value"
    }

    fun lightMask(mask: Int): String? {
        val value = mask.asKnownOrNull() ?: return null
        if (value == 0) return null
        val labels = listOf(
            LIGHT_MASK_LEFT to "LEFT",
            LIGHT_MASK_RIGHT to "RIGHT",
            LIGHT_MASK_HAZARD to "WARN"
        ).mapNotNull { (bit, label) -> label.takeIf { value and bit != 0 } }
        return labels.takeIf { it.isNotEmpty() }?.joinToString("+") ?: "LIGHT $value"
    }

    fun gpsFix(provider: String?, accuracyM: Float?, lastFixAtMs: Long, nowElapsedMs: Long): String {
        val accuracy = accuracyM?.let { " ${it.toInt()}m" } ?: ""
        val label = provider?.uppercase()?.take(3) ?: "GPS"
        val ageSeconds = ((nowElapsedMs - lastFixAtMs) / 1_000L).coerceAtLeast(0L)
        return "$label ${ageSeconds}s$accuracy"
    }

    fun weather(emoji: String, tempText: String, stale: Boolean, updatedAtMs: Long, nowEpochMs: Long): String {
        val age = updatedAtMs.takeIf { it > 0L }?.let { " · ${age((nowEpochMs - it) / 1_000L)}" } ?: ""
        return "$emoji $tempText ${if (stale) "CACHE" else "OK"}$age"
    }

    fun apps(appStates: List<LauncherDiagnostics.AppState>, ownPackage: String): String {
        val missing = appStates.filter {
            it.packageName != "--" && it.packageName != ownPackage && !it.launchable
        }.map { it.label.uppercase() }
        return if (missing.isEmpty()) "OK" else missing.joinToString(", ")
    }

    private fun nativeCanLights(state: NativeCanSnapshot): String? {
        val parts = mutableListOf<String>()
        if (state.leftTurn > 0) parts += "LEFT"
        if (state.rightTurn > 0) parts += "RIGHT"
        if (state.hazard > 0) parts += "WARN"
        return parts.takeIf { it.isNotEmpty() }?.joinToString("+")
    }

    private fun Int.asKnownOrNull(): Int? = takeIf { it != Int.MIN_VALUE }

    private const val AGE_MINUTE_SECONDS = 60L
    private const val DOOR_DRIVER = 1
    private const val DOOR_PASSENGER = 1 shl 1
    private const val DOOR_REAR_LEFT = 1 shl 2
    private const val DOOR_REAR_RIGHT = 1 shl 3
    private const val DOOR_TRUNK = 1 shl 4
    private const val DOOR_HOOD = 1 shl 5
    private const val LIGHT_MASK_LEFT = 1
    private const val LIGHT_MASK_RIGHT = 1 shl 1
    private const val LIGHT_MASK_HAZARD = 1 shl 2
}
