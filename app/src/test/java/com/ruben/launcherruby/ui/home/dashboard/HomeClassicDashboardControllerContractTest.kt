package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeClassicDashboardControllerContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt"
    ).readText()
    private val cardController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCardDashboardController.kt"
    ).readText()

    @Test
    fun activityDelegatesClassicOwnership() {
        assertTrue(activity.contains("HomeClassicDashboardController("))
        assertTrue(activity.contains("classicDashboard?.renderSpeed("))
        assertTrue(activity.contains("classicDashboard?.renderWeather("))
        listOf("start()", "resume()", "pause()", "destroy()").forEach {
            assertTrue("Missing Classic lifecycle $it", activity.contains("classicDashboard?.$it"))
        }
        assertFalse(activity.contains("classicUi?.txtRpm"))
        assertFalse(activity.contains("classicUi?.cardRpmMap"))
    }

    @Test
    fun controllerOwnsClassicSpecificWidgets() {
        listOf(
            "HomeMediaVolumeController(",
            "HomeClassicConnectivityController(",
            "binding.classicSpeedometer.setSpeed(",
            "binding.classicSpeedometer.setAccentColor(",
            "binding.classicSpeedCard.visibility",
            "binding.classicVolumeSeek.progressTintList",
            "binding.btnSelectorMusica.imageTintList",
            "binding.txtPhoneStatus.setTextColor(color)",
            "views.phoneWidget =",
            "views.btnShuffle =",
            "views.btnRepeat =",
        ).forEach { assertTrue("Missing controller ownership $it", controller.contains(it)) }
        assertFalse(controller.contains("views.iconGps ="))
        assertFalse(controller.contains("views.iconBluetooth ="))
    }

    @Test
    fun classicNoLongerConfiguresEmbeddedMapControls() {
        listOf("b.btnMiUbicacion", "b.btnZoomIn", "b.btnZoomOut", "b.btnBuscar")
            .forEach { assertFalse("Classic still binds $it", activity.contains(it)) }
    }

    @Test
    fun classicMusicModePresentationDoesNotLeakIntoCardDashboard() {
        val renderer = activity.substringAfter("private fun actualizarShuffleRepeat")
            .substringBefore("private fun colorAcentoActual")

        assertTrue(renderer.contains("val useClassicPresentation = classicDashboard != null"))
        assertTrue(renderer.contains("if (useClassicPresentation)"))
        assertTrue(renderer.contains("R.drawable.ic_repeat_one"))
        assertTrue(renderer.contains("R.drawable.ic_classic_repeat_one"))
    }

    @Test
    fun nextTrackAndGlowRemainExclusiveToClassic() {
        assertTrue(controller.contains("views.txtNextTrack = binding.txtNextTrack"))
        assertTrue(controller.contains("views.albumGlowView = null"))
        assertTrue(cardController.contains("views.txtNextTrack = null"))
        assertTrue(activity.contains("if (ui is Binding.Classic)"))
        assertTrue(activity.contains("musicManager.nextTrack.collectLatest"))
    }

    @Test
    fun activityOwnsAdaptiveClassicProgressColor() {
        assertFalse(controller.contains("binding.musicProgress.progressTintList = tint"))
        assertTrue(
            activity.contains(
                "aplicarColorProgreso(themeColors.accent, CLASSIC_PROGRESS_BACKGROUND)"
            )
        )
    }
}
