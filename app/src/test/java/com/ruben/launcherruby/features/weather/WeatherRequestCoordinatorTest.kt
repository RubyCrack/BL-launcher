package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherRequestCoordinatorTest {
    private val coordinator = WeatherRequestCoordinator()

    @Test
    fun throttleBlocksRecentActivity() {
        assertNull(
            coordinator.tryStart(
                nowMs = 1_000L,
                lastOkMs = 900L,
                lastAttemptMs = 0L,
                throttleMs = 500L,
                ignoreThrottle = false
            )
        )
    }

    @Test
    fun forceBypassesThrottleButNotAnActiveRequest() {
        val first = coordinator.tryStart(1_000L, 1_000L, 1_000L, 500L, ignoreThrottle = true)
        assertNotNull(first)
        assertNull(coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = true))
    }

    @Test
    fun releasingLeaseAllowsNextRequest() {
        val first = coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = false)!!
        first.close()

        assertNotNull(coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = false))
    }

    @Test
    fun staleLeaseCannotReleaseRequestStartedAfterReset() {
        val stale = coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = false)!!
        coordinator.reset()
        val current = coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = false)!!

        stale.close()
        assertNull(coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = false))

        current.close()
        assertNotNull(coordinator.tryStart(1_000L, 0L, 0L, 500L, ignoreThrottle = false))
    }
}
