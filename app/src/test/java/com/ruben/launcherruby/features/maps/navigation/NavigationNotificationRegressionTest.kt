package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.*
import org.junit.Test

class NavigationNotificationRegressionTest {
    private fun payload(packageName: String, text: String, title: String = "300 m", sub: String? = null, big: String? = null) =
        NavigationNotificationPayload("route", packageName, true, title, text, sub, big)
    private val providers = listOf(NavigationNotificationRouter.MAPS_PACKAGE, NavigationNotificationRouter.WAZE_PACKAGE)

    @Test fun streetNamesDoNotOverrideTheRouteAction() {
        for (provider in providers) {
            for (street in listOf("Calle de la Rotonda", "Glorieta del Sol", "Roundabout Road", "Calle Izquierda")) {
                val state = success(payload(provider, "Gira a la derecha en $street"))
                assertEquals(provider + street, NavigationState.Maneuver.TURN_RIGHT, state.maneuver)
            }
        }
    }

    @Test fun arrivalTakesPriorityOverWordsInTheDestinationName() {
        for (provider in providers) {
            val state = success(payload(provider, "Has llegado a tu destino: Calle de la Rotonda", ""))
            assertEquals(NavigationState.Maneuver.DESTINATION, state.maneuver)
            assertEquals("", state.distance)
        }
    }

    @Test fun arrivalMetadataNeverReplacesTheTurnInstruction() {
        for (provider in providers) {
            val state = success(payload(provider, "Turn right", sub = "Llegada a las 14:35"))
            assertEquals("Turn right", state.instruction)
            assertEquals("14:35", state.eta)
        }
    }

    @Test fun unicodeUnitSeparatorsAreNormalizedForBothProviders() {
        for (provider in providers) {
            for (space in listOf('\u00a0', '\u202f', ' ')) {
                val state = success(payload(provider, "Turn right onto Main Street", "300${space}m"))
                assertEquals("300 m", state.distance)
            }
        }
    }

    @Test fun roadNameInAnotherFieldDoesNotOverrideTheInstruction() {
        for (provider in providers) {
            assertEquals(NavigationState.Maneuver.TURN_RIGHT,
                success(payload(provider, "Turn right", sub = "Roundabout Road")).maneuver)
        }
    }

    @Test fun separateStreetNameFieldTakesPrecedenceOverManeuverTextForInstruction() {
        for (provider in providers) {
            val state = success(payload(provider, "Calle de Alcalá hacia Madrid", title = "Gira a la derecha", sub = "300 m"))
            assertEquals(NavigationState.Maneuver.TURN_RIGHT, state.maneuver)
            assertEquals("Calle de Alcalá hacia Madrid", state.instruction)
        }
    }

    private fun success(payload: NavigationNotificationPayload): NavigationState.State =
        (NavigationNotificationRouter.parseResult(payload) as NavigationParseResult.Success).state
}
