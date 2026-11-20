package com.ruben.launcherruby.ui.home.navigation

import com.ruben.launcherruby.features.maps.navigation.NavigationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNavigationPresentationTest {

    @Test
    fun activeNavigationRendersVisibleBannerWithOriginalDistanceFallback() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)

        presentation.render(
            NavigationState.State(
                active = true,
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                distance = "",
                instruction = "Calle Mayor",
                eta = "14:32"
            )
        )

        assertEquals(
            HomeNavigationPresentation.Model(
                cardVisible = true,
                distance = "—",
                instruction = "Calle Mayor",
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                eta = "14:32",
                etaVisible = true
            ),
            renderer.models.single()
        )
    }

    @Test
    fun inactiveNavigationHidesBanner() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)

        presentation.render(NavigationState.State(active = false))

        assertEquals(
            HomeNavigationPresentation.Model(cardVisible = false),
            renderer.models.single()
        )
    }

    @Test
    fun blankEtaIsHidden() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)

        presentation.render(NavigationState.State(active = true, eta = ""))

        val model = renderer.models.single()
        assertEquals(false, model.etaVisible)
        assertNull(model.eta)
    }

    @Test
    fun everyNavigationManeuverUsesItsPresentationIcon() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)

        val expected = listOf(
            NavigationState.Maneuver.STRAIGHT to NavigationState.Maneuver.STRAIGHT,
            NavigationState.Maneuver.TURN_LEFT to NavigationState.Maneuver.TURN_LEFT,
            NavigationState.Maneuver.TURN_RIGHT to NavigationState.Maneuver.TURN_RIGHT,
            NavigationState.Maneuver.UTURN to NavigationState.Maneuver.UTURN,
            NavigationState.Maneuver.ROUNDABOUT to NavigationState.Maneuver.ROUNDABOUT,
            NavigationState.Maneuver.DESTINATION to NavigationState.Maneuver.DESTINATION,
            NavigationState.Maneuver.UNKNOWN to NavigationState.Maneuver.STRAIGHT
        )

        expected.forEach { (maneuver, expectedManeuver) ->
            presentation.render(NavigationState.State(active = true, maneuver = maneuver))
            assertEquals(expectedManeuver, renderer.models.last().maneuver)
        }
    }

    @Test
    fun clearUnbindsRenderer() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)
        presentation.render(
            NavigationState.State(
                active = true,
                distance = "100 m",
                instruction = "Primera"
            )
        )

        presentation.clear()
        presentation.render(NavigationState.State(active = true))

        assertEquals(1, renderer.models.size)
        assertTrue(renderer.models.single().cardVisible)
    }

    private class RecordingRenderer : HomeNavigationPresentation.Renderer {
        val models = mutableListOf<HomeNavigationPresentation.Model>()

        override fun render(model: HomeNavigationPresentation.Model) {
            models += model
        }
    }
}
