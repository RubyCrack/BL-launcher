package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.weather.WeatherManager
import java.util.Locale

class SettingsHealthStatusController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager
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
            resolveTorqueState(health),
            health.lastTelemetryAtMs,
            nowElapsedMs
        )
        configureTelemetrySource(binding)
        binding.rowMcuValue.text = SettingsHealthFormatter.mcu(diagnostics.mcu)
        binding.rowVehicleSourcesValue.text = SettingsHealthFormatter.vehicleSources(nativeCan, icar)
        binding.rowAutoAiCanValue.text = SettingsHealthFormatter.nativeCan(nativeCan, nowElapsedMs)
        binding.rowJancarIcarValue.text = SettingsHealthFormatter.icar(icar, nowElapsedMs)
        configureTorqueButton(binding.btnOpenTorque)
        configureMapButton(binding.btnTestMap)
        binding.rowThermalValue.text = SettingsHealthFormatter.thermal(health.thermalLevel, health.thermalTempC)
        binding.rowGpsValue.text = resolveGpsState(health, nowElapsedMs)
        binding.rowWeatherValue.text = resolveWeatherState(nowEpochMs)
        binding.rowBluetoothValue.text = resolveBluetoothState()
        binding.rowMemoryValue.text = diagnostics.memorySummary
        binding.rowAppsValue.text = SettingsHealthFormatter.apps(diagnostics.appStates, activity.packageName)
        configureAlertsButton(binding.btnShowDiagnosticAlerts, diagnostics)
        configureRadioMode(binding)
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
        val indices = listOf(statusStart, telemetryStart, diagnosticsStart, logsStart, diagnosticsActionsStart)
        if (indices.any { it < 0 } || indices != indices.sorted()) return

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

        fun showRange(start: Int, end: Int) {
            for (index in start until end) container.getChildAt(index).visibility = View.VISIBLE
        }

        when (page) {
            AdvancedPage.STATUS -> showRange(statusStart, telemetryStart)
            AdvancedPage.TELEMETRY -> showRange(telemetryStart, diagnosticsStart)
            AdvancedPage.LOGS -> showRange(logsStart, diagnosticsActionsStart)
            AdvancedPage.DIAGNOSTICS -> {
                showRange(diagnosticsStart, logsStart)
                showRange(diagnosticsActionsStart, container.childCount)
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

    private fun configureTorqueButton(button: TextView) {
        val torqueIntent = activity.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE)
        button.alpha = if (torqueIntent == null) 0.45f else 1f
        button.text = if (torqueIntent == null) "TORQUE NO INSTALADO" else "ABRIR TORQUE"
        button.isEnabled = torqueIntent != null
        button.setOnClickListener {
            if (torqueIntent != null) {
                activity.startActivity(torqueIntent)
            }
        }
    }

    private fun configureMapButton(button: TextView) {
        button.setOnClickListener {
            val state = MapDiagnostics.inspect(activity)
            AlertUtils.show(activity, "Maps: ${MapDiagnostics.compactStatus(activity)}")
            val uri = Uri.parse("geo:${Prefs.Default.LAT_DEFAULT},${Prefs.Default.LON_DEFAULT}?z=15")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
            }
            val target = if (intent.resolveActivity(activity.packageManager) != null) intent else Intent(Intent.ACTION_VIEW, uri)
            if (state.usable || target.resolveActivity(activity.packageManager) != null) {
                runCatching { activity.startActivity(target) }
            }
        }
    }

    private fun resolveTorqueState(health: LauncherEventBus.HealthState): String =
        when {
            activity.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE) == null -> "NO INSTALADO"
            health.telemetryStatus == LauncherEventBus.TelemetryStatus.TORQUE ||
                health.telemetryStatus == LauncherEventBus.TelemetryStatus.HYBRID -> health.telemetryDetail
            health.telemetryStatus == LauncherEventBus.TelemetryStatus.CANBUS -> "INSTALADO SIN OBD"
            health.telemetryStatus == LauncherEventBus.TelemetryStatus.TIMEOUT -> "TIMEOUT"
            else -> "ESPERANDO"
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

    private fun configureTelemetrySource(binding: TabGeneralHealthBinding) {
        val current = telemetrySource()
        binding.rowTelemetrySourceValue.text = current.uppercase()
        val buttons = listOf(
            binding.btnTelemetryAuto to CarTelemetryManager.SOURCE_AUTO,
            binding.btnTelemetryAutoAi to CarTelemetryManager.SOURCE_AUTOAI,
            binding.btnTelemetryIcar to CarTelemetryManager.SOURCE_ICAR,
            binding.btnTelemetryTorque to CarTelemetryManager.SOURCE_TORQUE
        )
        buttons.forEach { (button, source) ->
            button.alpha = if (source == current) 1f else 0.55f
            button.setOnClickListener {
                profilePrefs.putString(Prefs.Key.TELEMETRY_SOURCE, source)
                binding.rowTelemetrySourceValue.text = source.uppercase()
                buttons.forEach { (candidate, candidateSource) ->
                    candidate.alpha = if (candidateSource == source) 1f else 0.55f
                }
                AlertUtils.show(activity, "Fuente telemetría: ${source.uppercase()}")
            }
        }
    }

    private fun telemetrySource(): String =
        when (profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE).lowercase()) {
            CarTelemetryManager.SOURCE_AUTOAI -> CarTelemetryManager.SOURCE_AUTOAI
            CarTelemetryManager.SOURCE_ICAR -> CarTelemetryManager.SOURCE_ICAR
            CarTelemetryManager.SOURCE_TORQUE -> CarTelemetryManager.SOURCE_TORQUE
            else -> CarTelemetryManager.SOURCE_AUTO
        }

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

    private fun configureAlertsButton(
        button: TextView,
        diagnostics: LauncherDiagnostics.Snapshot
    ) {
        button.alpha = if (diagnostics.alertDetails.isEmpty()) 0.55f else 1f
        button.text = if (diagnostics.alertDetails.isEmpty()) "SIN AVISOS" else "VER AVISOS"
        button.setOnClickListener {
            val message = diagnostics.alertDetails
                .ifEmpty { listOf("Todo correcto en el diagnostico rapido.") }
                .joinToString("\n")
            AlertUtils.show(activity, message)
        }
    }

    private fun configureRadioMode(binding: TabGeneralHealthBinding) {
        val active = profilePrefs.getBoolean(Prefs.Key.RADIO_REAL_MODE, Prefs.Default.RADIO_REAL_MODE)
        binding.rowRadioModeValue.text = if (active) "ON" else "OFF"
        binding.btnApplyRadioMode.text = if (active) "MODO RADIO ACTIVO" else "APLICAR MODO RADIO"
        binding.btnApplyRadioMode.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.RADIO_REAL_MODE, true)
            profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, true)
            profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_OFF)
            profilePrefs.putString(Prefs.Key.WAVE_MODE, "simulated")
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, "line")
            JancarAppCatalog.preferredNativeRadioPackage(activity)?.let { radioPackage ->
                profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, radioPackage)
            }
            profilePrefs.putBoolean(Prefs.Key.NEON_GLOW_ON, false)
            profilePrefs.putBoolean(Prefs.Key.METAL_GLOW_ON, false)
            profilePrefs.putBoolean(Prefs.Key.THERMAL_GLOW_ON, false)
            binding.rowRadioModeValue.text = "ON"
            binding.btnApplyRadioMode.text = "MODO RADIO ACTIVO"
            AlertUtils.show(activity, "Modo radio real aplicado")
        }
    }

    /**
     * Refresco en vivo de la pestaña Health mientras está visible: re-bind de salud
     * (throttle a 1×/s para coalescer ráfagas de telemetría) y estado del log CAN, vía
     * [onCanLogState]. El bind inicial lo hace [bind]; esto solo cubre emisiones posteriores.
     * Devuelve el Job para que el caller lo cancele al salir de la sección.
     */
    @OptIn(FlowPreview::class)
    fun startLiveUpdates(
        binding: TabGeneralHealthBinding,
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
    }

    private companion object {
        private const val HEALTH_BIND_THROTTLE_MS = 1000L
        private const val HEADER_MIN_HEIGHT_DP = 56
        private const val HEADER_CORNER_RADIUS_DP = 12f
        private const val HEADER_STROKE_WIDTH_DP = 1
        private const val LIGHT_HEADER_TEXT = 0xFF252936.toInt()
        private const val LIGHT_HEADER_BACKGROUND = 0xFFF3F5F8.toInt()
        private const val LIGHT_HEADER_STROKE = 0x22000000
        private const val DARK_HEADER_BACKGROUND = 0x14FFFFFF
        private const val DARK_HEADER_STROKE = 0x22FFFFFF
        private const val TORQUE_PACKAGE = "org.prowl.torque"
    }
}
