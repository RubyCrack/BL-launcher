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
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.weather.WeatherManager

class SettingsHealthStatusController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager
) {

    fun bind(binding: TabGeneralHealthBinding, health: LauncherEventBus.HealthState) {
        binding.rowProfileValue.text = profilePrefs.activeProfile
        binding.rowTelemetryValue.text = withTelemetryAge(
            health.telemetryDetail.takeIf { it != "--" } ?: resolveTelemetryLabel(health.telemetryStatus),
            health
        )
        binding.rowMapsValue.text = MapDiagnostics.compactStatus(activity)
        binding.rowTorqueValue.text = withTelemetryAge(resolveTorqueState(health), health)
        configureTelemetrySource(binding)
        binding.rowAutoAiCanValue.text = resolveAutoAiCanState()
        binding.rowJancarIcarValue.text = resolveJancarIcarState()
        configureTorqueButton(binding.btnOpenTorque)
        configureMapButton(binding.btnTestMap)
        binding.rowThermalValue.text = if (health.thermalActive) {
            "ACTIVO ${health.thermalTempC ?: "--"}°"
        } else {
            health.thermalTempC?.let { "OK ${it}°" } ?: "OK"
        }
        binding.rowGpsValue.text = resolveGpsState(health)
        binding.rowWeatherValue.text = resolveWeatherState()
        binding.rowBluetoothValue.text = resolveBluetoothState()
        binding.rowMemoryValue.text = resolveRuntimeMemory()
        binding.rowAppsValue.text = resolveAppsState()
        configureRadioMode(binding)
    }

    private fun resolveTelemetryLabel(status: LauncherEventBus.TelemetryStatus): String =
        when (status) {
            LauncherEventBus.TelemetryStatus.TORQUE -> "TORQUE OK"
            LauncherEventBus.TelemetryStatus.HYBRID -> "HYBRID OK"
            LauncherEventBus.TelemetryStatus.CANBUS -> "CANBUS OK"
            LauncherEventBus.TelemetryStatus.TIMEOUT -> "SIN DATOS"
            LauncherEventBus.TelemetryStatus.UNKNOWN -> "--"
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

    private fun resolveAutoAiCanState(): String {
        val state = JancarCanBusClient.state.value
        val age = sourceAge(maxOf(state.lastDashboardAtMs, state.lastLightAtMs))
        val data = listOfNotNull(
            state.rpm.asKnownOrNull()?.let { "RPM $it" },
            state.speed.asKnownOrNull()?.let { "${it}km/h" },
            state.ambientTemp.asKnownOrNull()?.let { "${it}°" },
            formatAutoAiLights(state)
        ).joinToString(" · ")
        return when {
            (state.lastDashboardAtMs > 0L || state.lastLightAtMs > 0L) && data.isNotBlank() -> "OK $data$age"
            state.connected -> "CONECTADO ${state.lastEvent.uppercase()}"
            else -> "OFF ${state.lastEvent.uppercase()}"
        }
    }

    private fun resolveJancarIcarState(): String {
        val state = JancarCarServiceClient.state.value
        val age = sourceAge(state.lastSampleAtMs)
        val data = listOfNotNull(
            state.rpm.asKnownOrNull()?.let { "RPM $it" },
            state.speed.asKnownOrNull()?.let { "${it}km/h" },
            formatDoorMask(state.doorMask),
            formatLightMask(state.lightMask)
        ).joinToString(" · ")
        return when {
            state.lastSampleAtMs > 0L && data.isNotBlank() -> "OK $data$age"
            state.connected -> "CONECTADO ${state.lastEvent.uppercase()}"
            else -> "OFF ${state.lastEvent.uppercase()}"
        }
    }

    private fun withTelemetryAge(label: String, health: LauncherEventBus.HealthState): String {
        if (health.lastTelemetryAtMs <= 0L || label == "NO INSTALADO" || label == "--") return label
        val ageSeconds = ((SystemClock.elapsedRealtime() - health.lastTelemetryAtMs) / 1000L)
            .coerceAtLeast(0L)
        return "$label · ${formatAge(ageSeconds)}"
    }

    private fun formatAge(ageSeconds: Long): String =
        if (ageSeconds < AGE_MINUTE_SECONDS) {
            "${ageSeconds}s"
        } else {
            "${ageSeconds / AGE_MINUTE_SECONDS}m"
        }

    private fun sourceAge(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        val ageSeconds = ((SystemClock.elapsedRealtime() - timestampMs) / 1000L).coerceAtLeast(0L)
        return " · ${formatAge(ageSeconds)}"
    }

    private fun Int.asKnownOrNull(): Int? =
        takeIf { it != Int.MIN_VALUE }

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

    private fun formatAutoAiLights(state: JancarCanBusClient.NativeCanState): String? {
        val parts = mutableListOf<String>()
        if (state.leftTurn > 0) parts += "LEFT"
        if (state.rightTurn > 0) parts += "RIGHT"
        if (state.hazard > 0) parts += "WARN"
        return parts.takeIf { it.isNotEmpty() }?.joinToString("+")
    }

    private fun formatDoorMask(mask: Int): String? {
        val value = mask.asKnownOrNull() ?: return null
        if (value == 0) return "DOORS OK"
        val labels = listOf(
            DOOR_DRIVER to "DRV",
            DOOR_PASSENGER to "PAS",
            DOOR_REAR_LEFT to "RL",
            DOOR_REAR_RIGHT to "RR",
            DOOR_TRUNK to "TRUNK",
            DOOR_HOOD to "HOOD"
        ).mapNotNull { (bit, label) -> label.takeIf { value and bit != 0 } }
        return labels.takeIf { it.isNotEmpty() }?.joinToString("+") ?: "DOOR $value"
    }

    private fun formatLightMask(mask: Int): String? {
        val value = mask.asKnownOrNull() ?: return null
        if (value == 0) return null
        val labels = listOf(
            CarTelemetryManager.LIGHT_MASK_LEFT to "LEFT",
            CarTelemetryManager.LIGHT_MASK_RIGHT to "RIGHT",
            CarTelemetryManager.LIGHT_MASK_HAZARD to "WARN"
        ).mapNotNull { (bit, label) -> label.takeIf { value and bit != 0 } }
        return labels.takeIf { it.isNotEmpty() }?.joinToString("+") ?: "LIGHT $value"
    }

    private fun resolveGpsState(health: LauncherEventBus.HealthState): String {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return "SIN PERMISO"
        }

        if (health.lastGpsFixAtMs > 0L) {
            val ageSeconds = ((SystemClock.elapsedRealtime() - health.lastGpsFixAtMs) / 1000L)
                .coerceAtLeast(0L)
            val accuracy = health.lastGpsAccuracyM?.let { " ${it.toInt()}m" } ?: ""
            val provider = health.lastGpsProvider?.uppercase()?.take(3) ?: "GPS"
            return "$provider ${ageSeconds}s$accuracy"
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

    private fun resolveWeatherState(): String {
        val snapshot = WeatherManager.cachedSnapshot(activity)
        if (!snapshot.available) return "--"
        val age = snapshot.updatedAtMs.takeIf { it > 0L }?.let {
            val ageSeconds = ((System.currentTimeMillis() - it) / 1000L).coerceAtLeast(0L)
            " · ${formatAge(ageSeconds)}"
        } ?: ""
        val source = if (snapshot.stale) "CACHE" else "OK"
        return "${snapshot.emoji} ${snapshot.tempText} $source$age"
    }

    private fun resolveBluetoothState(): String {
        val bluetoothManager = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val adapter = bluetoothManager?.adapter ?: return "--"
        return if (adapter.isEnabled) "ON" else "OFF"
    }

    private fun resolveRuntimeMemory(): String {
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val maxMb = runtime.maxMemory() / (1024 * 1024)
        return "${usedMb}/${maxMb} MB"
    }

    private fun resolveAppsState(): String {
        val missing = buildList {
            addIfBroken("PAPA", appPackage(Prefs.Key.PKG_PAPA, activity.packageName))
            addIfBroken("RUBEN", appPackage(Prefs.Key.PKG_RUBEN, activity.packageName))
            addIfBroken("NAV", profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV))
        }
        return if (missing.isEmpty()) "OK" else missing.joinToString(", ")
    }

    private fun MutableList<String>.addIfBroken(label: String, packageName: String) {
        if (packageName == activity.packageName) return
        if (!JancarAppCatalog.isLaunchable(activity, packageName)) add(label)
    }

    private fun appPackage(key: String, fallback: String): String =
        activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).getString(key, fallback) ?: fallback

    private fun configureRadioMode(binding: TabGeneralHealthBinding) {
        val active = profilePrefs.getBoolean(Prefs.Key.RADIO_REAL_MODE, Prefs.Default.RADIO_REAL_MODE)
        binding.rowRadioModeValue.text = if (active) "ON" else "OFF"
        binding.btnApplyRadioMode.text = if (active) "MODO RADIO ACTIVO" else "APLICAR MODO RADIO"
        binding.btnApplyRadioMode.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.RADIO_REAL_MODE, true)
            profilePrefs.putBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, true)
            profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, true)
            profilePrefs.putBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, false)
            profilePrefs.putString(Prefs.Key.WAVE_MODE, "simulated")
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, "line")
            JancarAppCatalog.preferredNativeRadioPackage(activity)?.let { radioPackage ->
                profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, radioPackage)
            }
            profilePrefs.putBoolean("neon_glow_enabled", false)
            profilePrefs.putBoolean("metal_glow_enabled", false)
            profilePrefs.putBoolean("thermal_glow_enabled", false)
            binding.rowRadioModeValue.text = "ON"
            binding.btnApplyRadioMode.text = "MODO RADIO ACTIVO"
            AlertUtils.show(activity, "Modo radio real aplicado")
        }
    }

    private companion object {
        private const val TORQUE_PACKAGE = "org.prowl.torque"
        private const val AGE_MINUTE_SECONDS = 60L
        private const val DOOR_DRIVER = 1
        private const val DOOR_PASSENGER = 1 shl 1
        private const val DOOR_REAR_LEFT = 1 shl 2
        private const val DOOR_REAR_RIGHT = 1 shl 3
        private const val DOOR_TRUNK = 1 shl 4
        private const val DOOR_HOOD = 1 shl 5
    }
}
