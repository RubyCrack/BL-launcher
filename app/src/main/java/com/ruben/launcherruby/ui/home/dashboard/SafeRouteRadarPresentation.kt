package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.RadarPosition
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
        private val IMPRECISE_GPS = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "GPS IMPRECISO",
            accessibilityText = "GPS IMPRECISO"
        )
        private val NO_GPS = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "SIN POSICIÓN GPS",
            accessibilityText = "SIN POSICIÓN GPS"
        )
        private val STATUS_DISABLED = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "RADARES DESACTIVADOS",
            accessibilityText = "RADARES DESACTIVADOS"
        )
        private val STATUS_SEARCHING = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "BUSCANDO RADARES",
            accessibilityText = "BUSCANDO RADARES"
        )
        private val STATUS_UNAVAILABLE = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "SIN DATOS DE RADAR",
            accessibilityText = "SIN DATOS DE RADAR"
        )
        private val STATUS_STALE_CACHE = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "DATOS DE RADAR EN CACHÉ",
            accessibilityText = "DATOS DE RADAR EN CACHÉ"
        )
        private val STATUS_READY = SafeRouteRadarPresentation(
            hasRadar = false,
            primaryText = "SIN RADAR CERCANO",
            accessibilityText = "SIN RADAR CERCANO"
        )

        fun resolve(
            status: RadarRuntimeStatus,
            radarTitle: String?,
            radarDistance: String?,
            radarAhead: Boolean = false,
            position: RadarPosition = RadarPosition.FRESH
        ): SafeRouteRadarPresentation {
            if (status == RadarRuntimeStatus.DISABLED) return STATUS_DISABLED
            if (position != RadarPosition.FRESH) {
                return if (position == RadarPosition.IMPRECISE) IMPRECISE_GPS else NO_GPS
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

            return when (status) {
                RadarRuntimeStatus.DISABLED -> STATUS_DISABLED
                RadarRuntimeStatus.SEARCHING -> STATUS_SEARCHING
                RadarRuntimeStatus.UNAVAILABLE -> STATUS_UNAVAILABLE
                RadarRuntimeStatus.STALE_CACHE -> STATUS_STALE_CACHE
                RadarRuntimeStatus.READY -> STATUS_READY
            }
        }
    }
}
