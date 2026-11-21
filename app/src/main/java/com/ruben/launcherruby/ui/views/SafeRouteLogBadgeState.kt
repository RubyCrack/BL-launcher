package com.ruben.launcherruby.ui.views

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
            actionDescription = "abrir Ajustes para detener el registro FPS",
            tone = Tone.Active
        )
        private val CAN_ONLY = SafeRouteLogBadgeState(
            label = "CAN REC",
            description = "registro CAN activo, rendimiento apagado",
            actionDescription = "iniciar el registro de rendimiento",
            tone = Tone.Can
        )
        private val IDLE = SafeRouteLogBadgeState(
            label = "LOG OFF",
            description = "registros apagados",
            actionDescription = "iniciar el registro CAN",
            tone = Tone.Idle
        )

        fun resolve(
            canLogActive: Boolean,
            perfLogActive: Boolean,
            fpsLogActive: Boolean,
            combinedPhase: String? = null
        ): SafeRouteLogBadgeState = when {
            combinedPhase == "STOPPING" -> STOPPING
            combinedPhase == "STARTING" -> STARTING
            combinedPhase == "RECORDING" || (canLogActive && perfLogActive) -> RECORDING
            perfLogActive -> PERF_ONLY
            fpsLogActive -> FPS_ONLY
            canLogActive -> CAN_ONLY
            else -> IDLE
        }
    }
}
