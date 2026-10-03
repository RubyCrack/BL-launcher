package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.CombinedRecordingCoordinator
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.diagnostics.crash.LeakTraceStore
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class SettingsCanLogController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val requestStopWithPermission: () -> Unit,
    private val chooseFolder: () -> Unit,
    private val requestExportDiagnosticsWithPermission: () -> Unit,
    private val requestOemLogcatWithPermission: () -> Unit
) {

    fun bind(tabBinding: TabGeneralHealthBinding) {
        // Toggle de 3 estados (claude_proposal 2026-06-26): Ninguno → CAN → FPS → Ninguno.
        // El ciclo individual mantiene CAN y FPS EXCLUYENTES: el I/O de disco del CAN en streaming contaminaría la medición
        // de frames. Por eso el paso CAN→FPS PRIMERO para y guarda el CAN en la carpeta elegida y
        // SOLO cuando termina de exportar arranca el registro FPS: nunca solapan (ver handoffCanToFps).
        tabBinding.btnStartCanLog.setOnClickListener {
            when {
                CombinedDiagnosticRecording.ownsSession || PerfProbe.isActive -> requestStopWithPermission()
                CanBusDiagnosticLogger.isAcceptingEvents -> handoffCanToFps(tabBinding) // CAN → FPS
                FrameMetricsLogger.isActive -> requestStopWithPermission()              // FPS → Ninguno
                else -> {                                                               // Ninguno → CAN
                    CanBusDiagnosticLogger.startSession(context)
                    JancarCanBusClient.captureSnapshot()
                    JancarCarServiceClient.captureSnapshot()
                }
            }
            updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
        }
        tabBinding.btnStartCombinedLog.setOnClickListener {
            CombinedDiagnosticRecording.start(context)
            updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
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
        tabBinding.btnCaptureOemLogcat.setOnClickListener {
            if (CanBusDiagnosticLogger.requiresLegacyWritePermission(context)) {
                requestOemLogcatWithPermission()
            } else {
                captureOemLogcat()
            }
        }
        tabBinding.btnExportDiagnostics.setOnClickListener {
            // FIX-EXPORT-PERMISSION: en API 28 sin carpeta SAF, exportLegacy exige
            // WRITE_EXTERNAL_STORAGE. El botón de parar CAN ya pedía el permiso; este
            // exportaba directo y fallaba siempre con "Falta permiso de escritura".
            if (CanBusDiagnosticLogger.requiresLegacyWritePermission(context)) {
                requestExportDiagnosticsWithPermission()
            } else {
                exportDiagnostics()
            }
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

    /**
     * CAN → FPS sin solape: para y guarda el CAN en la carpeta elegida y arranca el registro FPS
     * SOLO cuando termina de exportar (callback en el hilo principal). Así el I/O del CAN nunca
     * coincide con la medición de frames. En API 28 sin carpeta SAF hace falta permiso de escritura;
     * en ese caso se delega en la parada con permiso y el FPS se arranca con otro toque.
     */
    private fun handoffCanToFps(tabBinding: TabGeneralHealthBinding) {
        if (CanBusDiagnosticLogger.requiresLegacyWritePermission(context)) {
            requestStopWithPermission()
            return
        }
        CanBusDiagnosticLogger.stopSession(silent = true, reason = "fps_handoff", onExport = { ok ->
            FrameMetricsLogger.start(context)
            updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
            AlertUtils.show(
                context,
                if (ok) "CAN guardado — midiendo FPS por apartado" else "CAN con error al guardar — midiendo FPS"
            )
        })
    }

    fun updateCanLogState(
        tabBinding: TabGeneralHealthBinding,
        state: CanBusDiagnosticLogger.SessionState
    ) {
        val fpsActive = FrameMetricsLogger.isActive
        val combined = CombinedDiagnosticRecording.state.value
        val perfActive = PerfProbe.isActive
        val running = state.active || fpsActive || perfActive || combined.owned
        val canClosing = state.active && !CanBusDiagnosticLogger.isAcceptingEvents
        tabBinding.rowCanLogValue.text = when {
            combined.owned -> when (combined.phase) {
                CombinedRecordingCoordinator.Phase.STARTING -> "CAN + rendimiento: iniciando…"
                CombinedRecordingCoordinator.Phase.STOPPING -> "CAN + rendimiento: guardando ambos archivos…"
                else -> "CAN + rendimiento activo — detener guarda ambos archivos"
            }
            combined.session != null && !running -> CombinedDiagnosticRecording.resultLabel(combined)
            perfActive -> "Registro de rendimiento activo — detener para guardar"
            state.active -> "Registro CAN: ${state.fileName ?: "activo"} — toca para pasar a FPS"
            fpsActive -> "Registro FPS: midiendo frames por apartado — toca para parar"
            else -> state.exportStatus ?: "Registro detenido — toca para empezar CAN"
        }
        // El modo combinado conserva su dueño hasta que terminan ambos exportadores.
        tabBinding.btnStartCanLog.alpha = if (combined.owned || canClosing || PerfProbe.isExporting || FrameMetricsLogger.isExporting) DISABLED_ALPHA else ENABLED_ALPHA
        tabBinding.btnStartCanLog.isEnabled = !combined.owned && !canClosing && !PerfProbe.isExporting && !FrameMetricsLogger.isExporting
        tabBinding.btnStartCombinedLog.isEnabled = !running && !CanBusDiagnosticLogger.isAcceptingEvents && !PerfProbe.isExporting && !FrameMetricsLogger.isExporting
        tabBinding.btnStartCombinedLog.alpha = if (tabBinding.btnStartCombinedLog.isEnabled) ENABLED_ALPHA else DISABLED_ALPHA
        tabBinding.btnStopCanLog.alpha = if (running) ENABLED_ALPHA else DISABLED_ALPHA
        tabBinding.btnStopCanLog.isEnabled = running && combined.phase != CombinedRecordingCoordinator.Phase.STOPPING
        tabBinding.rowCanLogDestination.text =
            "Destino: ${CanBusDiagnosticLogger.exportDestinationLabel(context)}"
    }

    /** Público: SettingsActivity lo relanza tras conceder el permiso de escritura. */
    fun exportDiagnostics() {
        lifecycleScope.launch {
            AlertUtils.show(context, "Preparando diagnóstico…")
            val status = runCatching {
                val content = withContext(DispatcherProvider.io) { buildDiagnosticSnapshot() }
                withContext(DispatcherProvider.io) {
                    // Los leaks de LeakCanary se adjuntan en IO (lectura de disco).
                    val report = content + LeakTraceStore.buildReportSection(context)
                    CanBusDiagnosticLogger.exportDiagnosticSnapshot(context, report)
                }
            }.getOrElse { error ->
                "Error al preparar diagnóstico: ${error.message ?: error.javaClass.simpleName}"
            }
            AlertUtils.show(context, status)
        }
    }

    /** Público: SettingsActivity lo relanza tras conceder permiso de escritura. */
    fun captureOemLogcat() {
        lifecycleScope.launch {
            val status = runCatching {
                val file = withContext(DispatcherProvider.io) { createOemLogcatFile() }
                AlertUtils.show(context, "Capturando logcat OEM…")
                val started = startOemLogcat(file.absolutePath)
                if (!started) return@runCatching "JancarSystem no aceptó la captura logcat"
                delay(OEM_LOGCAT_CAPTURE_MS)
                val stopped = stopOemLogcat()
                delay(OEM_LOGCAT_FLUSH_WAIT_MS)
                withContext(DispatcherProvider.io) {
                    exportOemLogcat(file, stopped)
                }
            }.getOrElse { error ->
                "Error logcat OEM: ${error.message ?: error.javaClass.simpleName}"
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

    private fun createOemLogcatFile(): File {
        val dir = File(context.filesDir, OEM_LOGCAT_DIR).apply { mkdirs() }
        return File(dir, "oem_logcat_${LocalDateTime.now().format(FILE_DATE_FORMAT)}.txt")
    }

    private suspend fun startOemLogcat(path: String): Boolean = suspendCoroutine { continuation ->
        JancarSystemClient.startLogcat(path) { ok -> continuation.resume(ok) }
    }

    private suspend fun stopOemLogcat(): Boolean = suspendCoroutine { continuation ->
        JancarSystemClient.stopLogcat { ok -> continuation.resume(ok) }
    }

    private fun exportOemLogcat(file: File, stopped: Boolean): String {
        if (!file.isFile || file.length() <= 0L) {
            return "Logcat OEM vacío (${if (stopped) "captura detenida" else "stop no aceptado"})"
        }
        val status = CanBusDiagnosticLogger.exportFileToDestination(context, file)
        return "Logcat OEM: $status"
    }

    companion object {
        private const val DISABLED_ALPHA = 0.45f
        private const val ENABLED_ALPHA = 1f
        private const val OEM_LOGCAT_DIR = "OemLogcat"
        private const val OEM_LOGCAT_CAPTURE_MS = 4_000L
        private const val OEM_LOGCAT_FLUSH_WAIT_MS = 500L
        private val FILE_DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    }
}
