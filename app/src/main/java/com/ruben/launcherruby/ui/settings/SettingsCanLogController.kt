package com.ruben.launcherruby.ui.settings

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
import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.hardware.canbus.CanBusDiagnosticLogger
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.JancarCanBusClient
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsCanLogController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val requestStopWithPermission: () -> Unit,
    private val chooseFolder: () -> Unit
) {

    fun bind(tabBinding: TabGeneralHealthBinding) {
        tabBinding.btnStartCanLog.setOnClickListener {
            CanBusDiagnosticLogger.startSession(context)
            JancarCanBusClient.captureSnapshot()
            JancarCarServiceClient.captureSnapshot()
        }
        tabBinding.btnStopCanLog.setOnClickListener {
            requestStopWithPermission()
        }
        tabBinding.btnChooseCanLogFolder.setOnClickListener {
            chooseFolder()
        }
        tabBinding.btnDefaultCanLogFolder.setOnClickListener {
            CanBusDiagnosticLogger.useDefaultExportFolder(context)
            updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
        }
        tabBinding.btnExportDiagnostics.setOnClickListener {
            exportDiagnostics()
        }

        val autoStartEnabled = prefs.getBoolean("auto_start_can_log", true)
        tabBinding.switchAutoStartCanLog.isChecked = autoStartEnabled
        tabBinding.switchAutoStartCanLog.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("auto_start_can_log", isChecked).apply()
        }

        updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
    }

    fun updateCanLogState(
        tabBinding: TabGeneralHealthBinding,
        state: CanBusDiagnosticLogger.SessionState
    ) {
        tabBinding.rowCanLogValue.text = if (state.active) {
            "Registro CAN: ${state.fileName ?: "activo"}"
        } else {
            state.exportStatus ?: "Registro CAN: detenido"
        }
        tabBinding.btnStartCanLog.alpha = if (state.active) DISABLED_ALPHA else ENABLED_ALPHA
        tabBinding.btnStopCanLog.alpha = if (state.active) ENABLED_ALPHA else DISABLED_ALPHA
        tabBinding.btnStartCanLog.isEnabled = !state.active
        tabBinding.btnStopCanLog.isEnabled = state.active
        tabBinding.rowCanLogDestination.text =
            "Destino: ${CanBusDiagnosticLogger.exportDestinationLabel(context)}"
    }

    private fun exportDiagnostics() {
        lifecycleScope.launch {
            val content = buildDiagnosticSnapshot()
            val status = withContext(DispatcherProvider.io) {
                CanBusDiagnosticLogger.exportDiagnosticSnapshot(context, content)
            }
            AlertUtils.show(context, status)
        }
    }

    private fun buildDiagnosticSnapshot(): String {
        val health = LauncherEventBus.health.value
        val canLogState = CanBusDiagnosticLogger.state.value
        val nativeCan = JancarCanBusClient.state.value
        val jancarCar = JancarCarServiceClient.state.value
        val maps = MapDiagnostics.inspect(context)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("BLACKBIRD DIAGNOSTIC SNAPSHOT")
            appendLine("timestamp=$now")
            appendLine("profile=${profilePrefs.activeProfile}")
            appendLine()
            appendLine("[health]")
            appendLine("telemetry=${health.telemetryStatus}")
            appendLine("telemetryDetail=${health.telemetryDetail}")
            appendLine("lastTelemetryAgeMs=${ageMs(health.lastTelemetryAtMs)}")
            appendLine("thermalActive=${health.thermalActive}")
            appendLine("thermalTempC=${health.thermalTempC ?: "--"}")
            appendLine("gpsAgeMs=${ageMs(health.lastGpsFixAtMs)}")
            appendLine("gpsAccuracyM=${health.lastGpsAccuracyM ?: "--"}")
            appendLine("gpsProvider=${health.lastGpsProvider ?: "--"}")
            appendLine()
            appendLine("[maps]")
            appendLine("apiKeyPresent=${maps.apiKeyPresent}")
            appendLine("playServicesOk=${maps.playServicesOk}")
            appendLine("playServicesStatus=${maps.playServicesStatus}")
            appendLine("internetLikelyOk=${maps.internetLikelyOk}")
            appendLine("lastMapReadyAgeMs=${maps.lastMapReadyAgeMs ?: "--"}")
            appendLine("lastError=${maps.lastError ?: "--"}")
            appendLine()
            appendLine("[permissions]")
            appendLine("location=${permissionGranted(Manifest.permission.ACCESS_FINE_LOCATION)}")
            appendLine("audio=${permissionGranted(Manifest.permission.RECORD_AUDIO)}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appendLine("bluetoothConnect=${permissionGranted(Manifest.permission.BLUETOOTH_CONNECT)}")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appendLine("readMediaImages=${permissionGranted(Manifest.permission.READ_MEDIA_IMAGES)}")
            } else {
                appendLine("readExternalStorage=${permissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)}")
            }
            appendLine()
            appendLine("[apps]")
            appendAppStatus("torque", TORQUE_PACKAGE)
            appendAppStatus("profilePapa", prefs.getString(Prefs.Key.PKG_PAPA, context.packageName) ?: context.packageName)
            appendAppStatus("profileRuben", prefs.getString(Prefs.Key.PKG_RUBEN, context.packageName) ?: context.packageName)
            appendAppStatus("nav", profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV))
            appendAppStatus("phone", prefs.getString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE) ?: Prefs.Default.PKG_PHONE)
            appendAppStatus("search", prefs.getString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH) ?: Prefs.Default.PKG_SEARCH)
            profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, "").takeIf { it.isNotBlank() }?.let {
                appendAppStatus("music", it)
            } ?: appendLine("music=--")
            appendLine()
            appendLine("[profile_prefs]")
            appendLine("theme=${profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)}")
            appendLine("radioRealMode=${profilePrefs.getBoolean(Prefs.Key.RADIO_REAL_MODE, Prefs.Default.RADIO_REAL_MODE)}")
            appendLine("dashboard=${profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)}")
            appendLine("mapStyle=${profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)}")
            appendLine("musicProgress=${profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE)}")
            appendLine("waveMode=${profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)}")
            appendLine("dynamicAlbum=${profilePrefs.getBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, Prefs.Default.DYNAMIC_ALBUM_BACKGROUND)}")
            appendLine()
            appendLine("[can_log]")
            appendLine("active=${canLogState.active}")
            appendLine("file=${canLogState.fileName ?: "--"}")
            appendLine("exportStatus=${canLogState.exportStatus ?: "--"}")
            appendLine("destination=${CanBusDiagnosticLogger.exportDestinationLabel(context)}")
            appendLine()
            appendLine("[native_can]")
            appendLine("connected=${nativeCan.connected}")
            appendLine("lastEvent=${nativeCan.lastEvent}")
            appendLine("lastDashboardAgeMs=${ageMs(nativeCan.lastDashboardAtMs)}")
            appendLine("rpm=${nativeCan.rpm.asDiagnosticValue()}")
            appendLine("speed=${nativeCan.speed.asDiagnosticValue()}")
            appendLine("gear=${nativeCan.gear.asDiagnosticValue()}")
            appendLine("coolantTemp=${nativeCan.coolantTemp.asDiagnosticValue()}")
            appendLine("ambientTemp=${nativeCan.ambientTemp.asDiagnosticValue()}")
            appendLine()
            appendLine("[jancar_icar]")
            appendLine("connected=${jancarCar.connected}")
            appendLine("lastEvent=${jancarCar.lastEvent}")
            appendLine("lastSampleAgeMs=${ageMs(jancarCar.lastSampleAtMs)}")
            appendLine("rpm=${jancarCar.rpm.asDiagnosticValue()}")
            appendLine("speed=${jancarCar.speed.asDiagnosticValue()}")
            appendLine("steeringAngle=${jancarCar.steeringAngle.asDiagnosticValue()}")
            appendLine("doorMask=${jancarCar.doorMask.asDiagnosticValue()}")
            appendLine("lightMask=${jancarCar.lightMask.asDiagnosticValue()}")
            appendLine("headLightOn=${jancarCar.headLightOn ?: "--"}")
            appendLine("outsideTempRaw=${jancarCar.outsideTempRaw.asDiagnosticValue()}")
            appendLine("vin=${jancarCar.vin.ifBlank { "--" }}")
        }
    }

    private fun StringBuilder.appendAppStatus(label: String, packageName: String) {
        appendLine("$label=$packageName installed=${isPackageInstalled(packageName)} launchable=${JancarAppCatalog.isLaunchable(context, packageName)}")
    }

    private fun isPackageInstalled(packageName: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    private fun permissionGranted(permission: String): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun ageMs(timestampMs: Long): String =
        if (timestampMs > 0L) (android.os.SystemClock.elapsedRealtime() - timestampMs).coerceAtLeast(0L).toString() else "--"

    private fun Int.asDiagnosticValue(): String =
        takeIf { it != Int.MIN_VALUE }?.toString() ?: "--"

    companion object {
        private const val DISABLED_ALPHA = 0.45f
        private const val ENABLED_ALPHA = 1f
        private const val TORQUE_PACKAGE = "org.prowl.torque"
    }
}
