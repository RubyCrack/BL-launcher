package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus

/**
 * Resolved radar content for SafeRouteView. The view receives stable display
 * strings so the frequently redrawn canvas path only paints the current model.
 */
internal data class SafeRouteRadarPresentation(
    val hasRadar: Boolean,
    val primaryText: String,
    val secondaryText: String? = null,
    val accessibilityText: String,
    val headerText: String = "RUTA SEGURA"
) {
    fun contentDescription(
        rangeDescription: String,
        logDescription: String,
        actionDescription: String
    ): String {
        val range = if (rangeDescription.isBlank()) "" else " $rangeDescription."
        return "Ruta segura. $accessibilityText.$range " +
            "$logDescription. Toca para $actionDescription."
    }

    companion object {
        fun resolve(
            status: RadarRuntimeStatus,
            radarTitle: String?,
            radarDistance: String?,
            radarAhead: Boolean = false,
            positionFresh: Boolean = true
        ): SafeRouteRadarPresentation {
            if (status != RadarRuntimeStatus.DISABLED && !positionFresh) {
                return SafeRouteRadarPresentation(
                    hasRadar = false,
                    primaryText = "SIN POSICIÓN GPS",
                    accessibilityText = "SIN POSICIÓN GPS"
                )
            }
            if (radarTitle != null && radarDistance != null) {
                val direction = if (radarAhead) "RADAR DELANTE" else "RADAR CERCANO"
                val stale = status == RadarRuntimeStatus.STALE_CACHE
                return SafeRouteRadarPresentation(
                    hasRadar = true,
                    primaryText = radarDistance,
                    secondaryText = radarTitle,
                    accessibilityText = "$direction: $radarTitle. " +
                        (if (stale) "DATOS EN CACHÉ. " else "") +
                        "DISTANCIA: $radarDistance",
                    headerText = if (stale) "RADAR EN CACHÉ" else "RUTA SEGURA"
                )
            }

            val statusText = when (status) {
                RadarRuntimeStatus.DISABLED -> "RADARES DESACTIVADOS"
                RadarRuntimeStatus.SEARCHING -> "BUSCANDO RADARES"
                RadarRuntimeStatus.UNAVAILABLE -> "SIN DATOS DE RADAR"
                RadarRuntimeStatus.STALE_CACHE -> "DATOS DE RADAR EN CACHÉ"
                RadarRuntimeStatus.READY -> "SIN RADAR CERCANO"
            }
            return SafeRouteRadarPresentation(
                hasRadar = false,
                primaryText = statusText,
                accessibilityText = statusText
            )
        }
    }
}
