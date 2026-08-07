package com.ruben.launcherruby.ui.home.navigation

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNavigationControllerContractTest {

    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationController.kt"
    ).readText()
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun navigationControllerOwnsCurrentPresentationContract() {
        assertTrue(controller.contains("private var views: NavigationViews? = null"))
        assertTrue(controller.contains("fun bind(views: NavigationViews)"))
        assertTrue(controller.contains("fun showLoading(distance: String, instruction: String)"))
        assertTrue(controller.contains("fun render(state: NavigationState.State)"))
        assertTrue(controller.contains("state.distance.ifBlank { \"--\" }"))
        assertTrue(controller.contains("fun clear()"))
        assertTrue(controller.contains("views = null"))
    }

    @Test
    fun navigationControllerMapsEveryManeuverAndHidesBlankEta() {
        listOf(
            "NavigationState.Maneuver.STRAIGHT -> R.drawable.ic_nav_straight",
            "NavigationState.Maneuver.TURN_LEFT -> R.drawable.ic_nav_turn_left",
            "NavigationState.Maneuver.TURN_RIGHT -> R.drawable.ic_nav_turn_right",
            "NavigationState.Maneuver.UTURN -> R.drawable.ic_nav_uturn",
            "NavigationState.Maneuver.ROUNDABOUT -> R.drawable.ic_nav_roundabout",
            "NavigationState.Maneuver.DESTINATION -> R.drawable.ic_nav_destination",
            "NavigationState.Maneuver.UNKNOWN -> R.drawable.ic_nav_straight"
        ).forEach { mapping ->
            assertTrue("Missing maneuver mapping $mapping", controller.contains(mapping))
        }
        assertTrue(controller.contains("if (state.eta.isBlank())"))
        assertTrue(controller.contains("eta.visibility = View.GONE"))
    }

    @Test
    fun homeActivityDelegatesNavigationPresentation() {
        assertTrue(activity.contains("HomeNavigationController()"))
        assertTrue(activity.contains("navigationController.bind("))
        assertTrue(activity.contains("navigationController.showLoading(d, c)"))
        assertTrue(activity.contains("navigationController.render(s)"))
        assertTrue(activity.contains("navigationController.render(NavigationState.State())"))
        assertFalse(activity.contains("fun activarNavegacionUI("))
        assertFalse(activity.contains("fun onNavigationStateChanged("))
        assertFalse(activity.contains("fun iconoManiobra("))
    }
}
