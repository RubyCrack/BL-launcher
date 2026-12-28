package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.TextUtils
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.databinding.TabAdvancedStatusBinding
import com.ruben.launcherruby.databinding.TabAdvancedTelemetryBinding
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.weather.WeatherManager
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState
import java.util.Locale

class SettingsHealthStatusController internal constructor(
    private val activity: AppCompatActivity,
    prefs: SharedPreferences,
    profilePrefs: ProfilePrefsManager,
    private val actionsController: SettingsHealthActionsController,
    private val collectDiagnostics: (LauncherEventBus.HealthState) -> LauncherDiagnostics.Snapshot = { health ->
        LauncherDiagnostics.collect(activity, prefs, profilePrefs, health)
    }
) {
    suspend fun renderStatus(binding: TabAdvancedStatusBinding, health: LauncherEventBus.HealthState) {
        val diagnostics = withContext(DispatcherProvider.telemetry) {
            collectDiagnostics(health)
        }
        binding.rowProfileValue.setTextIfChanged(diagnostics.profile)
        binding.rowAppValue.setTextIfChanged(diagnostics.appSummary)
        binding.rowStartupValue.setTextIfChanged(SettingsHealthFormatter.startup(PerfProbe.startupHealthSummary(), Locale.getDefault()))
        binding.rowSystemValue.setTextIfChanged(diagnostics.systemSummary)
        binding.rowStorageValue.setTextIfChanged(diagnostics.storageSummary)
        binding.rowPermissionsValue.setTextIfChanged(diagnostics.permissionsSummary)
        binding.rowAlertsValue.setTextIfChanged(diagnostics.alertSummary)
        actionsController.bindAlerts(binding.btnShowDiagnosticAlerts, diagnostics)
    }

    fun bindTelemetry(binding: TabAdvancedTelemetryBinding) {
        actionsController.bindTelemetrySource(binding)
        actionsController.bindObd(binding.btnOpenObd)
    }

    fun renderTelemetry(binding: TabAdvancedTelemetryBinding) {
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val nativeCan = JancarCanBusClient.state.value.toHealthSnapshot()
        val icar = JancarCarServiceClient.state.value.toHealthSnapshot()
        binding.rowMcuValue.setTextIfChanged(SettingsHealthFormatter.mcu(JancarMcuEventMonitor.state.value))
        binding.rowVehicleSourcesValue.setTextIfChanged(SettingsHealthFormatter.vehicleSources(nativeCan, icar))
        binding.rowAutoAiCanValue.setTextIfChanged(SettingsHealthFormatter.nativeCan(nativeCan, nowElapsedMs))
        binding.rowJancarIcarValue.setTextIfChanged(SettingsHealthFormatter.icar(icar, nowElapsedMs))
    }

    fun bindDiagnostics(binding: TabAdvancedDiagnosticsBinding) {
        actionsController.bindMap(binding.btnTestMap)
        actionsController.bindRadioMode(binding)
    }

    private data class DiagnosticsRenderPayload(
        val diagnostics: LauncherDiagnostics.Snapshot,
        val gps: String,
        val weather: String,
        val bluetooth: String
    )

    suspend fun renderDiagnostics(binding: TabAdvancedDiagnosticsBinding, health: LauncherEventBus.HealthState) {
        val payload = withContext(DispatcherProvider.telemetry) {
            DiagnosticsRenderPayload(
                diagnostics = collectDiagnostics(health),
                gps = resolveGpsState(health, SystemClock.elapsedRealtime()),
                weather = resolveWeatherState(System.currentTimeMillis()),
                bluetooth = resolveBluetoothState()
            )
        }
        val nowElapsedMs = SystemClock.elapsedRealtime()
        binding.rowTelemetryValue.setTextIfChanged(SettingsHealthFormatter.withTelemetryAge(
            health.telemetryDetail.takeIf { it != "--" }
                ?: SettingsHealthFormatter.telemetryLabel(health.telemetryStatus),
            health.lastTelemetryAtMs,
            nowElapsedMs
        ))
        binding.rowMapsValue.setTextIfChanged(MapDiagnostics.compactStatus(payload.diagnostics.maps))
        binding.rowThermalValue.setTextIfChanged(SettingsHealthFormatter.thermal(health.thermalLevel, health.thermalTempC))
        binding.rowGpsValue.setTextIfChanged(payload.gps)
        binding.rowWeatherValue.setTextIfChanged(payload.weather)
        binding.rowBluetoothValue.setTextIfChanged(payload.bluetooth)
        binding.rowAppsValue.setTextIfChanged(SettingsHealthFormatter.apps(payload.diagnostics.appStates, activity.packageName))
    }

    private fun TextView.setTextIfChanged(value: CharSequence) {
        if (!TextUtils.equals(text, value)) text = value
    }

    private fun JancarCanBusClient.NativeCanState.toHealthSnapshot() =
        SettingsHealthFormatter.NativeCanSnapshot(
            connected = connected,
            rpm = rpm,
            speed = speed,
            ambientTemp = ambientTemp,
            leftTurn = leftTurn,
            rightTurn = rightTurn,
            hazard = hazard,
            lastDashboardAtMs = lastDashboardAtMs,
            lastLightAtMs = lastLightAtMs,
            lastEvent = lastEvent
        )

    private fun JancarCarServiceClient.CarServiceState.toHealthSnapshot() =
        SettingsHealthFormatter.IcarSnapshot(
            connected = connected,
            rpm = rpm,
            speed = speed,
            doorMask = doorMask,
            lightMask = lightMask,
            lastSampleAtMs = lastSampleAtMs,
            lastEvent = lastEvent
        )

    private fun resolveGpsState(health: LauncherEventBus.HealthState, nowElapsedMs: Long): String {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return "SIN PERMISO"
        }

        if (health.lastGpsFixAtMs > 0L) {
            return SettingsHealthFormatter.gpsFix(
                health.lastGpsProvider,
                health.lastGpsAccuracyM,
                health.lastGpsFixAtMs,
                nowElapsedMs
            )
        }

        val locationManager = activity.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
            ?: return "OFF"
        val gps = runCatching {
            locationManager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        val net = runCatching {
            locationManager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        return when {
            gps -> "GPS OK"
            net -> "NETWORK"
            else -> "OFF"
        }
    }

    private fun resolveWeatherState(nowEpochMs: Long): String {
        val snapshot = WeatherManager.cachedSnapshot(activity)
        if (!snapshot.available) return "--"
        return SettingsHealthFormatter.weather(
            snapshot.emoji,
            snapshot.tempText,
            snapshot.stale,
            snapshot.updatedAtMs,
            nowEpochMs
        )
    }

    private fun resolveBluetoothState(): String {
        return activity.getString(when (BluetoothConnectionResolver.sample(activity.applicationContext)) {
            BluetoothConnectionState.OFF -> R.string.settings_bluetooth_off
            BluetoothConnectionState.AVAILABLE -> R.string.settings_bluetooth_available
            BluetoothConnectionState.CONNECTED -> R.string.settings_bluetooth_connected
            BluetoothConnectionState.UNKNOWN -> R.string.settings_bluetooth_unknown
        })
    }

    private fun renderResources(
        binding: TabAdvancedDiagnosticsBinding,
        snapshot: SettingsResourceSnapshot
    ) {
        val text = SettingsResourceFormatter.format(snapshot, Locale.getDefault())
        binding.rowSystemMemoryValue.setTextIfChanged(text.systemRam)
        binding.rowLauncherMemoryValue.setTextIfChanged(text.launcherMemory)
        binding.rowLauncherCpuValue.setTextIfChanged(text.launcherCpu)
        binding.rowExternalAppsValue.setTextIfChanged(text.externalApps)
        binding.rowRenderLoadValue.setTextIfChanged(text.renderLoad)
    }

    private val resourceSampler by lazy { SettingsResourceSampler(activity) }

    private fun resourceSnapshots() = flow {
        val monitorSession = PerfProbe.startSettingsResourceMonitoring(displayRefreshRate())
        try {
            while (currentCoroutineContext().isActive) {
                val snapshot = resourceSampler.sample(PerfProbe.settingsResourceFrameStats())
                emit(snapshot)
                delay(RESOURCE_SAMPLE_PERIOD_MS)
            }
        } finally {
            PerfProbe.stopSettingsResourceMonitoring(monitorSession)
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRefreshRate(): Float = activity.windowManager.defaultDisplay.refreshRate

    fun observeStatus(binding: TabAdvancedStatusBinding): Job = activity.lifecycleScope.launch {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            LauncherDiagnostics.invalidateStaticCache()
            collectHealth { renderStatus(binding, it) }
        }
    }

    @OptIn(FlowPreview::class)
    fun observeTelemetry(binding: TabAdvancedTelemetryBinding): Job = activity.lifecycleScope.launch {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            bindTelemetry(binding)
            renderTelemetry(binding)
            kotlinx.coroutines.flow.merge(
                LauncherEventBus.health,
                JancarCanBusClient.state,
                JancarCarServiceClient.state,
                JancarMcuEventMonitor.state
            ).sample(HEALTH_BIND_THROTTLE_MS).collect { renderTelemetry(binding) }
        }
    }

    fun observeDiagnostics(binding: TabAdvancedDiagnosticsBinding): Job = activity.lifecycleScope.launch {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            LauncherDiagnostics.invalidateStaticCache()
            bindDiagnostics(binding)
            launch { collectHealth { renderDiagnostics(binding, it) } }
            launch { resourceSnapshots().collect { renderResources(binding, it) } }
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun collectHealth(render: suspend (LauncherEventBus.HealthState) -> Unit) {
        render(LauncherEventBus.health.value)
        LauncherEventBus.health.sample(HEALTH_BIND_THROTTLE_MS).collect { render(it) }
    }

    private companion object {
        private const val HEALTH_BIND_THROTTLE_MS = 1000L
        private const val RESOURCE_SAMPLE_PERIOD_MS = 2000L
    }
}
