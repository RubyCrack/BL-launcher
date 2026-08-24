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
    fun classifiesDirectionOnlyVehicleAlertAsNotNavigation() {
        assertEquals(
            NavigationParseResult.NotNavigation,
            WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "Vehículo detenido a la derecha",
                sub = null,
                big = null
            )
        )
    }

    @Test
    fun rejectsKnownSpanishAndEnglishDistanceBearingAlerts() {
        val alerts = listOf(
            "Hazard ahead in 500 m",
            "Peligro en la vía en 500 m",
            "Heavy traffic at the roundabout in 1 mi",
            "Tráfico intenso en la rotonda a 300 m",
            "Police reported before turn right in 800 ft",
            "Vehículo detenido a la derecha en 200 m",
            "Accident near the roundabout in 2 km",
            "Choque, gira a la izquierda en 400 m"
        )

        alerts.forEach { alert ->
            assertEquals(
                alert,
                NavigationParseResult.NotNavigation,
                WazeNavigationNotificationParser.parseResult(
                    title = "Waze",
                    text = alert,
                    sub = null,
                    big = null
                )
            )
        }
    }

    @Test
    fun rejectsDistanceBearingNonRouteProseAndDoesNotMatchHeadInsideAhead() {
        assertEquals(
            NavigationParseResult.NotNavigation,
            WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "Picnic area ahead in 500 m",
                sub = null,
                big = null
            )
        )
        assertEquals(
            NavigationParseResult.NotNavigation,
            WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = "Scenic viewpoint on the right",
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
    fun preservesProviderLocalRouteActionManeuvers() {
        val fixtures = listOf(
            "Slight left in 200 m" to NavigationState.Maneuver.TURN_LEFT,
            "Turn sharply right in 300 ft" to NavigationState.Maneuver.TURN_RIGHT,
            "Keep left in 400 m" to NavigationState.Maneuver.TURN_LEFT,
            "Take the exit right in 500 m" to NavigationState.Maneuver.TURN_RIGHT,
            "Exit right in 550 m" to NavigationState.Maneuver.TURN_RIGHT,
            "Merge left in 600 m" to NavigationState.Maneuver.TURN_LEFT,
            "En la rotonda toma la segunda salida en 700 m" to
                NavigationState.Maneuver.ROUNDABOUT,
            "Make a U-turn in 800 ft" to NavigationState.Maneuver.UTURN,
            "Continue straight for 900 m" to NavigationState.Maneuver.STRAIGHT
        )

        fixtures.forEach { (instruction, maneuver) ->
            val result = WazeNavigationNotificationParser.parseResult(
                title = "Waze",
                text = instruction,
                sub = null,
                big = null
            )

            require(result is NavigationParseResult.Success) { instruction }
            assertEquals(instruction, maneuver, result.state.maneuver)
        }

        val streetName = WazeNavigationNotificationParser.parseResult(
            title = "Waze",
            text = "Turn right onto Police Street in 950 m",
            sub = null,
            big = null
        )
        require(streetName is NavigationParseResult.Success)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, streetName.state.maneuver)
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
