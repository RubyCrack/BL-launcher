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
        val mapper = File("src/main/java/com/ruben/launcherruby/ui/home/HomeTelemetryUiMapper.kt").readText()
        assertTrue(mapper.contains("speed = speedKmh"))
        assertTrue(source.contains("HomeTelemetryUiMapper.map(state, speedKmh"))
    }

    @Test
    fun gpsFeedsTheSelectedDashboardAndRefreshesDrivingMotion() {
        val callback = JavapBytecode.methodContainingInvocation(
            "com.ruben.launcherruby.ui.activities.HomeActivity", "",
            JavapBytecode.invocation("HomeDashboardPresentation.onGpsSpeed:")
        )
        assertTrue(callback.contains("refreshDrivingMotion:"))
        assertFalse(callback.contains("TextView.setText:"))
    }
}
