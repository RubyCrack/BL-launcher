package com.ruben.launcherruby.ui.home.navigation

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNavigationControllerContractTest {

    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationController.kt"
    ).readText()
    private val presentation = File(
        "src/main/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationPresentation.kt"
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
        assertTrue(presentation.contains("state.distance.ifBlank { \"—\" }"))
        assertTrue(controller.contains("fun clear()"))
        assertTrue(controller.contains("views = null"))
    }

    @Test
    fun navigationControllerDelegatesDecisionsToPurePresentation() {
        assertTrue(controller.contains("private val presentation = HomeNavigationPresentation()"))
        assertTrue(controller.contains("presentation.bind(::render)"))
        assertTrue(controller.contains("presentation.showLoading(distance, instruction)"))
        assertTrue(controller.contains("presentation.render(state)"))
        assertTrue(controller.contains("presentation.clear()"))
    }

    @Test
    fun homeActivityDelegatesNavigationPresentation() {
        assertTrue(activity.contains("HomeNavigationController()"))
        assertTrue(activity.contains("navigationController.bind("))
        assertTrue(activity.contains("navigationController.showLoading(d, c)"))
        assertTrue(activity.contains("navigationController.render(s)"))
        assertTrue(activity.contains("navigationController.render(NavigationState.state.value)"))
        assertFalse(activity.contains("fun activarNavegacionUI("))
        assertFalse(activity.contains("fun onNavigationStateChanged("))
        assertFalse(activity.contains("fun iconoManiobra("))
    }
}
