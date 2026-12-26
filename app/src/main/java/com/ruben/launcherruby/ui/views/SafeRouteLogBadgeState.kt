package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.diagnostics.recording.CombinedRecordingCoordinator
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingStatus
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSource

internal data class SafeRouteLogBadgeState(
    val label: String,
    val description: String,
    val actionDescription: String,
    val tone: Tone
) {
    enum class Tone { Active, Can, Idle }

    companion object {
        private val STOPPING = SafeRouteLogBadgeState(
            label = "GUARDANDO",
            description = "guardando ambos registros CAN y rendimiento",
            actionDescription = "esperar al guardado de ambos registros",
            tone = Tone.Active
        )
        private val STARTING = SafeRouteLogBadgeState(
            label = "CAN + PERF",
            description = "iniciando registro CAN y rendimiento",
            actionDescription = "detener y guardar ambos registros",
            tone = Tone.Active
        )
        private val RECORDING = SafeRouteLogBadgeState(
            label = "CAN + PERF",
            description = "registro CAN y rendimiento activo",
            actionDescription = "detener y guardar ambos registros",
            tone = Tone.Active
        )
        private val PERF_ONLY = SafeRouteLogBadgeState(
            label = "REC ● PERF",
            description = "registro de rendimiento activo, CAN apagado",
            actionDescription = "detener el registro de rendimiento",
            tone = Tone.Active
        )
        private val FPS_ONLY = SafeRouteLogBadgeState(
            label = "FPS REC",
            description = "registro de FPS por apartado activo",
            actionDescription = "detener y guardar el registro FPS",
            tone = Tone.Active
        )
        private val OBD_ONLY = SafeRouteLogBadgeState(
            label = "OBD REC",
            description = "registro OBD activo",
            actionDescription = "detener y guardar el registro OBD",
            tone = Tone.Active
        )
        private val CAN_ONLY = SafeRouteLogBadgeState(
            label = "CAN REC",
            description = "registro CAN activo, rendimiento apagado",
            actionDescription = "detener y guardar el registro CAN",
            tone = Tone.Can
        )
        internal val IDLE = SafeRouteLogBadgeState(
            label = "REGISTROS",
            description = "registros apagados",
            actionDescription = "elegir fuentes de registro",
            tone = Tone.Idle
        )

        fun resolve(status: DiagnosticRecordingStatus): SafeRouteLogBadgeState = when {
            status.obdLinkInterrupted && status.canStop &&
                (status.combinedPhase == null || status.combinedPhase == CombinedRecordingCoordinator.Phase.RECORDING) ->
                OBD_ONLY.copy(
                    label = "OBD SIN DATOS",
                    description = "grabando ${status.activeLabel}, OBD sin conexión",
                    actionDescription = "detener y guardar"
                )
            status.recordingSources.isNotEmpty() || status.combinedPhase != null ||
                status.perfActive || status.fpsActive || status.canActive ->
                resolve(
                    canLogActive = status.canActive,
                    perfLogActive = status.perfActive,
                    fpsLogActive = status.fpsActive,
                    combinedPhase = status.combinedPhase,
                    sources = status.recordingSources
                )
            status.obdActive -> OBD_ONLY
            else -> IDLE
        }

        fun resolve(
            canLogActive: Boolean,
            perfLogActive: Boolean,
            fpsLogActive: Boolean,
            combinedPhase: CombinedRecordingCoordinator.Phase? = null,
            sources: Set<DiagnosticSource> = emptySet()
        ): SafeRouteLogBadgeState = when {
            sources.isNotEmpty() -> {
                val ordered = DiagnosticSource.entries.filter(sources::contains)
                val labels = ordered.joinToString(" + ") { if (it == DiagnosticSource.PERFORMANCE) "PERF" else it.label }
                val singleCan = ordered.singleOrNull() == DiagnosticSource.CAN
                SafeRouteLogBadgeState(
                    label = when (combinedPhase) {
                        CombinedRecordingCoordinator.Phase.STOPPING -> "GUARDANDO"
                        CombinedRecordingCoordinator.Phase.STARTING -> "INICIANDO"
                        else -> if (ordered.size == DiagnosticSource.entries.size) "TODOS REC" else labels
                    },
                    description = when (combinedPhase) {
                        CombinedRecordingCoordinator.Phase.STOPPING -> "guardando $labels"
                        CombinedRecordingCoordinator.Phase.STARTING -> "iniciando $labels"
                        else -> "registro activo: $labels"
                    },
                    actionDescription = if (combinedPhase == CombinedRecordingCoordinator.Phase.RECORDING || combinedPhase == null) {
                        "detener y guardar"
                    } else {
                        "esperar"
                    },
                    tone = if (singleCan && combinedPhase == CombinedRecordingCoordinator.Phase.RECORDING) Tone.Can else Tone.Active
                )
            }
            combinedPhase == CombinedRecordingCoordinator.Phase.STOPPING -> STOPPING
            combinedPhase == CombinedRecordingCoordinator.Phase.STARTING -> STARTING
            combinedPhase == CombinedRecordingCoordinator.Phase.RECORDING || (canLogActive && perfLogActive) -> RECORDING
            perfLogActive -> PERF_ONLY
            fpsLogActive -> FPS_ONLY
            canLogActive -> CAN_ONLY
            else -> IDLE
        }
    }
}
