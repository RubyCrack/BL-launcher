package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeNavigationNotificationParserTest {

    @Test
    fun parsesWazeInstructionDistanceAndEta() {
        val result = WazeNavigationNotificationParser.parseResult(
            title = "Waze",
            text = "Gira a la derecha en Calle Mayor dentro de 300 m",
            sub = "Llegada a las 14:35",
            big = null
        )

        require(result is NavigationParseResult.Success)
        assertTrue(result.state.active)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, result.state.maneuver)
        assertEquals("300 m", result.state.distance)
        assertEquals("14:35", result.state.eta)
        assertEquals("Gira a la derecha en Calle Mayor", result.state.instruction)
    }

    @Test
    fun classifiesManeuverOnlyWazeContentAsMissingDistance() {
        assertEquals(
            NavigationParseResult.Malformed.Reason.MISSING_DISTANCE,
            (WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "Gira a la derecha",
                sub = null,
                big = null
            ) as NavigationParseResult.Malformed).reason
        )
    }

    @Test
    fun classifiesDistanceOnlyWazeContentAsMissingInstruction() {
        assertEquals(
            NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION,
            (WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "1,2 km",
                sub = null,
                big = null
            ) as NavigationParseResult.Malformed).reason
        )
    }

    @Test
    fun classifiesUnrelatedWazeContentAsNotNavigation() {
        assertEquals(
            NavigationParseResult.NotNavigation,
            WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "Tienes una nueva alerta",
                sub = null,
                big = null
            )
        )
    }

    @Test
    fun classifiesGenericDestinationMentionsAsNotNavigation() {
        assertEquals(
            NavigationParseResult.NotNavigation,
            WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "Revisa tu destino antes de comenzar",
                sub = null,
                big = null
            )
        )
    }

    @Test
    fun retainsNullableCompatibilityForExplicitArrival() {
        val result = WazeNavigationNotificationParser.parseResult(
            title = "Waze",
            text = "Has llegado a tu destino",
            sub = null,
            big = null
        )
        val arrival = WazeNavigationNotificationParser.parse(
            title = "Waze",
            text = "Has llegado a tu destino",
            sub = null,
            big = null
        )

        require(result is NavigationParseResult.Success)
        assertEquals(NavigationState.Maneuver.DESTINATION, result.state.maneuver)
        requireNotNull(arrival)
        assertEquals(NavigationState.Maneuver.DESTINATION, arrival.maneuver)
        assertEquals("", arrival.distance)
        assertEquals("Has llegado a tu destino", arrival.instruction)
    }
}
