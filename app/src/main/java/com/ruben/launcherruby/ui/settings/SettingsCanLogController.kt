package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions
import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.CombinedRecordingCoordinator
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.databinding.TabAdvancedLogsBinding
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.diagnostics.crash.LeakTraceStore
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticFileAllocator
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.hardware.jancar.system.OemCaptureResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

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
    private var destinationJob: Job? = null
    private var exportJob: Job? = null
    private var oemLogcatJob: Job? = null

    fun bind(tabBinding: TabAdvancedLogsBinding) {
        // Toggle de 3 estados (claude_proposal 2026-06-26): Ninguno → CAN → FPS → Ninguno.
        // El ciclo individual mantiene CAN y FPS EXCLUYENTES: el I/O de disco del CAN en streaming contaminaría la medición
        // de frames. Por eso el paso CAN→FPS PRIMERO para y guarda el CAN en la carpeta elegida y
        // SOLO cuando termina de exportar arranca el registro FPS: nunca solapan (ver handoffCanToFps).
        tabBinding.btnStartCanLog.setOnClickListener {
            if (DiagnosticRecordingTransitions.isBusy) return@setOnClickListener
            when {
                CombinedDiagnosticRecording.ownsSession || PerfProbe.isActive -> requestStopWithPermission()
                CanBusDiagnosticLogger.isAcceptingEvents -> handoffCanToFps() // CAN → FPS
                FrameMetricsLogger.isActive -> requestStopWithPermission()              // FPS → Ninguno
                else -> {                                                               // Ninguno → CAN
                    CanBusDiagnosticLogger.startSession(context)
                }
            }
            updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
        }
        tabBinding.btnStartCombinedLog.setOnClickListener {
            if (DiagnosticRecordingTransitions.isBusy) return@setOnClickListener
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
            DiagnosticLogStorage.useDefaultExportFolder(context)
            refreshExportDestination(tabBinding)
            updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
        }
        tabBinding.btnRetryCanExports.setOnClickListener {
            CanBusDiagnosticLogger.retryPendingExports(context)
        }
        tabBinding.btnCaptureOemLogcat.setOnClickListener {
            if (oemLogcatJob?.isActive == true) return@setOnClickListener
            oemLogcatJob = lifecycleScope.launch {
                if (DiagnosticLogStorage.requiresLegacyWritePermission(context)) {
                    requestOemLogcatWithPermission()
                } else {
                    runCaptureOemLogcat()
                }
            }
        }
        val autoStartEnabled = prefs.getBoolean(
            Prefs.Key.AUTO_START_CAN_LOG,
            Prefs.Default.AUTO_START_CAN_LOG
        )
        tabBinding.switchAutoStartCanLog.setOnCheckedChangeListener(null)
        tabBinding.switchAutoStartCanLog.isChecked = autoStartEnabled
        tabBinding.switchAutoStartCanLog.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.Key.AUTO_START_CAN_LOG, isChecked).apply()
        }

        updateCanLogState(tabBinding, CanBusDiagnosticLogger.state.value)
    }

    fun bindDiagnostics(tabBinding: TabAdvancedDiagnosticsBinding) {
        tabBinding.btnExportDiagnostics.setOnClickListener {
            if (exportJob?.isActive == true) return@setOnClickListener
            exportJob = lifecycleScope.launch {
                // FIX-EXPORT-PERMISSION: en API 28 sin carpeta SAF, exportLegacy exige
                // WRITE_EXTERNAL_STORAGE. El botón de parar CAN ya pedía el permiso; este
                // exportaba directo y fallaba siempre con "Falta permiso de escritura".
                if (DiagnosticLogStorage.requiresLegacyWritePermission(context)) {
                    requestExportDiagnosticsWithPermission()
                } else {
                    runExportDiagnostics()
                }
            }
        }
        // Debug: simula una llamada para previsualizar la phone card en Home sin que llame nadie.
        // Cada toque cicla: entrante -> en llamada -> oculta. Volver a Home para ver el resultado.
        tabBinding.btnPreviewPhoneCard.setOnClickListener {
            JancarBluetoothClient.previewCycleCallState()
            AlertUtils.show(context, "Phone card simulada — vuelve a Home para verla")
        }

    }

    fun observe(tabBinding: TabAdvancedLogsBinding, owner: LifecycleOwner): Job = lifecycleScope.launch {
        try {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                refreshExportDestination(tabBinding)
                combine(
                    CanBusDiagnosticLogger.state,
                    CombinedDiagnosticRecording.state,
                    PerfProbe.exportState,
                    FrameMetricsLogger.exportState,
                    DiagnosticRecordingTransitions.state
                ) { can, _, _, _, _ -> can }.collect { updateCanLogState(tabBinding, it) }
            }
        } finally {
            destinationJob?.cancel()
            destinationJob = null
        }
    }

    /**
     * CAN → FPS sin solape: para y guarda el CAN en la carpeta elegida y arranca el registro FPS
     * SOLO cuando termina de exportar (callback en el hilo principal). Así el I/O del CAN nunca
     * coincide con la medición de frames. En API 28 sin carpeta SAF hace falta permiso de escritura;
     * en ese caso se delega en la parada con permiso y el FPS se arranca con otro toque.
     */
    private fun handoffCanToFps() {
        lifecycleScope.launch {
            if (DiagnosticRecordingTransitions.request(context, RecordingTransitionCoordinator.Target.FPS) ==
                RecordingTransitionCoordinator.Result.REQUEST_PERMISSION) {
                DiagnosticRecordingTransitions.cancel()
                requestStopWithPermission()
            }
        }
    }

    private fun refreshExportDestination(tabBinding: TabAdvancedLogsBinding) {
        destinationJob?.cancel()
        tabBinding.rowCanLogDestination.text = "Destino: comprobando carpeta…"
        val application = context.applicationContext
        destinationJob = lifecycleScope.launch {
            val label = try {
                DiagnosticLogStorage.withProviderIo { DiagnosticLogStorage.exportDestinationLabel(application) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.io.IOException) {
                "proveedor de archivos sin respuesta"
            }
            tabBinding.rowCanLogDestination.text = "Destino: $label"
        }
    }

    fun updateCanLogState(
        tabBinding: TabAdvancedLogsBinding,
        state: CanBusDiagnosticLogger.SessionState
    ) {
        val fpsActive = FrameMetricsLogger.isActive
        val combined = CombinedDiagnosticRecording.state.value
        val perfActive = PerfProbe.isActive
        val running = state.active || fpsActive || perfActive || combined.owned || DiagnosticRecordingTransitions.isBusy
        val canClosing = (state.active && !CanBusDiagnosticLogger.isAcceptingEvents) || DiagnosticRecordingTransitions.isBusy
        val retryingCanExports = CanBusDiagnosticLogger.isRetryingPendingExports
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
        tabBinding.btnStartCanLog.alpha = if (combined.owned || canClosing || retryingCanExports || PerfProbe.isExporting || FrameMetricsLogger.isExporting) DISABLED_ALPHA else ENABLED_ALPHA
        tabBinding.btnStartCanLog.isEnabled = !combined.owned && !canClosing && !retryingCanExports && !PerfProbe.isExporting && !FrameMetricsLogger.isExporting
        tabBinding.btnStartCombinedLog.isEnabled = !running && !canClosing && !retryingCanExports && !CanBusDiagnosticLogger.isAcceptingEvents && !PerfProbe.isExporting && !FrameMetricsLogger.isExporting
        tabBinding.btnStartCombinedLog.alpha = if (tabBinding.btnStartCombinedLog.isEnabled) ENABLED_ALPHA else DISABLED_ALPHA
        tabBinding.btnRetryCanExports.isEnabled = !running && !retryingCanExports
        tabBinding.btnRetryCanExports.alpha = if (tabBinding.btnRetryCanExports.isEnabled) ENABLED_ALPHA else DISABLED_ALPHA
        tabBinding.btnStopCanLog.alpha = if (running) ENABLED_ALPHA else DISABLED_ALPHA
        tabBinding.btnStopCanLog.isEnabled = running && combined.phase != CombinedRecordingCoordinator.Phase.STOPPING
    }

    /** Público: SettingsActivity lo relanza tras conceder el permiso de escritura. */
    fun exportDiagnostics() {
        if (exportJob?.isActive == true) return
        exportJob = lifecycleScope.launch { runExportDiagnostics() }
    }

    private suspend fun runExportDiagnostics() {
        AlertUtils.show(context, "Preparando diagnóstico…")
        val status = runCatching {
            val content = DiagnosticLogStorage.withProviderIo { buildDiagnosticSnapshot() }
            DiagnosticLogStorage.withProviderIo {
                // Los leaks de LeakCanary se adjuntan en IO (lectura de disco).
                val report = content + LeakTraceStore.buildReportSection(context)
                CanBusDiagnosticLogger.exportDiagnosticSnapshot(context, report)
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            "Error al preparar diagnóstico: ${error.message ?: error.javaClass.simpleName}"
        }
        AlertUtils.show(context, status)
    }

    /** Público: SettingsActivity lo relanza tras conceder permiso de escritura. */
    fun captureOemLogcat() {
        if (oemLogcatJob?.isActive == true) return
        oemLogcatJob = lifecycleScope.launch { runCaptureOemLogcat() }
    }

    private suspend fun runCaptureOemLogcat() {
        var file: File? = null
        var accepted = false
        var startUncertain = false
        val applicationContext = context.applicationContext
        val status = try {
            lateinit var exportStatus: String
            when (JancarSystemClient.captureLogcat(
                OEM_LOGCAT_CAPTURE_MS,
                preparePath = {
                    withContext(DispatcherProvider.storage) {
                        createOemLogcatFile().also { file = it }.absolutePath
                    }
                },
                onStartAccepted = { accepted = true },
                onStartUncertain = { startUncertain = true },
                onLateStartRejected = {
                    deleteEmptyLogcat(file)
                },
                onStarted = {
                    AlertUtils.show(context, "Capturando logcat OEM…")
                },
                afterLateStop = { stopped ->
                    delay(OEM_LOGCAT_FLUSH_WAIT_MS)
                    DiagnosticLogStorage.withProviderIo {
                        exportOemLogcatFile(applicationContext, checkNotNull(file), stopped)
                    }
                },
                afterStop = { stopped ->
                    delay(OEM_LOGCAT_FLUSH_WAIT_MS)
                    exportStatus = DiagnosticLogStorage.withProviderIo {
                        exportOemLogcatFile(applicationContext, checkNotNull(file), stopped)
                    }
                }
            )) {
                OemCaptureResult.BUSY -> "Captura logcat OEM ya en curso"
                OemCaptureResult.REJECTED -> "JancarSystem no aceptó la captura logcat"
                OemCaptureResult.START_TIMED_OUT -> "JancarSystem tardó en responder; se detendrá si START se acepta más tarde"
                OemCaptureResult.STOPPED, OemCaptureResult.STOP_FAILED, OemCaptureResult.INTERRUPTED -> exportStatus
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            "Error logcat OEM: ${error.message ?: error.javaClass.simpleName}"
        } finally {
            val unacceptedFile = file
            if (!accepted && !startUncertain && unacceptedFile != null) {
                withContext(NonCancellable + DispatcherProvider.storage) {
                    deleteEmptyLogcat(unacceptedFile)
                }
            }
        }
        AlertUtils.show(context, status)
    }

    private fun buildDiagnosticSnapshot(): String {
        val snapshot = LauncherDiagnostics.collect(context, prefs, profilePrefs, forceFresh = true)
        return buildString {
            append(LauncherDiagnostics.buildReport(snapshot, profilePrefs))
            appendLine()
            appendLine("[export]")
            appendLine("destination=${DiagnosticLogStorage.exportDestinationLabel(context)}")
        }
    }

    private fun createOemLogcatFile(): File {
        return DiagnosticFileAllocator.createNewFile(
            directory = File(context.filesDir, OEM_LOGCAT_DIR),
            prefix = "oem_logcat_${LocalDateTime.now().format(FILE_DATE_FORMAT)}"
        )
    }

    private fun deleteEmptyLogcat(file: File?) {
        if (file != null && file.isFile && file.length() == 0L && !file.delete() && file.exists()) {
            android.util.Log.w("SettingsCanLog", "No se pudo borrar ${file.name}")
        }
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

internal fun exportOemLogcatFile(context: Context, file: File, result: OemCaptureResult): String {
    val status = when (result) {
        OemCaptureResult.INTERRUPTED -> "captura interrumpida"
        OemCaptureResult.STOP_FAILED -> "detención sin confirmar"
        else -> "captura detenida"
    }
    if (!file.isFile || file.length() <= 0L) {
        return "Logcat OEM vacío ($status)"
    }
    val exported = DiagnosticLogStorage.export(context, file)
    file.parentFile?.let { dir ->
        DiagnosticLogStorage.pruneAuxiliaryLogs(dir, "oem_logcat_", file.name)
    }
    return if (result == OemCaptureResult.STOPPED) "Logcat OEM: ${exported.message}"
    else "Logcat OEM ($status): ${exported.message}"
}
