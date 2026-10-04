package com.ruben.launcherruby.core.diagnostics.recording

import android.content.Context
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.common.AlertUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Application-owned transitions survive Activity recreation without retaining its views. */
internal object DiagnosticRecordingTransitions {
    private var appContext: Context? = null
    private val mutableState = MutableStateFlow(RecordingTransitionCoordinator.State())
    val state = mutableState.asStateFlow()
    val isBusy: Boolean get() = state.value.busy
    private val coordinator = RecordingTransitionCoordinator(object : RecordingTransitionCoordinator.Port {
        override fun snapshot() = RecordingTransitionCoordinator.Snapshot(
            canAccepting = CanBusDiagnosticLogger.isAcceptingEvents,
            canClosing = CanBusDiagnosticLogger.state.value.active && !CanBusDiagnosticLogger.isAcceptingEvents,
            canToken = CanBusDiagnosticLogger.activeSessionToken,
            performanceActive = PerfProbe.isActive,
            fpsActive = FrameMetricsLogger.isActive,
            exporting = PerfProbe.isExporting || FrameMetricsLogger.isExporting,
            combinedId = CombinedDiagnosticRecording.state.value.takeIf { it.owned }?.session?.id,
            combinedStopping = CombinedDiagnosticRecording.state.value.phase == CombinedRecordingCoordinator.Phase.STOPPING
        )

        override fun stopCan(target: RecordingTransitionCoordinator.Target, complete: (Boolean) -> Unit) {
            when (target) {
                RecordingTransitionCoordinator.Target.PERFORMANCE -> CanBusDiagnosticLogger.stopSession(silent = true, reason = "performance_handoff", onExport = complete)
                RecordingTransitionCoordinator.Target.FPS -> CanBusDiagnosticLogger.stopSession(silent = true, reason = "fps_handoff", onExport = complete)
                RecordingTransitionCoordinator.Target.STOP_COMBINED -> error("Combined stop has its own coordinator")
            }
        }

        override fun start(target: RecordingTransitionCoordinator.Target): Boolean {
            val context = requireNotNull(appContext)
            return when (target) {
                RecordingTransitionCoordinator.Target.PERFORMANCE -> PerfProbe.start(context)
                RecordingTransitionCoordinator.Target.FPS -> { FrameMetricsLogger.start(context); FrameMetricsLogger.isActive }
                RecordingTransitionCoordinator.Target.STOP_COMBINED -> false
            }
        }

        override fun stopCombined() { CombinedDiagnosticRecording.stop() }
        override fun permissionDenied(target: RecordingTransitionCoordinator.Target) {
            AlertUtils.show(appContext, if (target == RecordingTransitionCoordinator.Target.STOP_COMBINED)
                "Registro activo: concede permiso o elige una carpeta para guardar"
            else "No se pudo guardar el registro. Usa Elegir carpeta para guardar.")
        }

        override fun completed(target: RecordingTransitionCoordinator.Target, saved: Boolean, started: Boolean) {
            val message = when {
                !started -> if (saved) "CAN guardado — no se inició otro registro" else "CAN con error al guardar — no se inició otro registro"
                target == RecordingTransitionCoordinator.Target.PERFORMANCE -> if (saved) "CAN guardado — registro Performance iniciado" else "CAN con error al guardar — registro Performance iniciado"
                else -> if (saved) "CAN guardado — midiendo FPS por apartado" else "CAN con error al guardar — midiendo FPS"
            }
            AlertUtils.show(appContext, message)
        }
    }, onState = { mutableState.value = it })

    fun request(context: Context, target: RecordingTransitionCoordinator.Target): RecordingTransitionCoordinator.Result {
        appContext = context.applicationContext
        return coordinator.request(target, CanBusDiagnosticLogger.requiresLegacyWritePermission(requireNotNull(appContext)))
    }

    fun permissionResult(granted: Boolean) = coordinator.permissionResult(granted)
    fun cancel() = coordinator.cancel()

    fun stopPerformance(context: Context) {
        val application = context.applicationContext
        PerfProbe.stop(application) { saved ->
            AlertUtils.show(application, if (saved) "Performance guardado" else "No se pudo guardar Performance")
        }
    }
}
