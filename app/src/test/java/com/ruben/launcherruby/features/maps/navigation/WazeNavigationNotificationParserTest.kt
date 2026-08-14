package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeNavigationNotificationParserTest {

    @Test
    fun parsesWazeInstructionDistanceAndEta() {
        val state = WazeNavigationNotificationParser.parse(
            title = "Waze",
            text = "Gira a la derecha en Calle Mayor dentro de 300 m",
            sub = "Llegada a las 14:35",
            big = null
        )

        requireNotNull(state)
        assertTrue(state.active)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, state.maneuver)
        assertEquals("300 m", state.distance)
        assertEquals("14:35", state.eta)
        assertEquals("Gira a la derecha en Calle Mayor", state.instruction)
    }

    @Test
    fun ignoresWazeNotificationsWithoutNavigationContent() {
        assertEquals(
            null,
            WazeNavigationNotificationParser.parse(
                title = "Waze",
                text = "Tienes una nueva alerta",
                sub = null,
                big = null
            )
        )
    }

    @Test
    fun ignoresIncidentalDirectionAlertWithoutRouteDistance() {
        assertEquals(
            null,
            WazeNavigationNotificationParser.parse(
                title = "Waze",
                text = "Vehículo detenido a la derecha",
                sub = null,
                big = null
            )
        )
    }
}
