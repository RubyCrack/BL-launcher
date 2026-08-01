package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.core.events.LauncherEventBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicSpeedSourceCoordinatorTest {
    private val coordinator = ClassicSpeedSourceCoordinator()

    @Test
    fun gpsRendersUntilTelemetryBecomesAvailable() {
        assertEquals(ClassicSpeedUpdate(true, 42), coordinator.onGps("42"))
        assertEquals(
            ClassicSpeedUpdate(true, 51),
            coordinator.onTelemetry(LauncherEventBus.TelemetryStatus.CANBUS, 51)
        )
        assertFalse(coordinator.onGps("43").shouldRender)
    }

    @Test
    fun gpsBecomesFallbackAgainAfterTelemetryTimeout() {
        coordinator.onGps("37")
        coordinator.onTelemetry(LauncherEventBus.TelemetryStatus.HYBRID, 48)

        assertEquals(
            ClassicSpeedUpdate(true, 37),
            coordinator.onTelemetry(LauncherEventBus.TelemetryStatus.TIMEOUT, 0)
        )
        assertEquals(ClassicSpeedUpdate(true, 38), coordinator.onGps("38"))
    }

    @Test
    fun invalidGpsValueProducesNoDataWhenItOwnsTheDisplay() {
        val update = coordinator.onGps("--")
        assertTrue(update.shouldRender)
        assertEquals(null, update.speedKmh)
    }
}
