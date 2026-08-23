package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationNotificationParserTest {

    @Test
    fun parsesSpanishAndEnglishTurnsWithMetricAndImperialDistances() {
        assertSuccess(
            title = "300 m",
            text = "Gira a la izquierda en Avenida del Sol",
            sub = "Llegada a las 14:35",
            big = null,
            maneuver = NavigationState.Maneuver.TURN_LEFT,
            distance = "300 m",
            eta = "14:35"
        )
        assertSuccess(
            title = "0.5 mi",
            text = "Turn right onto Main Street",
            sub = "12 min",
            big = null,
            maneuver = NavigationState.Maneuver.TURN_RIGHT,
            distance = "0.5 mi",
            eta = "12 min"
        )
    }

    @Test
    fun mapsKeepAndExitToExistingTurnManeuvers() {
        assertSuccess(
            title = "400 m",
            text = "Keep left to stay on A-6",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.TURN_LEFT,
            distance = "400 m"
        )
        assertSuccess(
            title = "800 ft",
            text = "Take the exit right toward Centre",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.TURN_RIGHT,
            distance = "800 ft"
        )
    }

    @Test
    fun mapsMergeToStraightAndRecognizesRoundaboutAndUTurn() {
        assertSuccess(
            title = "1 km",
            text = "Merge onto M-30",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "1 km"
        )
        assertSuccess(
            title = "500 m",
            text = "Incorpórate a la A-2",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "500 m"
        )
        assertSuccess(
            title = "200 m",
            text = "En la rotonda toma la segunda salida",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.ROUNDABOUT,
            distance = "200 m"
        )
        assertSuccess(
            title = "150 yd",
            text = "Make a U-turn",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.UTURN,
            distance = "150 yd"
        )
    }

    @Test
    fun mapsDirectionalMergeAndIncorporationToStraight() {
        assertSuccess(
            title = "300 m",
            text = "Merge left onto A-6",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "300 m"
        )
        assertSuccess(
            title = "300 m",
            text = "Merge right onto M-30",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "300 m"
        )
        assertSuccess(
            title = "300 m",
            text = "Incorpórate a la izquierda en la A-6",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "300 m"
        )
        assertSuccess(
            title = "300 m",
            text = "Incorpórate a la derecha en la M-30",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "300 m"
        )
    }

    @Test
    fun acceptsExplicitArrivalWithoutDistance() {
        assertSuccess(
            title = "Google Maps",
            text = "You have arrived at your destination",
            sub = null,
            big = null,
            maneuver = NavigationState.Maneuver.DESTINATION,
            distance = ""
        )
    }

    @Test
    fun readsNavigationInstructionFromBigText() {
        assertSuccess(
            title = "250 m",
            text = null,
            sub = "Llegada 9 min",
            big = "Continua recto por Paseo del Prado",
            maneuver = NavigationState.Maneuver.STRAIGHT,
            distance = "250 m",
            eta = "9 min"
        )
    }

    @Test
    fun ignoresGenericMapsAndEtaOnlyNotifications() {
        assertEquals(
            NavigationParseResult.NotNavigation,
            NavigationNotificationParser.parseResult(
                title = "Google Maps",
                text = "Explora lugares cercanos",
                sub = null,
                big = null
            )
        )
        assertEquals(
            NavigationParseResult.NotNavigation,
            NavigationNotificationParser.parseResult(
                title = "Google Maps",
                text = "Llegada a las 14:35",
                sub = "12 min",
                big = null
            )
        )
    }

    @Test
    fun classifiesDistanceOnlyNotificationsAsMissingInstruction() {
        assertMalformed(
            title = "1,2 km",
            text = null,
            sub = null,
            big = null,
            reason = NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION
        )
    }

    @Test
    fun classifiesManeuverOnlyNotificationsAsMissingDistance() {
        assertMalformed(
            title = "Google Maps",
            text = "Gira a la derecha",
            sub = null,
            big = null,
            reason = NavigationParseResult.Malformed.Reason.MISSING_DISTANCE
        )
    }

    @Test
    fun fieldShapeSummaryOnlyContainsBoundedLengths() {
        val sensitiveTitle = "Calle Privada de Marta"
        val shape = NavigationFieldShape.from(
            title = sensitiveTitle,
            text = "x".repeat(500),
            sub = null,
            big = "Destino confidencial"
        )

        assertEquals(NavigationFieldShape.MAX_RECORDED_LENGTH, shape.textLength)
        assertTrue(shape.titleLength <= NavigationFieldShape.MAX_RECORDED_LENGTH)
        assertTrue(shape.bigLength <= NavigationFieldShape.MAX_RECORDED_LENGTH)
        assertTrue(
            shape.safeSummary().matches(
                Regex("title=(?:present|missing):\\d+,text=(?:present|missing):\\d+,sub=(?:present|missing):\\d+,big=(?:present|missing):\\d+")
            )
        )
        assertFalse(shape.safeSummary().contains(sensitiveTitle))
        assertFalse(shape.safeSummary().contains("Destino confidencial"))
    }

    private fun assertSuccess(
        title: String?,
        text: String?,
        sub: String?,
        big: String?,
        maneuver: NavigationState.Maneuver,
        distance: String,
        eta: String = ""
    ) {
        val result = NavigationNotificationParser.parseResult(title, text, sub, big)

        require(result is NavigationParseResult.Success)
        assertTrue(result.state.active)
        assertEquals(maneuver, result.state.maneuver)
        assertEquals(distance, result.state.distance)
        assertEquals(eta, result.state.eta)
        assertTrue(result.state.instruction.isNotBlank())
    }

    private fun assertMalformed(
        title: String?,
        text: String?,
        sub: String?,
        big: String?,
        reason: NavigationParseResult.Malformed.Reason
    ) {
        val result = NavigationNotificationParser.parseResult(title, text, sub, big)

        require(result is NavigationParseResult.Malformed)
        assertEquals(reason, result.reason)
        assertTrue(
            result.fieldShape.safeSummary().matches(
                Regex("title=(?:present|missing):\\d+,text=(?:present|missing):\\d+,sub=(?:present|missing):\\d+,big=(?:present|missing):\\d+")
            )
        )
    }
}
