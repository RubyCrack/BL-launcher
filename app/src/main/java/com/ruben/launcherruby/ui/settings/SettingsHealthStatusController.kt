package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.children
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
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
import java.util.Locale

class SettingsHealthStatusController internal constructor(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val actionsController: SettingsHealthActionsController
) {
    enum class AdvancedPage {
        STATUS,
        TELEMETRY,
        LOGS,
        DIAGNOSTICS
    }

    suspend fun bind(
        binding: TabGeneralHealthBinding,
        health: LauncherEventBus.HealthState,
        page: AdvancedPage? = null
    ) {
        // Logs have their own state flow; CAN/RPM ticks must not scan or repaint Health.
        if (page == AdvancedPage.LOGS) return
        val diagnostics = withContext(DispatcherProvider.io) {
            LauncherDiagnostics.collect(activity, prefs, profilePrefs, health)
        }
        val nowElapsedMs = SystemClock.elapsedRealtime()
        if (page == null || page == AdvancedPage.STATUS) {
            binding.rowProfileValue.setTextIfChanged(diagnostics.profile)
            binding.rowAppValue.setTextIfChanged(diagnostics.appSummary)
            binding.rowStartupValue.setTextIfChanged(SettingsHealthFormatter.startup(PerfProbe.startupHealthSummary(), Locale.getDefault()))
            binding.rowSystemValue.setTextIfChanged(diagnostics.systemSummary)
            binding.rowStorageValue.setTextIfChanged(diagnostics.storageSummary)
            binding.rowPermissionsValue.setTextIfChanged(diagnostics.permissionsSummary)
            binding.rowAlertsValue.setTextIfChanged(diagnostics.alertSummary)
            actionsController.bindAlerts(binding.btnShowDiagnosticAlerts, diagnostics)
        }
        if (page == null || page == AdvancedPage.TELEMETRY) {
            val nativeCan = diagnostics.nativeCan.toHealthSnapshot()
            val icar = diagnostics.jancarCar.toHealthSnapshot()
            actionsController.bindTelemetrySource(binding)
            binding.rowMcuValue.setTextIfChanged(SettingsHealthFormatter.mcu(diagnostics.mcu))
            binding.rowVehicleSourcesValue.setTextIfChanged(SettingsHealthFormatter.vehicleSources(nativeCan, icar))
            binding.rowAutoAiCanValue.setTextIfChanged(SettingsHealthFormatter.nativeCan(nativeCan, nowElapsedMs))
            binding.rowJancarIcarValue.setTextIfChanged(SettingsHealthFormatter.icar(icar, nowElapsedMs))
            actionsController.bindTorque(binding.btnOpenTorque)
        }
        if (page == null || page == AdvancedPage.DIAGNOSTICS) {
            binding.rowTelemetryValue.setTextIfChanged(SettingsHealthFormatter.withTelemetryAge(
                health.telemetryDetail.takeIf { it != "--" }
                    ?: SettingsHealthFormatter.telemetryLabel(health.telemetryStatus),
                health.lastTelemetryAtMs,
                nowElapsedMs
            ))
            binding.rowMapsValue.setTextIfChanged(MapDiagnostics.compactStatus(diagnostics.maps))
            binding.rowTorqueValue.setTextIfChanged(SettingsHealthFormatter.withTelemetryAge(
                actionsController.torqueState(health),
                health.lastTelemetryAtMs,
                nowElapsedMs
            ))
            actionsController.bindMap(binding.btnTestMap)
            binding.rowThermalValue.setTextIfChanged(SettingsHealthFormatter.thermal(health.thermalLevel, health.thermalTempC))
            binding.rowGpsValue.setTextIfChanged(resolveGpsState(health, nowElapsedMs))
            binding.rowWeatherValue.setTextIfChanged(resolveWeatherState(System.currentTimeMillis()))
            binding.rowBluetoothValue.setTextIfChanged(resolveBluetoothState())
            binding.rowAppsValue.setTextIfChanged(SettingsHealthFormatter.apps(diagnostics.appStates, activity.packageName))
            actionsController.bindRadioMode(binding)
        }
    }

    private fun TextView.setTextIfChanged(value: CharSequence) {
        if (!TextUtils.equals(text, value)) text = value
    }

    fun showOnlySection(root: View, b: TabGeneralHealthBinding, page: AdvancedPage) {
        val container = root as? ViewGroup ?: return
        val statusStart = directChildIndex(container, b.rowProfileValue)
        val telemetryStart = directChildIndex(container, b.btnOpenTorque)
        val diagnosticsStart = directChildIndex(container, b.rowWeatherValue)
        val logsStart = directChildIndex(container, b.advancedLogsContainer)
        val diagnosticsActionsStart = directChildIndex(container, b.btnExportDiagnostics)
        val ranges = SettingsHealthSectionPolicy.visibleRanges(
            page,
            SettingsHealthSectionAnchors(
                status = statusStart,
                telemetry = telemetryStart,
                diagnostics = diagnosticsStart,
                logs = logsStart,
                diagnosticActions = diagnosticsActionsStart,
                childCount = container.childCount
            )
        ) ?: return

        container.children.forEachIndexed { index, child ->
            val visibility = if (index == 0 || ranges.any {
                index in it.startInclusive until it.endExclusive
            }) View.VISIBLE else View.GONE
            if (child.visibility != visibility) child.visibility = visibility
        }
        (container.getChildAt(0) as? TextView)?.let { title ->
            title.setTextIfChanged(when (page) {
                AdvancedPage.STATUS -> "Estado del sistema"
                AdvancedPage.TELEMETRY -> "Telemetría y vehículo"
                AdvancedPage.LOGS -> "Registros"
                AdvancedPage.DIAGNOSTICS -> "Diagnóstico"
            })
        }
    }

    private fun directChildIndex(container: ViewGroup, anchor: View): Int {
        var current = anchor
        while (current.parent !== container) {
            current = current.parent as? View ?: return -1
        }
        return container.indexOfChild(current)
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

        val locationManager = activity.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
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
        val bluetoothManager = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val adapter = bluetoothManager?.adapter ?: return "--"
        return if (adapter.isEnabled) "ON" else "OFF"
    }

    private fun renderResources(
        binding: TabGeneralHealthBinding,
        snapshot: SettingsResourceSnapshot
    ) {
        val text = SettingsResourceFormatter.format(snapshot, Locale.getDefault())
        binding.rowSystemMemoryValue.setTextIfChanged(text.systemRam)
        binding.rowLauncherMemoryValue.setTextIfChanged(text.launcherMemory)
        binding.rowLauncherCpuValue.setTextIfChanged(text.launcherCpu)
        binding.rowExternalAppsValue.setTextIfChanged(text.externalApps)
        binding.rowRenderLoadValue.setTextIfChanged(text.renderLoad)
    }

    private fun resourceSnapshots() = flow {
        val resourceSampler = SettingsResourceSampler(activity)
        val monitorSession = PerfProbe.startSettingsResourceMonitoring(displayRefreshRate())
        try {
            while (currentCoroutineContext().isActive) {
                val snapshot = withContext(Dispatchers.Default) {
                    resourceSampler.sample(PerfProbe.settingsResourceFrameStats())
                }
                emit(snapshot)
                delay(RESOURCE_SAMPLE_PERIOD_MS)
            }
        } finally {
            PerfProbe.stopSettingsResourceMonitoring(monitorSession)
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRefreshRate(): Float = activity.windowManager.defaultDisplay.refreshRate

    /**
     * Refresco en vivo de la pestaña Health mientras está visible: re-bind de salud
     * (throttle a 1×/s para coalescer ráfagas de telemetría) y estado del log CAN, vía
     * [onCanLogState]. El bind inicial pertenece al mismo Job cancelable que las actualizaciones.
     * Devuelve el Job para que el caller lo cancele al salir de la sección.
     */
    @OptIn(FlowPreview::class)
    fun startLiveUpdates(
        binding: TabGeneralHealthBinding,
        monitorResources: Boolean = false,
        page: AdvancedPage? = null,
        onCanLogState: (CanBusDiagnosticLogger.SessionState) -> Unit
    ): Job = activity.lifecycleScope.launch {
        if (page != AdvancedPage.LOGS) launch {
            activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                bind(binding, LauncherEventBus.health.value, page)
                LauncherEventBus.health
                    .sample(HEALTH_BIND_THROTTLE_MS)
                    .collect { health -> bind(binding, health, page) }
            }
        }
        if (page == null || page == AdvancedPage.LOGS || page == AdvancedPage.DIAGNOSTICS) {
            launch {
                CanBusDiagnosticLogger.state
                    .flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
                    .collectLatest { state -> onCanLogState(state) }
            }
            launch {
                kotlinx.coroutines.flow.combine(
                    com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording.state,
                    PerfProbe.exportState,
                    com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger.exportState,
                    com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions.state
                ) { combined, _, _, _ -> combined }
                    .flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
                    .collectLatest { onCanLogState(CanBusDiagnosticLogger.state.value) }
            }
        }
        if (monitorResources) {
            launch {
                resourceSnapshots()
                    .flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
                    .collect { snapshot -> renderResources(binding, snapshot) }
            }
        }
    }

    private companion object {
        private const val HEALTH_BIND_THROTTLE_MS = 1000L
        private const val RESOURCE_SAMPLE_PERIOD_MS = 2000L
    }
}
