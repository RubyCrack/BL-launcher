package com.ruben.launcherruby.core.diagnostics.recording

import android.content.Context
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording
import com.ruben.launcherruby.ui.common.AlertUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App-scoped combined recording; retains only application context, never a view/Activity. */
internal object CombinedDiagnosticRecording {
    private var appContext: Context? = null
    private val mutableState = MutableStateFlow(CombinedRecordingCoordinator.State())
    val state = mutableState.asStateFlow()
    val ownsSession: Boolean get() = state.value.owned
    private val coordinator: CombinedRecordingCoordinator = CombinedRecordingCoordinator(
        newSession = { sources -> DiagnosticSessionContext.create(DiagnosticSessionContext.Mode.COMBINED, sources) },
        startSource = { source, session, ready ->
            val context = requireNotNull(appContext)
            when (source) {
                DiagnosticSource.CAN -> CanBusDiagnosticLogger.startSession(
                    context, silent = true, recording = session, onStarted = ready,
                    onFailure = { coordinatorFailure(session.id, source) }
                )
                DiagnosticSource.OBD -> ObdDiagnosticRecording.start(context, session, ready) {
                    coordinatorFailure(session.id, source)
                }
                DiagnosticSource.PERFORMANCE -> PerfProbe.start(context, session).also { if (it) ready(true) }
            }
        },
        stopSource = { source, session, result ->
            val context = requireNotNull(appContext)
            when (source) {
                DiagnosticSource.CAN -> {
                    if (CanBusDiagnosticLogger.activeRecordingContext?.id == session.id) {
                        CanBusDiagnosticLogger.stopSession(silent = true, onExport = result, reason = "combined_stop")
                    } else result(false)
                }
                DiagnosticSource.OBD -> ObdDiagnosticRecording.stop(context, session.id, result)
                DiagnosticSource.PERFORMANCE -> {
                    if (PerfProbe.activeRecordingContext?.id == session.id) {
                        PerfProbe.mark("STOP_REQUEST origin=combined_recording")
                        PerfProbe.stop(context, result)
                    } else result(false)
                }
            }
        },
        onState = { next ->
            val previous = mutableState.value
            mutableState.value = next
            DiagnosticRecordingState.refresh()
            if (previous.phase == CombinedRecordingCoordinator.Phase.STOPPING && !next.owned) {
                AlertUtils.show(appContext, resultLabel(next))
            }
        }
    )

    fun isBusy(): Boolean = DiagnosticRecordingState.current().busy

    fun activeRecordingLabel(): String? = DiagnosticRecordingState.current().activeLabel

    fun formatSources(sources: Set<DiagnosticSource>): String = DiagnosticSource.entries
        .filter(sources::contains).joinToString(" + ") { it.label }

    fun start(context: Context, sources: Set<DiagnosticSource> = DiagnosticSessionContext.Mode.COMBINED.defaultSources): Boolean {
        val current = DiagnosticRecordingState.current()
        if (current.busy) {
            AlertUtils.show(context, "Espera a que termine la operación de registro actual")
            return false
        }
        if (current.activeLabel != null || current.combined.owned || current.canAccepting) {
            AlertUtils.show(context, "Detén el registro actual antes de iniciar otro")
            return false
        }
        if (DiagnosticSource.OBD in sources && !obdAvailable(context)) {
            AlertUtils.show(context, "Activa OBD y configura un adaptador en Ajustes")
            return false
        }
        appContext = context.applicationContext
        return coordinator.start(sources)
    }

    fun obdAvailable(context: Context): Boolean = ObdDashboardTelemetry.hasConfiguredAdapter(
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    )

    private fun coordinatorFailure(sessionId: String, source: DiagnosticSource) { coordinator.fail(sessionId, source) }

    fun clearCompletedResult() { coordinator.clearCompletedResult() }

    fun stop(): Boolean = coordinator.stop()

    fun resultLabel(state: CombinedRecordingCoordinator.State): String {
        val results = state.saved.map { (source, saved) ->
            "${source.label}: ${if (saved) "guardado" else "sin exportación verificada"}"
        }
        return (listOfNotNull(state.error) + results).joinToString(" — ")
    }
}
