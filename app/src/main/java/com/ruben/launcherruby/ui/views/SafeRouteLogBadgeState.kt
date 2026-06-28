package com.ruben.launcherruby.ui.views

internal data class SafeRouteLogBadgeState(
    val label: String,
    val description: String,
    val actionDescription: String,
    val tone: Tone
) {
    enum class Tone { Active, Can, Idle }

    companion object {
        fun resolve(
            canLogActive: Boolean,
            perfLogActive: Boolean,
            fpsLogActive: Boolean
        ): SafeRouteLogBadgeState = when {
            perfLogActive -> SafeRouteLogBadgeState(
                label = "REC ● PERF",
                description = "registro de rendimiento activo, CAN apagado",
                actionDescription = "detener el registro de rendimiento",
                tone = Tone.Active
            )
            fpsLogActive -> SafeRouteLogBadgeState(
                label = "FPS REC",
                description = "registro de FPS por apartado activo",
                actionDescription = "abrir Ajustes para detener el registro FPS",
                tone = Tone.Active
            )
            canLogActive -> SafeRouteLogBadgeState(
                label = "CAN REC",
                description = "registro CAN activo, rendimiento apagado",
                actionDescription = "iniciar el registro de rendimiento",
                tone = Tone.Can
            )
            else -> SafeRouteLogBadgeState(
                label = "LOG OFF",
                description = "registros apagados",
                actionDescription = "iniciar el registro de rendimiento",
                tone = Tone.Idle
            )
        }
    }
}
