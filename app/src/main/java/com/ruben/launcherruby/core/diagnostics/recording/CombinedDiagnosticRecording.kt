package com.ruben.launcherruby.core.diagnostics.recording

import android.content.Context
import android.os.SystemClock
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.common.AlertUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** App-scoped combined recording; retains only application context, never a view/Activity. */
internal object CombinedDiagnosticRecording {
    private var appContext: Context? = null
    private val mutableState = MutableStateFlow(CombinedRecordingCoordinator.State())
    val state = mutableState.asStateFlow()
    val ownsSession: Boolean get() = state.value.owned
    private val coordinator: CombinedRecordingCoordinator = CombinedRecordingCoordinator(
        newSession = {
            DiagnosticSessionContext(
                "${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))}_${UUID.randomUUID().toString().take(8)}",
                SystemClock.elapsedRealtime(), DiagnosticSessionContext.Mode.COMBINED
            )
        },
        startPerformance = { session -> PerfProbe.start(requireNotNull(appContext), session) },
        startCan = { session, ready ->
            CanBusDiagnosticLogger.startSession(requireNotNull(appContext), silent = true,
                recording = session, onStarted = ready, onFailure = { onCanFailure(session.id) })
        },
        stopPerformance = { session, result ->
            if (PerfProbe.activeRecordingContext?.id == session.id) {
                PerfProbe.mark("STOP_REQUEST origin=combined_recording")
                PerfProbe.stop(requireNotNull(appContext), result)
            }
            else result(false)
        },
        stopCan = { session, result ->
            if (CanBusDiagnosticLogger.activeRecordingContext?.id == session.id) {
                CanBusDiagnosticLogger.stopSession(silent = true, onExport = result, reason = "combined_stop")
            } else result(false)
        },
        onState = { next ->
            val previous = mutableState.value
            mutableState.value = next
            if (previous.phase == CombinedRecordingCoordinator.Phase.STOPPING && !next.owned) {
                AlertUtils.show(appContext, resultLabel(next))
            }
        }
    )

    fun start(context: Context): Boolean {
        if (ownsSession || DiagnosticRecordingTransitions.isBusy) return false
        if (CanBusDiagnosticLogger.isAcceptingEvents || CanBusDiagnosticLogger.state.value.active || PerfProbe.isActive || FrameMetricsLogger.isActive || PerfProbe.isExporting || FrameMetricsLogger.isExporting) {
            AlertUtils.show(context, "Detén el registro actual antes de iniciar CAN + rendimiento")
            return false
        }
        appContext = context.applicationContext
        return coordinator.start()
    }

    private fun onCanFailure(sessionId: String) { coordinator.fail(sessionId) }

    fun clearCompletedResult() { coordinator.clearCompletedResult() }

    fun stop(): Boolean = coordinator.stop()

    fun resultLabel(state: CombinedRecordingCoordinator.State): String {
        val can = if (state.canSaved == true) "guardado" else "error al guardar"
        val performance = if (state.performanceSaved == true) "guardado" else "error al guardar"
        return listOfNotNull(state.error, "CAN: $can", "Rendimiento: $performance").joinToString(" — ")
    }
}
