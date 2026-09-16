package com.ruben.launcherruby.ui.home

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTelemetrySpeedContractTest {

    @Test
    fun uiStateStartsWithUnknownSpeed() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/home/HomeUiState.kt").readText()

        assertTrue(source.contains("val speed: Int? = null"))
    }

    @Test
    fun viewModelUsesResolvedSpeedSnapshotForAvailability() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/home/HomeViewModel.kt").readText()

        assertTrue(source.contains("carManager.resolvedSpeedSnapshot(state)?.speedKmh"))
        assertTrue(source.contains("speedText = HomeTelemetryFormatter.formatSpeed(speedKmh)"))
    }

    @Test
    fun performanceDashboardPausesTripComputerWhenSpeedIsUnknown() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceDashboardController.kt"
        ).readText()

        assertTrue(source.contains("tripComputer.update(state.speed ?: -1"))
    }

    @Test
    fun gpsKeepsUpdatingTheExistingSpeedReadout() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()

        assertTrue(source.contains("views.txtVelocidad?.text = it"))
        assertFalse(source.contains("if (ui !is Binding.Performance) views.txtVelocidad?.text = it"))
    }
}
