package com.ruben.launcherruby.core.diagnostics.recording

import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Single reactive recording status projection across CAN, OBD, Performance, FPS, and combined sessions. */
internal data class DiagnosticRecordingStatus(
    val canActive: Boolean = false,
    val canFileName: String? = null,
    val canExportStatus: String? = null,
    val canAccepting: Boolean = false,
    val canRetryingExports: Boolean = false,
    val obdSessionId: String? = null,
    val perfActive: Boolean = false,
    val perfExporting: Boolean = false,
    val fpsActive: Boolean = false,
    val fpsExporting: Boolean = false,
    val combined: CombinedRecordingCoordinator.State = CombinedRecordingCoordinator.State(),
    val transitionBusy: Boolean = false,
    val obdLinkInterrupted: Boolean = false
) {
    val obdActive: Boolean get() = obdSessionId != null
    val canClosing: Boolean get() = canActive && !canAccepting
    val running: Boolean get() = canActive || obdActive || perfActive || fpsActive || combined.owned || transitionBusy
    val busy: Boolean
        get() = combined.busy || transitionBusy || canClosing || canRetryingExports || perfExporting || fpsExporting
    val canStartNew: Boolean get() = !running && !busy && !canAccepting
    val canStop: Boolean
        get() = running && combined.phase != CombinedRecordingCoordinator.Phase.STOPPING && !transitionBusy
    val canRetryExports: Boolean get() = !running && !canRetryingExports
    val combinedPhase: CombinedRecordingCoordinator.Phase?
        get() = combined.phase.takeUnless { it == CombinedRecordingCoordinator.Phase.IDLE }
    val recordingSources: Set<DiagnosticSource>
        get() = combined.takeIf { it.owned }?.session?.sources.orEmpty()
    val activeLabel: String?
        get() = combined.session?.sources?.takeIf { combined.owned }?.let(CombinedDiagnosticRecording::formatSources)
            ?: when {
                fpsActive -> "FPS"
                perfActive -> DiagnosticSource.PERFORMANCE.label
                canActive && obdActive -> CombinedDiagnosticRecording.formatSources(setOf(DiagnosticSource.CAN, DiagnosticSource.OBD))
                obdActive -> DiagnosticSource.OBD.label
                canActive -> DiagnosticSource.CAN.label
                else -> null
            }
}

internal object DiagnosticRecordingState {
    private val mutableStatus = MutableStateFlow(DiagnosticRecordingStatus())
    val status: StateFlow<DiagnosticRecordingStatus> = mutableStatus.asStateFlow()

    fun current(): DiagnosticRecordingStatus = snapshot().also { mutableStatus.value = it }

    fun refresh() {
        mutableStatus.value = snapshot()
    }

    private fun snapshot(): DiagnosticRecordingStatus {
        val can = CanBusDiagnosticLogger.state.value
        return DiagnosticRecordingStatus(
            canActive = can.active,
            canFileName = can.fileName,
            canExportStatus = can.exportStatus,
            canAccepting = CanBusDiagnosticLogger.isAcceptingEvents,
            canRetryingExports = CanBusDiagnosticLogger.isRetryingPendingExports,
            obdSessionId = ObdDiagnosticRecording.sessionId,
            perfActive = PerfProbe.isActive,
            perfExporting = PerfProbe.isExporting,
            fpsActive = FrameMetricsLogger.isActive,
            fpsExporting = FrameMetricsLogger.isExporting,
            combined = CombinedDiagnosticRecording.state.value,
            transitionBusy = DiagnosticRecordingTransitions.isBusy,
            obdLinkInterrupted = ObdDiagnosticRecording.linkInterrupted
        )
    }
}
