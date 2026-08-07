package com.ruben.launcherruby.ui.home.navigation

import com.ruben.launcherruby.features.maps.navigation.NavigationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                progressVisible = false,
                distance = "—",
                instruction = "Calle Mayor",
                maneuver = HomeNavigationPresentation.ManeuverIcon.TURN_LEFT,
                eta = "14:32",
                etaVisible = true
            ),
            renderer.models.single()
        )
    }

    @Test
    fun inactiveNavigationHidesBannerAndProgress() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)

        presentation.render(NavigationState.State(active = false))

        assertEquals(
            HomeNavigationPresentation.Model(cardVisible = false, progressVisible = false),
            renderer.models.single()
        )
    }

    @Test
    fun loadingShowsProgressWithMapManagerTexts() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)

        presentation.showLoading(distance = "300 m", instruction = "Avenida del Mar")

        assertEquals(
            HomeNavigationPresentation.Model(
                cardVisible = true,
                progressVisible = true,
                distance = "300 m",
                instruction = "Avenida del Mar"
            ),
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
            NavigationState.Maneuver.STRAIGHT to HomeNavigationPresentation.ManeuverIcon.STRAIGHT,
            NavigationState.Maneuver.TURN_LEFT to HomeNavigationPresentation.ManeuverIcon.TURN_LEFT,
            NavigationState.Maneuver.TURN_RIGHT to HomeNavigationPresentation.ManeuverIcon.TURN_RIGHT,
            NavigationState.Maneuver.UTURN to HomeNavigationPresentation.ManeuverIcon.UTURN,
            NavigationState.Maneuver.ROUNDABOUT to HomeNavigationPresentation.ManeuverIcon.ROUNDABOUT,
            NavigationState.Maneuver.DESTINATION to HomeNavigationPresentation.ManeuverIcon.DESTINATION,
            NavigationState.Maneuver.UNKNOWN to HomeNavigationPresentation.ManeuverIcon.STRAIGHT
        )

        expected.forEach { (maneuver, icon) ->
            presentation.render(NavigationState.State(active = true, maneuver = maneuver))
            assertEquals(icon, renderer.models.last().maneuver)
        }
    }

    @Test
    fun clearUnbindsRenderer() {
        val renderer = RecordingRenderer()
        val presentation = HomeNavigationPresentation()
        presentation.bind(renderer)
        presentation.showLoading(distance = "100 m", instruction = "Primera")

        presentation.clear()
        presentation.render(NavigationState.State(active = true))

        assertEquals(1, renderer.models.size)
        assertTrue(renderer.models.single().progressVisible)
    }

    private class RecordingRenderer : HomeNavigationPresentation.Renderer {
        val models = mutableListOf<HomeNavigationPresentation.Model>()

        override fun render(model: HomeNavigationPresentation.Model) {
            models += model
        }
    }
}
