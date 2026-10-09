package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSpeedSourceCoordinatorTest {
    private val coordinator = HomeSpeedSourceCoordinator()

    @Test
    fun gpsRendersUntilTelemetryBecomesAvailable() {
        assertEquals(HomeSpeedUpdate(true, 42), coordinator.onGps(42))
        assertEquals(
            HomeSpeedUpdate(true, 51),
            coordinator.onTelemetry(51)
        )
        assertFalse(coordinator.onGps(43).shouldRender)
    }

    @Test
    fun gpsBecomesFallbackAgainAfterTelemetryTimeout() {
        coordinator.onGps(37)
        coordinator.onTelemetry(48)

        assertEquals(
            HomeSpeedUpdate(true, 37),
            coordinator.onTelemetry(null)
        )
        assertEquals(HomeSpeedUpdate(true, 38), coordinator.onGps(38))
    }

    @Test
    fun invalidGpsValueProducesNoDataWhenItOwnsTheDisplay() {
        val update = coordinator.onGps(null)
        assertTrue(update.shouldRender)
        assertEquals(null, update.speedKmh)
    }

    @Test
    fun telemetryWithoutVehicleSpeedNeverBlocksGps() {
        coordinator.onGps(64)

        assertEquals(
            HomeSpeedUpdate(true, 64),
            coordinator.onTelemetry(null)
        )
        assertEquals(HomeSpeedUpdate(true, 65), coordinator.onGps(65))
    }
    @Test fun expiredGpsDoesNotRemainAsFallbackAfterCanTimesOut() {
        coordinator.onGps(50)
        coordinator.onTelemetry(60)
        assertFalse(coordinator.onGps(null).shouldRender)
        assertEquals(HomeSpeedUpdate(true, null), coordinator.onTelemetry(null))
        assertEquals(null, coordinator.speedKmh)
    }

    @Test fun expiryClearsGpsOwnedSpeedImmediately() {
        coordinator.onGps(50)
        assertEquals(HomeSpeedUpdate(true, null), coordinator.onGps(null))
    }

    @Test fun negativeTelemetryCannotOwnTheDisplay() {
        coordinator.onGps(40)
        assertEquals(HomeSpeedUpdate(true, 40), coordinator.onTelemetry(-1))
    }
}
