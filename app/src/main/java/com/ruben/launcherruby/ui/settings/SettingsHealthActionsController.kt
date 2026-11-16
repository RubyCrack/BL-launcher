package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.R
import android.content.Intent
import android.net.Uri
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabAdvancedTelemetryBinding
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.common.AlertUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SettingsHealthActionsController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val onRadioModeApplied: () -> Unit = {}
) {
    private var mapActionJob: Job? = null
    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) {
                mapActionJob?.cancel()
                mapActionJob = null
            }
        })
    }
    private val operationalNoticesControllerDelegate = lazy {
        SettingsOperationalNoticesController(activity, profilePrefs)
    }
    private val operationalNoticesController by operationalNoticesControllerDelegate

    fun bindTorque(button: TextView) {
        val torqueIntent = activity.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE)
        button.alpha = if (torqueIntent == null) 0.45f else 1f
        button.text = if (torqueIntent == null) activity.getString(R.string.settings_telemetry_torque_not_installed) else activity.getString(R.string.settings_telemetry_open_torque)
        button.isEnabled = torqueIntent != null
        button.setOnClickListener {
            if (torqueIntent != null) {
                runCatching { activity.startActivity(torqueIntent) }
                    .onFailure { AlertUtils.show(activity, "No se pudo abrir Torque") }
            }
        }
    }

    fun bindMap(button: TextView) {
        button.setOnClickListener {
            if (mapActionJob?.isActive == true) return@setOnClickListener
            val appContext = activity.applicationContext
            mapActionJob = activity.lifecycleScope.launch {
                val (state, resolvedTarget) = withContext(DispatcherProvider.telemetry) {
                    val state = MapDiagnostics.inspect(appContext)
                    val uri = Uri.parse("geo:${Prefs.Default.LAT_DEFAULT},${Prefs.Default.LON_DEFAULT}?z=15")
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        setPackage("com.google.android.apps.maps")
                    }
                    val target = if (intent.resolveActivity(appContext.packageManager) != null) intent else Intent(Intent.ACTION_VIEW, uri)
                    state to target.takeIf { state.usable || it.resolveActivity(appContext.packageManager) != null }
                }
                if (activity.isFinishing || activity.isDestroyed ||
                    !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                AlertUtils.show(activity, "Maps: ${MapDiagnostics.compactStatus(state)}")
                val target = resolvedTarget ?: return@launch
                runCatching { activity.startActivity(target) }
            }
        }
    }

    fun bindTelemetrySource(binding: TabAdvancedTelemetryBinding) {
        val current = telemetrySource()
        binding.rowTelemetrySourceValue.text = current.uppercase()
        val buttons = listOf(
            binding.btnTelemetryAuto to CarTelemetryManager.SOURCE_AUTO,
            binding.btnTelemetryAutoAi to CarTelemetryManager.SOURCE_AUTOAI,
            binding.btnTelemetryIcar to CarTelemetryManager.SOURCE_ICAR,
            binding.btnTelemetryTorque to CarTelemetryManager.SOURCE_TORQUE
        )
        buttons.forEach { (button, source) ->
            val selected = source == current
            button.alpha = if (selected) 1f else 0.55f
            button.isSelected = selected
            button.paint.isFakeBoldText = selected
            button.invalidate()
            button.setOnClickListener {
                profilePrefs.putString(Prefs.Key.TELEMETRY_SOURCE, source)
                binding.rowTelemetrySourceValue.text = source.uppercase()
                buttons.forEach { (candidate, candidateSource) ->
                    val active = candidateSource == source
                    candidate.alpha = if (active) 1f else 0.55f
                    candidate.isSelected = active
                    candidate.paint.isFakeBoldText = active
                    candidate.invalidate()
                }
                AlertUtils.show(activity, "Fuente telemetría: ${source.uppercase()}")
            }
        }
    }

    fun bindAlerts(button: TextView, diagnostics: LauncherDiagnostics.Snapshot) =
        operationalNoticesController.bind(button, diagnostics)

    fun dismissDialogs() {
        mapActionJob?.cancel()
        mapActionJob = null
        if (operationalNoticesControllerDelegate.isInitialized()) {
            operationalNoticesControllerDelegate.value.dismissDialogs()
        }
    }

    fun bindRadioMode(binding: TabAdvancedDiagnosticsBinding) {
        val active = profilePrefs.getBoolean(Prefs.Key.RADIO_REAL_MODE, Prefs.Default.RADIO_REAL_MODE)
        binding.rowRadioModeValue.text = if (active) "ON" else "OFF"
        binding.btnApplyRadioMode.text = if (active) activity.getString(R.string.settings_diagnostics_radio_active) else activity.getString(R.string.settings_diagnostics_apply_radio_mode)
        binding.btnApplyRadioMode.setOnClickListener {
            val preset = SettingsRadioModePresetPolicy.resolve(
                JancarAppCatalog.preferredNativeRadioPackage(activity)
            )
            profilePrefs.putBoolean(Prefs.Key.RADIO_REAL_MODE, preset.radioRealMode)
            profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, preset.thermalWatchdogOn)
            profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, preset.animatedBackgroundMode)
            profilePrefs.putString(Prefs.Key.WAVE_MODE, preset.waveMode)
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, preset.musicProgressStyle)
            preset.musicPackage?.let { profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, it) }
            profilePrefs.putBoolean(Prefs.Key.NEON_GLOW_ON, preset.neonGlowOn)
            profilePrefs.putBoolean(Prefs.Key.METAL_GLOW_ON, preset.metalGlowOn)
            profilePrefs.putBoolean(Prefs.Key.THERMAL_GLOW_ON, preset.thermalGlowOn)
            onRadioModeApplied()
            binding.rowRadioModeValue.text = "ON"
            binding.btnApplyRadioMode.text = activity.getString(R.string.settings_diagnostics_radio_active)
            AlertUtils.show(activity, "Modo radio real aplicado")
        }
    }

    fun torqueState(health: LauncherEventBus.HealthState): String =
        when {
            activity.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE) == null -> "NO INSTALADO"
            health.telemetryStatus == LauncherEventBus.TelemetryStatus.TORQUE ||
                health.telemetryStatus == LauncherEventBus.TelemetryStatus.HYBRID -> health.telemetryDetail
            health.telemetryStatus == LauncherEventBus.TelemetryStatus.CANBUS -> "INSTALADO SIN OBD"
            health.telemetryStatus == LauncherEventBus.TelemetryStatus.TIMEOUT -> "TIMEOUT"
            else -> "ESPERANDO"
        }

    private fun telemetrySource(): String =
        when (profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE).lowercase()) {
            CarTelemetryManager.SOURCE_AUTOAI -> CarTelemetryManager.SOURCE_AUTOAI
            CarTelemetryManager.SOURCE_ICAR -> CarTelemetryManager.SOURCE_ICAR
            CarTelemetryManager.SOURCE_TORQUE -> CarTelemetryManager.SOURCE_TORQUE
            else -> CarTelemetryManager.SOURCE_AUTO
        }

    private companion object {
        private const val TORQUE_PACKAGE = "org.prowl.torque"
    }
}
