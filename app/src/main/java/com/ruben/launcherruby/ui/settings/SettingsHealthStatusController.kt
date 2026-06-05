package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.utils.LauncherEventBus
import com.ruben.launcherruby.utils.ProfilePrefsManager

class SettingsHealthStatusController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager
) {

    fun bind(binding: TabGeneralHealthBinding, health: LauncherEventBus.HealthState) {
        binding.rowProfileValue.text = profilePrefs.activeProfile
        binding.rowTelemetryValue.text = health.telemetryDetail.takeIf { it != "--" }
            ?: resolveTelemetryLabel(health.telemetryStatus)
        configureTorqueButton(binding.btnOpenTorque)
        binding.rowThermalValue.text = if (health.thermalActive) {
            "ACTIVO ${health.thermalTempC ?: "--"}°"
        } else {
            health.thermalTempC?.let { "OK ${it}°" } ?: "OK"
        }
        binding.rowGpsValue.text = resolveGpsState(health)
        binding.rowBluetoothValue.text = resolveBluetoothState()
        binding.rowMemoryValue.text = resolveRuntimeMemory()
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

    private companion object {
        private const val TORQUE_PACKAGE = "org.prowl.torque"
    }
}
