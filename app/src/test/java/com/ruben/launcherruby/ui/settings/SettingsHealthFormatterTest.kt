package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.diagnostics.performance.StartupHealthStatus
import com.ruben.launcherruby.core.diagnostics.performance.StartupHealthSummary
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.utils.McuState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SettingsHealthFormatterTest {

    @Test
    fun startupPreservesHealthySlowAndIncompleteMilestoneLabels() {
        assertEquals(
            "CORRECTO · Pantalla 1234 ms · Mapa 2.3 s",
            SettingsHealthFormatter.startup(
                startup(StartupHealthStatus.HEALTHY, firstFrameMs = 1234.9, mapMs = 2345.0),
                Locale.US
            )
        )
        assertEquals(
            "LENTO · Pantalla 10 ms · Mapa 1.0 s",
            SettingsHealthFormatter.startup(
                startup(StartupHealthStatus.SLOW, firstFrameMs = 10.0, mapMs = 1000.0),
                Locale.US
            )
        )
        mapOf(
            StartupMilestone.FIRST_FRAME_PRESENTED to "pantalla",
            StartupMilestone.HOME_ESSENTIALS_READY to "funciones",
            StartupMilestone.MAP_INITIALIZED to "mapa",
            StartupMilestone.PROCESS_STARTED to "datos"
        ).forEach { (milestone, label) ->
            assertEquals(
                "INCOMPLETO · Falta $label",
                SettingsHealthFormatter.startup(
                    startup(StartupHealthStatus.INCOMPLETE, missing = listOf(milestone)),
                    Locale.US
                )
            )
        }
    }

    @Test
    fun telemetryLabelsPreserveEveryStatus() {
        assertEquals("TORQUE OK", SettingsHealthFormatter.telemetryLabel(LauncherEventBus.TelemetryStatus.TORQUE))
        assertEquals("HYBRID OK", SettingsHealthFormatter.telemetryLabel(LauncherEventBus.TelemetryStatus.HYBRID))
        assertEquals("CANBUS OK", SettingsHealthFormatter.telemetryLabel(LauncherEventBus.TelemetryStatus.CANBUS))
        assertEquals("SIN DATOS", SettingsHealthFormatter.telemetryLabel(LauncherEventBus.TelemetryStatus.TIMEOUT))
        assertEquals("--", SettingsHealthFormatter.telemetryLabel(LauncherEventBus.TelemetryStatus.UNKNOWN))
    }

    @Test
    fun elapsedAgeUsesSecondsThenMinutesAndClampsNegativeValues() {
        assertEquals("59s", SettingsHealthFormatter.age(59))
        assertEquals("1m", SettingsHealthFormatter.age(60))
        assertEquals("0s", SettingsHealthFormatter.age(-4))
    }

    @Test
    fun telemetryAgeSkipsUnknownAndMissingAppLabels() {
        assertEquals("CANBUS OK · 5s", SettingsHealthFormatter.withTelemetryAge("CANBUS OK", 5_000, 10_000))
        assertEquals("--", SettingsHealthFormatter.withTelemetryAge("--", 5_000, 10_000))
        assertEquals("NO INSTALADO", SettingsHealthFormatter.withTelemetryAge("NO INSTALADO", 5_000, 10_000))
        assertEquals("CANBUS OK", SettingsHealthFormatter.withTelemetryAge("CANBUS OK", 0, 10_000))
        assertEquals("CANBUS OK · 0s", SettingsHealthFormatter.withTelemetryAge("CANBUS OK", 12_000, 10_000))
        assertEquals(" · 1m", SettingsHealthFormatter.sourceAge(1_000, 61_000))
        assertEquals("", SettingsHealthFormatter.sourceAge(0, 61_000))
    }

    @Test
    fun thermalPreservesEveryLevelAndTemperatureFallback() {
        assertEquals("ACTIVO 91°", SettingsHealthFormatter.thermal(ThermalLevel.HOT, 91))
        assertEquals("ACTIVO --°", SettingsHealthFormatter.thermal(ThermalLevel.HOT, null))
        assertEquals("CALIENTE 72° · 20 FPS", SettingsHealthFormatter.thermal(ThermalLevel.WARM, 72))
        assertEquals("CALIENTE --° · 20 FPS", SettingsHealthFormatter.thermal(ThermalLevel.WARM, null))
        assertEquals("OK 37°", SettingsHealthFormatter.thermal(ThermalLevel.NORMAL, 37))
        assertEquals("OK", SettingsHealthFormatter.thermal(ThermalLevel.NORMAL, null))
    }

    @Test
    fun nativeCanPreservesSamplesConnectedAndDisconnectedStates() {
        assertEquals(
            "OK RPM 2500 · 80km/h · 26° · LEFT+WARN · 5s",
            SettingsHealthFormatter.nativeCan(
                JancarCanBusClient.NativeCanState(
                    rpm = 2500,
                    speed = 80,
                    ambientTemp = 26,
                    leftTurn = 1,
                    hazard = 1,
                    lastDashboardAtMs = 5_000
                ),
                10_000
            )
        )
        assertEquals(
            "CONECTADO READY",
            SettingsHealthFormatter.nativeCan(JancarCanBusClient.NativeCanState(connected = true, lastEvent = "ready"), 10_000)
        )
        assertEquals(
            "OFF IDLE",
            SettingsHealthFormatter.nativeCan(JancarCanBusClient.NativeCanState(lastEvent = "idle"), 10_000)
        )
    }

    @Test
    fun mcuIncludesAllFlagsAndKnownOrMissingKey() {
        assertEquals(
            "ACC OFF · REV ON · BRK ON · ZL ON · K42/1",
            SettingsHealthFormatter.mcu(
                McuState(accActive = false, reverseActive = true, brakeActive = true, zlinkPowerOn = true, lastKeyEventCode = 42, lastKeyEventType = 1)
            )
        )
        assertEquals("ACC ON · REV OFF · BRK OFF · ZL OFF · K--", SettingsHealthFormatter.mcu(McuState()))
    }

    @Test
    fun vehicleSourcesCombinesKnownValuesAndPreservesFallbacks() {
        assertEquals(
            "CAN 80km/h · ICar 81km/h · RPM 2500",
            SettingsHealthFormatter.vehicleSources(
                JancarCanBusClient.NativeCanState(speed = 80, rpm = 2500),
                JancarCarServiceClient.CarServiceState(speed = 81, rpm = 2400)
            )
        )
        assertEquals(
            "CONECTADO SIN MUESTRAS",
            SettingsHealthFormatter.vehicleSources(
                JancarCanBusClient.NativeCanState(connected = true),
                JancarCarServiceClient.CarServiceState()
            )
        )
        assertEquals(
            "SIN DATOS",
            SettingsHealthFormatter.vehicleSources(JancarCanBusClient.NativeCanState(), JancarCarServiceClient.CarServiceState())
        )
    }

    @Test
    fun icarPreservesSamplesConnectedAndDisconnectedStates() {
        assertEquals(
            "OK RPM 2500 · 80km/h · DRV+TRUNK · LEFT+WARN · 5s",
            SettingsHealthFormatter.icar(
                JancarCarServiceClient.CarServiceState(
                    rpm = 2500,
                    speed = 80,
                    doorMask = 1 or (1 shl 4),
                    lightMask = 1 or (1 shl 2),
                    lastSampleAtMs = 5_000
                ),
                10_000
            )
        )
        assertEquals(
            "CONECTADO READY",
            SettingsHealthFormatter.icar(JancarCarServiceClient.CarServiceState(connected = true, lastEvent = "ready"), 10_000)
        )
        assertEquals(
            "OFF IDLE",
            SettingsHealthFormatter.icar(JancarCarServiceClient.CarServiceState(lastEvent = "idle"), 10_000)
        )
    }

    @Test
    fun masksPreserveKnownUnknownAndFallbackLabels() {
        assertEquals("DOORS OK", SettingsHealthFormatter.doorMask(0))
        assertEquals("DRV+TRUNK", SettingsHealthFormatter.doorMask(1 or (1 shl 4)))
        assertEquals(null, SettingsHealthFormatter.doorMask(Int.MIN_VALUE))
        assertEquals("LIGHT 64", SettingsHealthFormatter.lightMask(64))
        assertEquals("LEFT+RIGHT+WARN", SettingsHealthFormatter.lightMask(1 or (1 shl 1) or (1 shl 2)))
        assertEquals(null, SettingsHealthFormatter.lightMask(0))
        assertEquals(null, SettingsHealthFormatter.lightMask(Int.MIN_VALUE))
    }

    @Test
    fun gpsWeatherAndAppsPreserveCompactStatusLabels() {
        assertEquals("NET 5s 12m", SettingsHealthFormatter.gpsFix("network", 12.9f, 5_000, 10_000))
        assertEquals("GPS 0s", SettingsHealthFormatter.gpsFix(null, null, 12_000, 10_000))
        assertEquals("☀ 23° OK · 5s", SettingsHealthFormatter.weather("☀", "23°", false, 5_000, 10_000))
        assertEquals("🌧 12° CACHE", SettingsHealthFormatter.weather("🌧", "12°", true, 0, 10_000))
        assertEquals(
            "MUSIC, MAPS",
            SettingsHealthFormatter.apps(
                listOf(
                    LauncherDiagnostics.AppState("Music", "music", installed = true, launchable = false),
                    LauncherDiagnostics.AppState("Maps", "maps", installed = true, launchable = false),
                    LauncherDiagnostics.AppState("Launcher", "own", installed = true, launchable = false),
                    LauncherDiagnostics.AppState("Missing", "--", installed = false, launchable = false),
                    LauncherDiagnostics.AppState("Ready", "ready", installed = true, launchable = true)
                ),
                ownPackage = "own"
            )
        )
        assertEquals(
            "OK",
            SettingsHealthFormatter.apps(
                listOf(LauncherDiagnostics.AppState("Ready", "ready", installed = true, launchable = true)),
                ownPackage = "own"
            )
        )
    }

    private fun startup(
        status: StartupHealthStatus,
        firstFrameMs: Double? = null,
        mapMs: Double? = null,
        missing: List<StartupMilestone> = emptyList()
    ) = StartupHealthSummary(
        status = status,
        firstFrameMs = firstFrameMs,
        essentialsMs = null,
        mapMs = mapMs,
        missingMilestones = missing
    )
}
