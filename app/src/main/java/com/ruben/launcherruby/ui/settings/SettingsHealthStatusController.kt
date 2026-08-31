package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.children
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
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
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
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

    fun bind(binding: TabGeneralHealthBinding, health: LauncherEventBus.HealthState) {
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val nowEpochMs = System.currentTimeMillis()
        val diagnostics = LauncherDiagnostics.collect(activity, prefs, profilePrefs, health)
        val nativeCan = diagnostics.nativeCan.toHealthSnapshot()
        val icar = diagnostics.jancarCar.toHealthSnapshot()
        binding.rowProfileValue.text = diagnostics.profile
        binding.rowAppValue.text = diagnostics.appSummary
        binding.rowStartupValue.text = SettingsHealthFormatter.startup(PerfProbe.startupHealthSummary(), Locale.getDefault())
        binding.rowSystemValue.text = diagnostics.systemSummary
        binding.rowStorageValue.text = diagnostics.storageSummary
        binding.rowPermissionsValue.text = diagnostics.permissionsSummary
        binding.rowAlertsValue.text = diagnostics.alertSummary
        binding.rowTelemetryValue.text = SettingsHealthFormatter.withTelemetryAge(
            health.telemetryDetail.takeIf { it != "--" }
                ?: SettingsHealthFormatter.telemetryLabel(health.telemetryStatus),
            health.lastTelemetryAtMs,
            nowElapsedMs
        )
        binding.rowMapsValue.text = MapDiagnostics.compactStatus(diagnostics.maps)
        binding.rowTorqueValue.text = SettingsHealthFormatter.withTelemetryAge(
            actionsController.torqueState(health),
            health.lastTelemetryAtMs,
            nowElapsedMs
        )
        actionsController.bindTelemetrySource(binding)
        binding.rowMcuValue.text = SettingsHealthFormatter.mcu(diagnostics.mcu)
        binding.rowVehicleSourcesValue.text = SettingsHealthFormatter.vehicleSources(nativeCan, icar)
        binding.rowAutoAiCanValue.text = SettingsHealthFormatter.nativeCan(nativeCan, nowElapsedMs)
        binding.rowJancarIcarValue.text = SettingsHealthFormatter.icar(icar, nowElapsedMs)
        actionsController.bindTorque(binding.btnOpenTorque)
        actionsController.bindMap(binding.btnTestMap)
        binding.rowThermalValue.text = SettingsHealthFormatter.thermal(health.thermalLevel, health.thermalTempC)
        binding.rowGpsValue.text = resolveGpsState(health, nowElapsedMs)
        binding.rowWeatherValue.text = resolveWeatherState(nowEpochMs)
        binding.rowBluetoothValue.text = resolveBluetoothState()
        binding.rowAppsValue.text = SettingsHealthFormatter.apps(diagnostics.appStates, activity.packageName)
        actionsController.bindAlerts(binding.btnShowDiagnosticAlerts, diagnostics)
        actionsController.bindRadioMode(binding)
    }

    /**
     * Agrupa las ~20 filas del tab Health en secciones desplegables (colapsadas por defecto)
     * para poder navegar y llegar al final sin scroll interminable.
     *
     * Es puramente programático — no toca el XML. Cada sección se define por su fila "ancla":
     * los hijos directos del contenedor entre una ancla y la siguiente forman el grupo. Se
     * captura la lista de miembros por referencia ANTES de insertar las cabeceras, así los
     * inserts no invalidan los grupos. Se ejecuta una sola vez por inflación (desde init).
     */
    fun setupCollapsibleSections(root: View, b: TabGeneralHealthBinding) {
        val container = root as? ViewGroup ?: return

        data class Seccion(val titulo: String, val ancla: View)
        val secciones = listOf(
            Seccion("Sistema y permisos", b.rowProfileValue),
            Seccion("Telemetría y vehículo", b.btnOpenTorque),
            Seccion("Servicios y mapa", b.rowWeatherValue),
            Seccion("Radio y registro CAN", b.rowRadioModeValue)
        )

        // Índice del hijo directo de `container` que contiene cada ancla.
        val indices = secciones.map { sec ->
            var v: View = sec.ancla
            while (v.parent !== container) {
                v = v.parent as? View ?: return  // ancla fuera del contenedor → layout cambiado
            }
            container.indexOfChild(v)
        }
        if (indices.any { it < 0 } || indices != indices.sorted()) return

        // Capturar miembros por referencia antes de insertar cabeceras.
        val grupos = secciones.mapIndexed { i, sec ->
            val desde = indices[i]
            val hasta = if (i + 1 < indices.size) indices[i + 1] else container.childCount
            sec to (desde until hasta).map { container.getChildAt(it) }
        }

        for ((sec, miembros) in grupos) {
            if (miembros.isEmpty()) continue
            val header = crearHeaderColapsable(container, sec.titulo)
            container.addView(header, container.indexOfChild(miembros.first()))
            var abierto = false
            fun render() {
                header.text = (if (abierto) "▾  " else "▸  ") + sec.titulo
                val vis = if (abierto) View.VISIBLE else View.GONE
                miembros.forEach { it.visibility = vis }
            }
            render()
            header.setOnClickListener {
                abierto = !abierto
                render()
            }
        }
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

        container.children.forEach { it.visibility = View.GONE }
        (container.getChildAt(0) as? TextView)?.let { title ->
            title.text = when (page) {
                AdvancedPage.STATUS -> "Estado del sistema"
                AdvancedPage.TELEMETRY -> "Telemetría y vehículo"
                AdvancedPage.LOGS -> "Registros"
                AdvancedPage.DIAGNOSTICS -> "Diagnóstico"
            }
            title.visibility = View.VISIBLE
        }
        for (range in ranges) {
            for (index in range.startInclusive until range.endExclusive) {
                container.getChildAt(index).visibility = View.VISIBLE
            }
        }
    }

    private fun directChildIndex(container: ViewGroup, anchor: View): Int {
        var current = anchor
        while (current.parent !== container) {
            current = current.parent as? View ?: return -1
        }
        return container.indexOfChild(current)
    }

    private fun crearHeaderColapsable(container: ViewGroup, titulo: String): TextView {
        val d = container.resources.displayMetrics.density
        val lightTheme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == "Light"
        return TextView(container.context).apply {
            text = "▸  $titulo"
            setTextColor(if (lightTheme) LIGHT_HEADER_TEXT else Color.WHITE)
            textSize = 16f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
            minHeight = (HEADER_MIN_HEIGHT_DP * d).toInt()
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(if (lightTheme) LIGHT_HEADER_BACKGROUND else DARK_HEADER_BACKGROUND)
                cornerRadius = HEADER_CORNER_RADIUS_DP * d
                setStroke(
                    (HEADER_STROKE_WIDTH_DP * d).toInt().coerceAtLeast(1),
                    if (lightTheme) LIGHT_HEADER_STROKE else DARK_HEADER_STROKE
                )
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * d).toInt() }
        }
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
        binding.rowSystemMemoryValue.text = text.systemRam
        binding.rowLauncherMemoryValue.text = text.launcherMemory
        binding.rowLauncherCpuValue.text = text.launcherCpu
        binding.rowExternalAppsValue.text = text.externalApps
        binding.rowRenderLoadValue.text = text.renderLoad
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
     * [onCanLogState]. El bind inicial lo hace [bind]; esto solo cubre emisiones posteriores.
     * Devuelve el Job para que el caller lo cancele al salir de la sección.
     */
    @OptIn(FlowPreview::class)
    fun startLiveUpdates(
        binding: TabGeneralHealthBinding,
        monitorResources: Boolean = false,
        onCanLogState: (CanBusDiagnosticLogger.SessionState) -> Unit
    ): Job = activity.lifecycleScope.launch {
        // flowWithLifecycle suspende la colección al pasar a STOPPED y la retoma al volver
        // a STARTED — equivalente a repeatOnLifecycle pero aprobado por Lint (no necesita
        // ejecutarse desde onCreate/onCreateView).
        launch {
            LauncherEventBus.health
                .sample(HEALTH_BIND_THROTTLE_MS)
                .flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
                .collect { health -> bind(binding, health) }
        }
        launch {
            CanBusDiagnosticLogger.state
                .flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
                .collectLatest { state -> onCanLogState(state) }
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
        private const val HEADER_MIN_HEIGHT_DP = 56
        private const val HEADER_CORNER_RADIUS_DP = 12f
        private const val HEADER_STROKE_WIDTH_DP = 1
        private const val LIGHT_HEADER_TEXT = 0xFF252936.toInt()
        private const val LIGHT_HEADER_BACKGROUND = 0xFFF3F5F8.toInt()
        private const val LIGHT_HEADER_STROKE = 0x22000000
        private const val DARK_HEADER_BACKGROUND = 0x14FFFFFF
        private const val DARK_HEADER_STROKE = 0x22FFFFFF
    }
}
