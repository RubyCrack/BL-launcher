package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus

/**
 * Resolved radar content for SafeRouteView. The view receives stable display
 * strings so the frequently redrawn canvas path only paints the current model.
 */
internal data class SafeRouteRadarPresentation(
    val hasRadar: Boolean,
    val primaryText: String,
    val secondaryText: String? = null
) {
    companion object {
        fun resolve(
            status: RadarRuntimeStatus,
            radarTitle: String?,
            radarDistance: String?
        ): SafeRouteRadarPresentation {
            if (radarTitle != null && radarDistance != null) {
                return SafeRouteRadarPresentation(
                    hasRadar = true,
                    primaryText = radarDistance,
                    secondaryText = radarTitle
                )
            }

            return SafeRouteRadarPresentation(
                hasRadar = false,
                primaryText = when (status) {
                    RadarRuntimeStatus.DISABLED -> "RADARES DESACTIVADOS"
                    RadarRuntimeStatus.SEARCHING -> "BUSCANDO RADARES"
                    RadarRuntimeStatus.UNAVAILABLE -> "SIN DATOS DE RADAR"
                    RadarRuntimeStatus.STALE_CACHE -> "DATOS DE RADAR EN CACHÉ"
                    RadarRuntimeStatus.READY -> "SIN RADAR CERCANO"
                }
            )
        }
    }
}
