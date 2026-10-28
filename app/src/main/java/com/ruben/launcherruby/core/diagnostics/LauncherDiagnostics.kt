package com.ruben.launcherruby.core.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.music.policy.NotificationAccessPolicy
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfigReader
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LauncherDiagnostics {

    data class Snapshot(
        val profile: String,
        val appSummary: String,
        val systemSummary: String,
        val memorySummary: String,
        val storageSummary: String,
        val permissionsSummary: String,
        val alertSummary: String,
        val alertDetails: List<String>,
        val maps: MapDiagnostics.State,
        val torqueInstalled: Boolean,
        val torqueLaunchable: Boolean,
        val notificationListenerEnabled: Boolean,
        val permissionStates: List<Pair<String, Boolean>>,
        val appStates: List<AppState>,
        val health: LauncherEventBus.HealthState,
        val mcu: McuState,
        val mcuRawLog: String,
        val nativeCan: JancarCanBusClient.NativeCanState,
        val nativeCanCallbacks: JancarCanBusClient.CallbackDiagnostics,
        val canBoxConfig: JancarCanBoxConfig,
        val jancarCar: JancarCarServiceClient.CarServiceState,
        val jancarMedia: JancarMediaSourceClient.MediaSourceSnapshot,
        val jancarRadio: JancarRadioClient.RadioSnapshot,
        val jancarBluetooth: JancarBluetoothClient.BtSnapshot,
        val canLog: CanBusDiagnosticLogger.SessionState,
        val display: DisplayDiagnostics.DisplayInfo
    )

    data class AppState(
        val label: String,
        val packageName: String,
        val installed: Boolean,
        val launchable: Boolean
    )

    /**
     * Parte cara y que cambia poco durante una sesión de Health (versión, sistema,
     * almacenamiento, permisos, apps instaladas, Play Services). Se cachea con un TTL
     * corto para no machacar PackageManager/ContentResolver/StatFs en el main thread
     * cada vez que emite [LauncherEventBus.health].
     */
    private data class StaticSnapshot(
        val appSummary: String,
        val systemSummary: String,
        val storageSummary: String,
        val maps: MapDiagnostics.State,
        val torqueInstalled: Boolean,
        val torqueLaunchable: Boolean,
        val notificationListenerEnabled: Boolean,
        val permissions: List<Pair<String, Boolean>>,
        val apps: List<AppState>,
        val isLowRamDevice: Boolean,
        val display: DisplayDiagnostics.DisplayInfo,
        val canBoxConfig: JancarCanBoxConfig
    )

    private data class StaticCache(val snapshot: StaticSnapshot, val atMs: Long, val profile: String)
    @Volatile private var cachedStatic: StaticCache? = null

    /** Fuerza un re-escaneo completo en la próxima recolección (p. ej. al entrar en Health). */
    fun invalidateStaticCache() {
        cachedStatic = null
    }

    private fun staticSnapshot(
        context: Context,
        prefs: SharedPreferences,
        profilePrefs: ProfilePrefsManager,
        forceFresh: Boolean
    ): StaticSnapshot {
        val now = SystemClock.elapsedRealtime()
        val entry = cachedStatic
        val cached = entry?.snapshot
        val profile = profilePrefs.activeProfile
        if (!forceFresh && entry != null && entry.profile == profile && now - entry.atMs < STATIC_TTL_MS) {
            return entry.snapshot
        }
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val fresh = StaticSnapshot(
            appSummary = appSummary(appContext),
            systemSummary = systemSummary(),
            storageSummary = storageSummary(appContext),
            maps = MapDiagnostics.inspect(appContext),
            torqueInstalled = isPackageInstalled(appContext, TORQUE_PACKAGE),
            torqueLaunchable = JancarAppCatalog.isLaunchable(appContext, TORQUE_PACKAGE),
            notificationListenerEnabled = isNotificationListenerEnabled(appContext),
            permissions = permissionStates(appContext),
            apps = appStates(appContext, prefs, profilePrefs),
            isLowRamDevice = manager?.isLowRamDevice == true,
            display = DisplayDiagnostics.inspect(appContext),
            // El provider CAN OEM puede abrir SQLite en com.can.activity. Lo reservamos para
            // exportaciones forceFresh; Health vivo mantiene una marca ligera.
            canBoxConfig = if (forceFresh) {
                JancarCanBoxConfigReader.read(appContext)
            } else {
                cached?.canBoxConfig ?: JancarCanBoxConfig(
                    source = "not_collected",
                    error = "available_on_forceFresh_export"
                )
            }
        )
        cachedStatic = StaticCache(fresh, now, profile)
        return fresh
    }

    /**
     * @param forceFresh ignora la caché estática y re-escanea (usar en exportación,
     *   donde el snapshot debe reflejar el estado exacto al pulsar el botón).
     */
    fun collect(
        context: Context,
        prefs: SharedPreferences,
        profilePrefs: ProfilePrefsManager,
        health: LauncherEventBus.HealthState = LauncherEventBus.health.value,
        forceFresh: Boolean = false
    ): Snapshot {
        val appContext = context.applicationContext
        val static = staticSnapshot(context, prefs, profilePrefs, forceFresh)
        // Estado vivo: lecturas baratas en memoria, se recalculan en cada emisión.
        val nativeCan = JancarCanBusClient.state.value
        val nativeCanCallbacks = JancarCanBusClient.callbackDiagnostics()
        val jancarCar = JancarCarServiceClient.state.value
        val jancarMedia = JancarMediaSourceClient.snapshot.value
        val jancarRadio = JancarRadioClient.snapshot.value
        val jancarBluetooth = JancarBluetoothClient.snapshot.value
        val mcu = JancarMcuEventMonitor.state.value
        val canLog = CanBusDiagnosticLogger.state.value
        val alerts = buildAlerts(
            maps = static.maps,
            permissions = static.permissions,
            apps = static.apps,
            ownPackage = appContext.packageName,
            torqueInstalled = static.torqueInstalled,
            notificationListenerEnabled = static.notificationListenerEnabled,
            health = health,
            obdEnabled = profilePrefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED),
            telemetrySource = profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE)
        )

        return Snapshot(
            profile = profilePrefs.activeProfile,
            appSummary = static.appSummary,
            systemSummary = static.systemSummary,
            memorySummary = memorySummary(static.isLowRamDevice),
            storageSummary = static.storageSummary,
            permissionsSummary = permissionsSummary(static.permissions, static.notificationListenerEnabled),
            alertSummary = if (alerts.isEmpty()) "OK" else "${alerts.size} AVISO${if (alerts.size == 1) "" else "S"}",
            alertDetails = alerts,
            maps = static.maps,
            torqueInstalled = static.torqueInstalled,
            torqueLaunchable = static.torqueLaunchable,
            notificationListenerEnabled = static.notificationListenerEnabled,
            permissionStates = static.permissions,
            appStates = static.apps,
            health = health,
            mcu = mcu,
            // El raw log solo se necesita en exportacion. Evitamos joinToString
            // en cada refresco vivo de Health.
            mcuRawLog = if (forceFresh) JancarMcuEventMonitor.getRawLog() else "",
            nativeCan = nativeCan,
            nativeCanCallbacks = nativeCanCallbacks,
            canBoxConfig = static.canBoxConfig,
            jancarCar = jancarCar,
            jancarMedia = jancarMedia,
            jancarRadio = jancarRadio,
            jancarBluetooth = jancarBluetooth,
            canLog = canLog,
            display = static.display
        )
    }

    fun buildReport(snapshot: Snapshot, profilePrefs: ProfilePrefsManager): String = buildString {
        // timestamp y prefStates solo se necesitan en la exportación, no en las filas
        // vivas de Health: se generan aquí para no asignar en la ruta por emisión (M1).
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        appendLine("BLACKBIRD DIAGNOSTIC SNAPSHOT")
        appendLine("diagnosticBuildVersion=$DIAGNOSTIC_BUILD_VERSION")
        appendLine("timestamp=$timestamp")
        appendLine("profile=${snapshot.profile}")
        appendLine()
        appendLine("[app]")
        appendLine("summary=${snapshot.appSummary}")
        appendLine("package=com.ruben.launcherruby")
        appendLine()
        appendLine("[system]")
        appendLine("summary=${snapshot.systemSummary}")
        appendLine("memory=${snapshot.memorySummary}")
        val lastMemoryRelease = com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizer.lastResult
        if (lastMemoryRelease != null) {
            appendLine("memoryReleaseLastRun=status:${lastMemoryRelease.status} req:${lastMemoryRelease.requestedPackageCount} reclaimed:${lastMemoryRelease.reclaimedBytes / MB}MB mode:${lastMemoryRelease.mode} analyzed:${lastMemoryRelease.totalAnalyzedCount} candidates:${lastMemoryRelease.candidateCount} protected:${lastMemoryRelease.protectedCount}")
        }
        appendLine("storage=${snapshot.storageSummary}")
        appendLine()
        val d = snapshot.display
        appendLine("[display]")
        appendLine("build=${DisplayDiagnostics.buildTag()}")
        appendLine("framebuffer=${d.realWidth}x${d.realHeight} aspect=${d.aspect}")
        appendLine("density=${d.densityDpi}dpi (x${d.density})")
        appendLine("xdpi=${d.xdpi} ydpi=${d.ydpi} pixelesNoCuadrados=${d.pixelesNoCuadrados}")
        appendLine("albumArtTargetPx=${d.albumArtTargetPx} (carátula ~42% del ancho)")
        appendLine("fb0Modes=${d.fb0Modes ?: "--"}")
        appendLine("fb0VirtualSize=${d.fb0VirtualSize ?: "--"}")
        appendLine("drmModes=${d.drmModes ?: "--"}")
        appendLine()
        appendLine("[alerts]")
        appendLine("summary=${snapshot.alertSummary}")
        snapshot.alertDetails.ifEmpty { listOf("OK") }.forEach { appendLine("item=$it") }
        appendLine()
        appendLine("[health]")
        appendLine("telemetry=${snapshot.health.telemetryStatus}")
        appendLine("telemetryDetail=${snapshot.health.telemetryDetail}")
        appendLine("lastTelemetryAgeMs=${ageMs(snapshot.health.lastTelemetryAtMs)}")
        appendLine("thermalLevel=${snapshot.health.thermalLevel}")
        appendLine("thermalActive=${snapshot.health.thermalActive}")
        appendLine("thermalTempC=${snapshot.health.thermalTempC ?: "--"}")
        appendLine("decorativeFrameIntervalMs=${ThermalRenderBudget.intervalMs(snapshot.health.thermalLevel) ?: "off"}")
        appendLine("gpsAgeMs=${ageMs(snapshot.health.lastGpsFixAtMs)}")
        appendLine("gpsAccuracyM=${snapshot.health.lastGpsAccuracyM ?: "--"}")
        appendLine("gpsProvider=${snapshot.health.lastGpsProvider ?: "--"}")
        appendLine("gpsSpeedKmh=${snapshot.health.lastGpsSpeedKmh}")
        appendLine()
        appendLine("[mcu]")
        appendLine("accActive=${snapshot.mcu.accActive}")
        appendLine("reverseActive=${snapshot.mcu.reverseActive}")
        appendLine("brakeActive=${snapshot.mcu.brakeActive}")
        appendLine("zlinkPowerOn=${snapshot.mcu.zlinkPowerOn}")
        appendLine("lastKeyEventType=${snapshot.mcu.lastKeyEventType}")
        appendLine("lastKeyEventCode=${snapshot.mcu.lastKeyEventCode}")
        appendLine("lastQuickBootAction=${snapshot.mcu.lastQuickBootAction.ifBlank { "--" }}")
        appendLine("rawLog=${snapshot.mcuRawLog.ifBlank { "--" }.replace("\n", " | ")}")
        appendLine()
        appendLine("[maps]")
        appendLine("apiKeyPresent=${snapshot.maps.environment?.apiKeyPresent}")
        appendLine("playServicesOk=${snapshot.maps.environment?.playServicesOk}")
        appendLine("playServicesStatus=${snapshot.maps.playServicesStatus}")
        appendLine("internetLikelyOk=${snapshot.maps.environment?.internetLikelyOk}")
        appendLine("lastMapReadyAgeMs=${snapshot.maps.lastMapReadyAgeMs ?: "--"}")
        appendLine("lastError=${snapshot.maps.lastError ?: "--"}")
        appendLine("lastErrorFatal=${snapshot.maps.lastErrorFatal}")
        appendLine()
        appendLine("[startup_timeline]")
        PerfProbe.startupTimelineLines().forEach(::appendLine)
        appendLine()
        appendLine("[startup_stage_marks]")
        PerfProbe.startupStageMarkLines().forEach(::appendLine)
        appendLine()
        appendLine("[startup_frame_summary]")
        PerfProbe.startupFrameSummaryLines().forEach(::appendLine)
        appendLine()
        appendLine("[startup_map_trace]")
        PerfProbe.startupMapTraceLines().forEach(::appendLine)
        appendLine()
        appendLine("[permissions]")
        snapshot.permissionStates.forEach { (label, granted) -> appendLine("$label=$granted") }
        appendLine("notificationListener=${snapshot.notificationListenerEnabled}")
        appendLine()
        appendLine("[apps]")
        snapshot.appStates.forEach { app ->
            appendLine("${app.label}=${app.packageName} installed=${app.installed} launchable=${app.launchable}")
        }
        appendLine("torque=$TORQUE_PACKAGE installed=${snapshot.torqueInstalled} launchable=${snapshot.torqueLaunchable}")
        appendLine()
        appendLine("[profile_prefs]")
        prefStates(profilePrefs).forEach { (label, value) -> appendLine("$label=$value") }
        appendLine()
        appendLine("[can_log]")
        appendLine("active=${snapshot.canLog.active}")
        appendLine("file=${snapshot.canLog.fileName ?: "--"}")
        appendLine("exportStatus=${snapshot.canLog.exportStatus ?: "--"}")
        appendLine()
        appendLine("[jancar_media]")
        snapshot.jancarMedia.toDiagnosticLines().forEach { appendLine(it) }
        appendLine()
        appendLine("[jancar_radio]")
        snapshot.jancarRadio.toDiagnosticLines().forEach { appendLine(it) }
        appendLine()
        appendLine("[jancar_bluetooth]")
        snapshot.jancarBluetooth.toDiagnosticLines().forEach { appendLine(it) }
        appendLine()
        // [performance_log]: estado de PerfProbe para que un test sin archivo deje explicación
        // (PROPUESTA_CODEX §2). PerfProbe es singleton; se lee directo como DisplayDiagnostics.
        val perf = PerfProbe.status()
        appendLine("[performance_log]")
        appendLine("enabled=${perf.enabled}")
        appendLine("active=${perf.active}")
        appendLine("lastSession=${perf.lastSessionId ?: "--"}")
        appendLine("lastExport=${perf.lastExportStatus ?: "--"}")
        appendLine()
        // [frame_metrics_log]: estado del FrameMetricsLogger (FPS por apartado, excluyente con CAN).
        val fps = FrameMetricsLogger.status()
        appendLine("[frame_metrics_log]")
        appendLine("enabled=${fps.enabled}")
        appendLine("active=${fps.active}")
        appendLine("section=${fps.section}")
        appendLine("lastSession=${fps.lastSessionId ?: "--"}")
        appendLine("lastExport=${fps.lastExportStatus ?: "--"}")
        appendLine()
        appendLine("[native_can]")
        appendLine("connected=${snapshot.nativeCan.connected}")
        appendLine("lastEvent=${snapshot.nativeCan.lastEvent}")
        appendLine("lastDashboardAgeMs=${ageMs(snapshot.nativeCan.lastDashboardAtMs)}")
        appendLine("instFuelSample=${snapshot.nativeCan.instantFuelSample}")
        appendLine("fuelDeliveryAgeMs=${ageMs(snapshot.nativeCan.lastFuelSampleAtMs)}")
        appendLine(com.ruben.launcherruby.hardware.canbus.diagnostics.fuelContractLog(snapshot.nativeCan.fuelUnit))
        appendLine(com.ruben.launcherruby.hardware.canbus.diagnostics.fuelContinuityLog(snapshot.nativeCan, android.os.SystemClock.elapsedRealtime()))
        appendLine("lastLightAgeMs=${ageMs(snapshot.nativeCan.lastLightAtMs)}")
        appendLine("lastCabinAgeMs=${ageMs(snapshot.nativeCan.lastCabinAtMs)}")
        appendLine("rpm=${snapshot.nativeCan.rpm.asDiagnosticValue()}")
        appendLine("speed=${snapshot.nativeCan.speed.asDiagnosticValue()}")
        appendLine("coolantTemp=${snapshot.nativeCan.coolantTemp.asDiagnosticValue()}")
        appendLine("ambientTemp=${snapshot.nativeCan.ambientTemp.asDiagnosticValue()}")
        appendLine("cabinOpen=${snapshot.nativeCan.cabin.openParts()}")
        appendLine("cabinDoorMask=${snapshot.nativeCan.cabin.simpleDoorMask().asDiagnosticValue()}")
        appendLine("cabinBonnet=${snapshot.nativeCan.cabin.bonnet.asDiagnosticValue()}")
        appendLine("cabinFrontLeftDoor=${snapshot.nativeCan.cabin.frontLeftDoor.asDiagnosticValue()}")
        appendLine("cabinFrontRightDoor=${snapshot.nativeCan.cabin.frontRightDoor.asDiagnosticValue()}")
        appendLine("cabinRearLeftDoor=${snapshot.nativeCan.cabin.rearLeftDoor.asDiagnosticValue()}")
        appendLine("cabinRearRightDoor=${snapshot.nativeCan.cabin.rearRightDoor.asDiagnosticValue()}")
        appendLine("cabinTrunk=${snapshot.nativeCan.cabin.trunk.asDiagnosticValue()}")
        appendLine("cabinElectricTrunk=${snapshot.nativeCan.cabin.electricTrunk.asDiagnosticValue()}")
        appendLine("cabinSunroof=${snapshot.nativeCan.cabin.sunroof.asDiagnosticValue()}")
        appendLine()
        appendLine("[native_can_callbacks]")
        snapshot.nativeCanCallbacks.toDiagnosticLines().forEach { appendLine(it) }
        appendLine()
        appendLine("[canbox_config]")
        snapshot.canBoxConfig.toDiagnosticLines().forEach { appendLine(it) }
        appendLine()
        appendLine("[jancar_icar]")
        appendLine("connected=${snapshot.jancarCar.connected}")
        appendLine("lastEvent=${snapshot.jancarCar.lastEvent}")
        appendLine("lastSampleAgeMs=${ageMs(snapshot.jancarCar.lastSampleAtMs)}")
        appendLine("rpm=${snapshot.jancarCar.rpm.asDiagnosticValue()}")
        appendLine("speed=${snapshot.jancarCar.speed.asDiagnosticValue()}")
        appendLine("steeringAngle=${snapshot.jancarCar.steeringAngle.asDiagnosticValue()}")
        appendLine("doorMask=${snapshot.jancarCar.doorMask.asDiagnosticValue()}")
        appendLine("lightMask=${snapshot.jancarCar.lightMask.asDiagnosticValue()}")
        appendLine("headLightOn=${snapshot.jancarCar.headLightOn ?: "--"}")
        appendLine("outsideTempRaw=${snapshot.jancarCar.outsideTempRaw.asDiagnosticValue()}")
        appendLine("carId=${snapshot.jancarCar.carId.asDiagnosticValue()}")
        appendLine("carModelConfig=${snapshot.jancarCar.carModelConfig.asDiagnosticValue()}")
        appendLine("powerStatus=${snapshot.jancarCar.powerStatus.asDiagnosticValue()}")
        appendLine("accOn=${snapshot.jancarCar.accOn ?: "--"}")
        appendLine("fastReverse=${snapshot.jancarCar.fastReverse ?: "--"}")
        appendLine("ccdStatus=${snapshot.jancarCar.ccdStatus.asDiagnosticValue()}")
        appendLine("handbrakeStatus=${snapshot.jancarCar.handbrakeStatus.asDiagnosticValue()}")
        appendLine("maintenanceDays=${snapshot.jancarCar.maintenanceDays.asDiagnosticValue()}")
        appendLine("maintenanceMileage=${snapshot.jancarCar.maintenanceMileage.asDiagnosticValue()}")
        appendLine("protocolMcuVersion=${snapshot.jancarCar.protocolMcuVersion.ifBlank { "--" }}")
        appendLine("protocolCanVersion=${snapshot.jancarCar.protocolCanVersion.ifBlank { "--" }}")
        appendLine("hardwareVersion=${snapshot.jancarCar.hardwareVersion.ifBlank { "--" }}")
        appendLine("clusterVersion=${snapshot.jancarCar.clusterVersion.ifBlank { "--" }}")
        appendLine("vinPresent=${snapshot.jancarCar.vin.isNotBlank()}")
    }

    private fun appSummary(context: Context): String =
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            "${info.versionName ?: "1.0"} ($versionCode)"
        }.getOrDefault("desconocida")

    private fun systemSummary(): String {
        val device = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { Build.DEVICE }
        return "API ${Build.VERSION.SDK_INT} · $device"
    }

    private fun memorySummary(isLowRam: Boolean): String {
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / MB
        val maxMb = runtime.maxMemory() / MB
        return "${usedMb}/${maxMb} MB${if (isLowRam) " · LOW RAM" else ""}"
    }

    private fun storageSummary(context: Context): String =
        runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            val availableMb = stat.availableBytes / MB
            val totalMb = stat.totalBytes / MB
            "${formatStorage(availableMb)}/${formatStorage(totalMb)} libres"
        }.getOrDefault("--")

    private fun formatStorage(valueMb: Long): String =
        if (valueMb >= 1024L) {
            "${valueMb / 1024L}GB"
        } else {
            "${valueMb}MB"
        }

    private fun permissionStates(context: Context): List<Pair<String, Boolean>> = buildList {
        add("location" to hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION))
        add("audio" to hasPermission(context, Manifest.permission.RECORD_AUDIO))
        add("network" to hasPermission(context, Manifest.permission.ACCESS_NETWORK_STATE))
        add("images" to hasPermission(context, imagePermission()))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add("bluetoothConnect" to hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT))
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add("writeStorage" to hasPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    private fun imagePermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun permissionsSummary(
        permissions: List<Pair<String, Boolean>>,
        notificationListenerEnabled: Boolean
    ): String {
        val granted = permissions.count { it.second } + if (notificationListenerEnabled) 1 else 0
        val total = permissions.size + 1
        return "$granted/$total OK"
    }

    private fun appStates(
        context: Context,
        prefs: SharedPreferences,
        profilePrefs: ProfilePrefsManager
    ): List<AppState> = listOf(
        appState(context, "profilePapa", prefs.getString(Prefs.Key.PKG_PAPA, context.packageName) ?: context.packageName),
        appState(context, "profileRuben", prefs.getString(Prefs.Key.PKG_RUBEN, context.packageName) ?: context.packageName),
        appState(context, "nav", profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)),
        appState(context, "phone", prefs.getString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE) ?: Prefs.Default.PKG_PHONE),
        appState(context, "search", prefs.getString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH) ?: Prefs.Default.PKG_SEARCH),
        appState(context, "music", profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, ""))
    )

    private fun appState(context: Context, label: String, packageName: String): AppState {
        val installed = packageName.isNotBlank() && isPackageInstalled(context, packageName)
        val launchable = packageName.isNotBlank() && JancarAppCatalog.isLaunchable(context, packageName)
        return AppState(label, packageName.ifBlank { "--" }, installed, launchable)
    }

    private fun prefStates(profilePrefs: ProfilePrefsManager): List<Pair<String, String>> = listOf(
        "theme" to profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME),
        "dashboard" to profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO),
        "motion" to profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE),
        "mapStyle" to profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE),
        "mapFusion" to profilePrefs.getBoolean(Prefs.Key.MAP_FUSION_ON, Prefs.Default.MAP_FUSION_ON).toString(),
        "telemetrySource" to profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE),
        "obdEnabled" to profilePrefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED).toString(),
        "radioRealMode" to profilePrefs.getBoolean(Prefs.Key.RADIO_REAL_MODE, Prefs.Default.RADIO_REAL_MODE).toString(),
        "musicProgress" to profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE),
        "waveMode" to profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE),
        "animatedBgMode" to profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE).toString(),
        "musicCanvas" to profilePrefs.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND).toString(),
        "musicCanvasIntensity" to profilePrefs.getString(Prefs.Key.MUSIC_CANVAS_INTENSITY, Prefs.Default.MUSIC_CANVAS_INTENSITY)
    )

    internal fun buildAlerts(
        maps: MapDiagnostics.State,
        permissions: List<Pair<String, Boolean>>,
        apps: List<AppState>,
        ownPackage: String,
        torqueInstalled: Boolean,
        notificationListenerEnabled: Boolean,
        health: LauncherEventBus.HealthState,
        obdEnabled: Boolean,
        telemetrySource: String
    ): List<String> = buildList {
        if (maps.isApiKeyMissing) add("Maps sin API key")
        if (maps.isPlayServicesUnavailable) add("Play Services: ${maps.playServicesStatus}")
        if (maps.isNetworkReportedUnavailable) add("Sin red")
        maps.lastError?.let { add("Maps error: $it") }
        permissions.filterNot { it.second }.forEach { (label, _) -> add("Permiso pendiente: $label") }
        if (!notificationListenerEnabled) add("Notification Listener OFF")
        if (obdEnabled && telemetrySource == CarTelemetryManager.SOURCE_TORQUE && !torqueInstalled) add("Torque Pro no instalado")
        // Solo apps configuradas hacia un paquete externo real: ignoramos las sin
        // configurar ("--") y las que apuntan al propio launcher (default de perfil),
        // que no son un fallo sino ausencia de configuración.
        apps.filter { it.packageName != "--" && it.packageName != ownPackage && !it.launchable }
            .forEach { add("App no lanzable: ${it.label}") }
        if (health.lastGpsFixAtMs <= 0L) add("GPS sin fix en esta sesion")
        if (health.telemetryStatus == LauncherEventBus.TelemetryStatus.TIMEOUT) add("Telemetria timeout")
    }.take(MAX_ALERTS)

    private fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun isPackageInstalled(context: Context, packageName: String): Boolean =
        packageName.isNotBlank() && runCatching { context.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    private fun isNotificationListenerEnabled(context: Context): Boolean =
        runCatching {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            NotificationAccessPolicy.isComponentEnabled(
                enabledListeners = enabled,
                packageName = context.packageName,
                listenerClass = NotificationReceiver::class.java.name
            )
        }.getOrDefault(false)

    private fun ageMs(timestampMs: Long): String =
        if (timestampMs > 0L) {
            (SystemClock.elapsedRealtime() - timestampMs).coerceAtLeast(0L).toString()
        } else {
            "--"
        }

    private fun Int.asDiagnosticValue(): String =
        takeIf { it != Int.MIN_VALUE }?.toString() ?: "--"

    private const val TORQUE_PACKAGE = "org.prowl.torque"
    private const val MAX_ALERTS = 8
    private const val MB = 1024L * 1024L
    private const val STATIC_TTL_MS = 4000L
    private const val DIAGNOSTIC_BUILD_VERSION = "2026-06-24-fase1.7-ibluetooth-passive"
}
