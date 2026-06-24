package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.CanBusDiagnosticLogger
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.JancarBluetoothClient
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        // Debug: simula una llamada para previsualizar la phone card en Home sin que llame nadie.
        // Cada toque cicla: entrante -> en llamada -> oculta. Volver a Home para ver el resultado.
        tabBinding.btnPreviewPhoneCard.setOnClickListener {
            JancarBluetoothClient.previewCycleCallState()
            AlertUtils.show(context, "Phone card simulada — vuelve a Home para verla")
        }

        val autoStartEnabled = prefs.getBoolean(
            Prefs.Key.AUTO_START_CAN_LOG,
            Prefs.Default.AUTO_START_CAN_LOG
        )
        tabBinding.switchAutoStartCanLog.isChecked = autoStartEnabled
        tabBinding.switchAutoStartCanLog.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.Key.AUTO_START_CAN_LOG, isChecked).apply()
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
        val snapshot = LauncherDiagnostics.collect(context, prefs, profilePrefs, forceFresh = true)
        return buildString {
            append(LauncherDiagnostics.buildReport(snapshot, profilePrefs))
            appendLine()
            appendLine("[export]")
            appendLine("destination=${CanBusDiagnosticLogger.exportDestinationLabel(context)}")
        }
    }

    companion object {
        private const val DISABLED_ALPHA = 0.45f
        private const val ENABLED_ALPHA = 1f
    }
}
