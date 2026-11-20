package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAutoZoomStabilizerTest {
    @Test
    fun alternatingSpeedSamplesDoNotReverseZoomEveryGpsTick() {
        val stabilizer = MapAutoZoomStabilizer()
        val initialZoom = settleAtSpeed(stabilizer, 20f)

        for (timeMs in 6_100L..8_000L step 100L) {
            val speedKmh = if (timeMs % 200L == 0L) 45f else 20f
            assertEquals(initialZoom, stabilizer.resolve(speedKmh, timeMs).zoom)
        }
    }

    @Test
    fun sustainedSpeedChangeEventuallyZoomsOutAndBackIn() {
        val stabilizer = MapAutoZoomStabilizer()
        val initialZoom = settleAtSpeed(stabilizer, 20f)

        var fastZoom = initialZoom
        for (timeMs in 6_200L..12_000L step 200L) {
            fastZoom = stabilizer.resolve(70f, timeMs).zoom
        }
        assertTrue(fastZoom <= 16.5f)

        var slowZoom = fastZoom
        for (timeMs in 12_200L..19_000L step 200L) {
            slowZoom = stabilizer.resolve(20f, timeMs).zoom
        }
        assertEquals(initialZoom, slowZoom, 0.11f)
    }

    @Test
    fun isolatedHighSpeedSampleDoesNotChangeZoomAfterRecovery() {
        val stabilizer = MapAutoZoomStabilizer()
        val initialZoom = settleAtSpeed(stabilizer, 20f)
        stabilizer.resolve(70f, 7_000L)

        for (timeMs in 7_100L..9_000L step 100L) {
            assertEquals(initialZoom, stabilizer.resolve(20f, timeMs).zoom)
        }
    }

    @Test
    fun firstGpsSpeedSpikeDoesNotChangeFallbackZoom() {
        val stabilizer = MapAutoZoomStabilizer()
        val fallbackZoom = MapCameraPolicy().resolve(0f).zoom

        assertEquals(fallbackZoom, stabilizer.resolve(70f, 0L).zoom)
        for (timeMs in 100L..500L step 100L) {
            assertEquals(fallbackZoom, stabilizer.resolve(20f, timeMs).zoom)
        }
    }

    @Test
    fun stationaryTicksReuseCachedCameraProfileInstance() {
        val stabilizer = MapAutoZoomStabilizer()
        val first = stabilizer.resolve(0f, 0L)
        val second = stabilizer.resolve(0f, 100L)
        val third = stabilizer.resolve(2f, 200L)

        assertSame(first, second)
        assertSame(first, third)
    }

    private fun settleAtSpeed(stabilizer: MapAutoZoomStabilizer, speedKmh: Float): Float {
        var zoom = 0f
        for (timeMs in 0L..6_000L step 200L) {
            zoom = stabilizer.resolve(speedKmh, timeMs).zoom
        }
        return zoom
    }
}
