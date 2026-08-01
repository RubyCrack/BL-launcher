package com.ruben.launcherruby.ui.home.dashboard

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
            coordinator.onTelemetry(hasVehicleSpeed = true, speedKmh = 51)
        )
        assertFalse(coordinator.onGps("43").shouldRender)
    }

    @Test
    fun gpsBecomesFallbackAgainAfterTelemetryTimeout() {
        coordinator.onGps("37")
        coordinator.onTelemetry(hasVehicleSpeed = true, speedKmh = 48)

        assertEquals(
            ClassicSpeedUpdate(true, 37),
            coordinator.onTelemetry(hasVehicleSpeed = false, speedKmh = 0)
        )
        assertEquals(ClassicSpeedUpdate(true, 38), coordinator.onGps("38"))
    }

    @Test
    fun invalidGpsValueProducesNoDataWhenItOwnsTheDisplay() {
        val update = coordinator.onGps("--")
        assertTrue(update.shouldRender)
        assertEquals(null, update.speedKmh)
    }

    @Test
    fun telemetryWithoutVehicleSpeedNeverBlocksGps() {
        coordinator.onGps("64")

        assertEquals(
            ClassicSpeedUpdate(true, 64),
            coordinator.onTelemetry(hasVehicleSpeed = false, speedKmh = 0)
        )
        assertEquals(ClassicSpeedUpdate(true, 65), coordinator.onGps("65"))
    }
}
