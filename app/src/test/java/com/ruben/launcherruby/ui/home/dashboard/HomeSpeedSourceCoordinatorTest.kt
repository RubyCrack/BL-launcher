package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSpeedSourceCoordinatorTest {
    private val coordinator = HomeSpeedSourceCoordinator()

    @Test
    fun gpsRendersUntilTelemetryBecomesAvailable() {
        assertTrue(coordinator.onGps(42))
        assertTrue(coordinator.onTelemetry(51))
        assertFalse(coordinator.onGps(43))
        assertEquals(51, coordinator.speedKmh)
    }

    @Test
    fun gpsBecomesFallbackAgainAfterTelemetryTimeout() {
        coordinator.onGps(37)
        coordinator.onTelemetry(48)

        assertTrue(coordinator.onTelemetry(null))
        assertEquals(37, coordinator.speedKmh)
        assertTrue(coordinator.onGps(38))
        assertEquals(38, coordinator.speedKmh)
    }

    @Test
    fun invalidGpsValueProducesNoDataWhenItOwnsTheDisplay() {
        assertTrue(coordinator.onGps(null))
        assertEquals(null, coordinator.speedKmh)
    }

    @Test
    fun telemetryWithoutVehicleSpeedNeverBlocksGps() {
        coordinator.onGps(64)

        assertFalse(coordinator.onTelemetry(null))
        assertEquals(64, coordinator.speedKmh)
        assertTrue(coordinator.onGps(65))
        assertEquals(65, coordinator.speedKmh)
    }
    @Test fun expiredGpsDoesNotRemainAsFallbackAfterCanTimesOut() {
        coordinator.onGps(50)
        coordinator.onTelemetry(60)
        assertFalse(coordinator.onGps(null))
        assertTrue(coordinator.onTelemetry(null))
        assertEquals(null, coordinator.speedKmh)
    }

    @Test fun expiryClearsGpsOwnedSpeedImmediately() {
        coordinator.onGps(50)
        assertTrue(coordinator.onGps(null))
        assertEquals(null, coordinator.speedKmh)
    }

    @Test fun negativeTelemetryCannotOwnTheDisplay() {
        coordinator.onGps(40)
        assertFalse(coordinator.onTelemetry(-1))
        assertEquals(40, coordinator.speedKmh)
    }

    @Test fun steadyVehicleSpeedSkipsRenderingButKeepsTheLatestGpsFallback() {
        assertTrue(coordinator.onTelemetry(70))
        repeat(20) { assertFalse(coordinator.onTelemetry(70)) }
        assertFalse(coordinator.onGps(67))
        assertEquals(70, coordinator.speedKmh)
        assertTrue(coordinator.onTelemetry(null))
        assertEquals(67, coordinator.speedKmh)
    }
}
