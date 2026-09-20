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
        assertEquals("RADARES DESACTIVADOS", presentation.accessibilityText)
        assertTrueContentDescriptionContains(presentation, "RADARES DESACTIVADOS")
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
        assertEquals("BUSCANDO RADARES", presentation.accessibilityText)
        assertTrueContentDescriptionContains(presentation, "BUSCANDO RADARES")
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
        assertEquals("SIN DATOS DE RADAR", presentation.accessibilityText)
        assertTrueContentDescriptionContains(presentation, "SIN DATOS DE RADAR")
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
        assertEquals("DATOS DE RADAR EN CACHÉ", presentation.accessibilityText)
        assertTrueContentDescriptionContains(presentation, "DATOS DE RADAR EN CACHÉ")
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
        assertEquals("SIN RADAR CERCANO", presentation.accessibilityText)
        assertTrueContentDescriptionContains(presentation, "SIN RADAR CERCANO")
    }

    @Test
    fun selectedRadarKeepsCurrentTitleAndDistance() {
        val fullTitle = "Radar A-62 km 233 sentido Madrid"
        val presentation = SafeRouteRadarPresentation.resolve(
            status = RadarRuntimeStatus.READY,
            radarTitle = fullTitle,
            radarDistance = "300 m"
        )

        assertTrue(presentation.hasRadar)
        assertEquals("300 m", presentation.primaryText)
        assertEquals(fullTitle, presentation.secondaryText)
        assertEquals(
            "RADAR CERCANO: $fullTitle. DISTANCIA: 300 m",
            presentation.accessibilityText
        )
        assertTrueContentDescriptionContains(presentation, fullTitle)
        assertTrueContentDescriptionContains(presentation, "300 m")
    }

    private fun assertTrueContentDescriptionContains(
        presentation: SafeRouteRadarPresentation,
        expected: String
    ) {
        val description = presentation.contentDescription(
            rangeDescription = "Autonomía 420 kilómetros",
            logDescription = "registros apagados",
            actionDescription = "iniciar el registro de rendimiento"
        )
        assertTrue("Missing '$expected' in '$description'", description.contains(expected))
        assertTrue(description.contains("Autonomía 420 kilómetros"))
        assertTrue(description.contains("registros apagados"))
        assertTrue(description.contains("iniciar el registro de rendimiento"))
        assertFalse(description.contains("…"))
    }
}
