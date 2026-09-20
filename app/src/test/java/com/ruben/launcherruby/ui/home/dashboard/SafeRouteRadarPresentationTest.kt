package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeRouteRadarPresentationTest {

    @Test
    fun disabledExplainsThatRadarsAreDisabled() {
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.DISABLED,
            radarTitle = null,
            radarDistance = null
        )

        assertFalse(presentation.hasRadar)
        assertEquals("RADARES DESACTIVADOS", presentation.primaryText)
    }

    @Test
    fun searchingExplainsThatRadarDataIsPending() {
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.SEARCHING,
            radarTitle = null,
            radarDistance = null
        )

        assertFalse(presentation.hasRadar)
        assertEquals("BUSCANDO RADARES", presentation.primaryText)
    }

    @Test
    fun unavailableExplainsThatRadarDataIsMissing() {
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.UNAVAILABLE,
            radarTitle = null,
            radarDistance = null
        )

        assertFalse(presentation.hasRadar)
        assertEquals("SIN DATOS DE RADAR", presentation.primaryText)
    }

    @Test
    fun staleCacheExplainsThatCachedRadarDataIsBeingUsed() {
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.STALE_CACHE,
            radarTitle = null,
            radarDistance = null
        )

        assertFalse(presentation.hasRadar)
        assertEquals("DATOS DE RADAR EN CACHÉ", presentation.primaryText)
    }

    @Test
    fun readyWithoutSelectionExplainsThatNoNearbyRadarWasSelected() {
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.READY,
            radarTitle = null,
            radarDistance = null
        )

        assertFalse(presentation.hasRadar)
        assertEquals("SIN RADAR CERCANO", presentation.primaryText)
    }

    @Test
    fun selectedRadarKeepsCurrentTitleAndDistance() {
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.READY,
            radarTitle = "Radar A-62 km 233",
            radarDistance = "300 m"
        )

        assertTrue(presentation.hasRadar)
        assertEquals("300 m", presentation.primaryText)
        assertEquals("Radar A-62 km 233", presentation.secondaryText)
    }
}
