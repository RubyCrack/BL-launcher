package com.ruben.launcherruby.core.diagnostics.recording

import android.content.Context
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording
import com.ruben.launcherruby.ui.common.AlertUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException

/** Application-owned transitions survive Activity recreation without retaining its views. */
internal object DiagnosticRecordingTransitions {
    private var coordinator: RecordingTransitionCoordinator? = null
    private val mutableState = MutableStateFlow(RecordingTransitionCoordinator.State())
    val state = mutableState.asStateFlow()
    val isBusy: Boolean get() = state.value.busy
    private fun createCoordinator(application: Context) = RecordingTransitionCoordinator(object : RecordingTransitionCoordinator.Port {
        override fun snapshot() = RecordingTransitionCoordinator.Snapshot(
            canAccepting = CanBusDiagnosticLogger.isAcceptingEvents,
            canClosing = CanBusDiagnosticLogger.state.value.active && !CanBusDiagnosticLogger.isAcceptingEvents,
            canToken = CanBusDiagnosticLogger.activeSessionToken,
            performanceActive = PerfProbe.isActive,
            fpsActive = FrameMetricsLogger.isActive,
            exporting = PerfProbe.isExporting || FrameMetricsLogger.isExporting,
            combinedId = CombinedDiagnosticRecording.state.value.takeIf { it.owned }?.session?.id,
            combinedStopping = CombinedDiagnosticRecording.state.value.phase == CombinedRecordingCoordinator.Phase.STOPPING,
            performanceId = PerfProbe.activeRecordingContext?.id,
            fpsId = FrameMetricsLogger.activeRecordingId,
            obdSessionId = ObdDiagnosticRecording.sessionId
        )

        override fun stopCan(target: RecordingTransitionCoordinator.Target, complete: (Boolean) -> Unit) {
            when (target) {
                RecordingTransitionCoordinator.Target.PERFORMANCE -> CanBusDiagnosticLogger.stopSession(silent = true, reason = "performance_handoff", onExport = complete)
                RecordingTransitionCoordinator.Target.FPS -> CanBusDiagnosticLogger.stopSession(silent = true, reason = "fps_handoff", onExport = complete)
                RecordingTransitionCoordinator.Target.STOP_COMBINED, RecordingTransitionCoordinator.Target.STOP_ALL -> error("Combined stop has its own coordinator")
            }
        }

        override fun start(target: RecordingTransitionCoordinator.Target): Boolean {
            return when (target) {
                RecordingTransitionCoordinator.Target.PERFORMANCE -> PerfProbe.start(application)
                RecordingTransitionCoordinator.Target.FPS -> { FrameMetricsLogger.start(application); FrameMetricsLogger.isActive }
                RecordingTransitionCoordinator.Target.STOP_COMBINED, RecordingTransitionCoordinator.Target.STOP_ALL -> false
            }
        }

        override fun stopCombined() { CombinedDiagnosticRecording.stop() }
        override fun stopAll() {
            if (CombinedDiagnosticRecording.ownsSession) {
                CombinedDiagnosticRecording.stop()
            } else {
                PerfProbe.mark("STOP_REQUEST origin=recording_transition_stop_all")
                PerfProbe.stop(application)
                FrameMetricsLogger.stop(application)
                CanBusDiagnosticLogger.stopSession(reason = "user_stop")
                ObdDiagnosticRecording.sessionId?.let { ObdDiagnosticRecording.stop(application, it) {} }
            }
        }
        override fun permissionDenied(target: RecordingTransitionCoordinator.Target) {
            AlertUtils.show(application, if (target == RecordingTransitionCoordinator.Target.STOP_COMBINED || target == RecordingTransitionCoordinator.Target.STOP_ALL)
                "Registro activo: concede permiso o elige una carpeta para guardar"
            else "No se pudo guardar el registro. Usa Elegir carpeta para guardar.")
        }

        override fun completed(target: RecordingTransitionCoordinator.Target, saved: Boolean, started: Boolean) {
            val message = when {
                !started -> if (saved) "CAN guardado — no se inició otro registro" else "CAN con error al guardar — no se inició otro registro"
                target == RecordingTransitionCoordinator.Target.PERFORMANCE -> if (saved) "CAN guardado — registro Performance iniciado" else "CAN con error al guardar — registro Performance iniciado"
                else -> if (saved) "CAN guardado — midiendo FPS por apartado" else "CAN con error al guardar — midiendo FPS"
            }
            AlertUtils.show(application, message)
        }
    }, onState = { next ->
        if (!next.busy) coordinator = null
        mutableState.value = next
        DiagnosticRecordingState.refresh()
    })

    suspend fun request(context: Context, target: RecordingTransitionCoordinator.Target): RecordingTransitionCoordinator.Result {
        if (isBusy) return RecordingTransitionCoordinator.Result.IGNORED
        val application = context.applicationContext
        val operation = createCoordinator(application)
        coordinator = operation
        // Reserve the current recording before suspending, so repeated taps cannot change its owner.
        val result = operation.request(target, needsPermission = true)
        if (result == RecordingTransitionCoordinator.Result.IGNORED) {
            coordinator = null
            return result
        }
        try {
            val needsPermission = DiagnosticLogStorage.requiresLegacyWritePermission(application)
            if (coordinator !== operation || operation.state.phase != RecordingTransitionCoordinator.Phase.AWAITING_PERMISSION) {
                return RecordingTransitionCoordinator.Result.IGNORED
            }
            if (needsPermission) return RecordingTransitionCoordinator.Result.REQUEST_PERMISSION
            operation.permissionResult(true)
            return RecordingTransitionCoordinator.Result.STARTED
        } catch (error: Throwable) {
            if (coordinator === operation) cancel()
            if (error is CancellationException) throw error
            return RecordingTransitionCoordinator.Result.IGNORED
        }
    }

    fun permissionResult(granted: Boolean) { coordinator?.permissionResult(granted) }
    fun cancel() { coordinator?.cancel() }
    fun cancelIfAwaitingPermission() {
        if (state.value.phase == RecordingTransitionCoordinator.Phase.AWAITING_PERMISSION) cancel()
    }
}
