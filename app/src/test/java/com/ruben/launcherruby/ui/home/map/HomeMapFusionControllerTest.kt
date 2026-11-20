package com.ruben.launcherruby.ui.home.map

import android.app.Application
import android.location.Location
import android.location.LocationManager
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.SpeedSample
import com.ruben.launcherruby.features.maps.location.SpeedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMapFusionControllerTest {

    @Test
    fun degradedAccuracyAndSearchingFixesKeepTenHzTickerAliveUntilDeadReckonTimeout() {
        var nowMs = 1_000L
        val scheduler = RecordingTicker()
        val realPositions = mutableListOf<Double>()
        var predictedTicks = 0
        var lastPredictedLat = Double.NaN
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { SpeedSample(10f, SpeedSource.CAN, nowMs) },
            applyRealLocation = { realPositions += it.latitude },
            applyPredictedLocation = {
                predictedTicks++
                lastPredictedLat = it.latitude
            },
            ticker = scheduler,
            elapsedRealtimeMs = { nowMs }
        )

        try {
            controller.start()
            controller.onGnssQualityChanged(GnssFixQuality.LOCKED)
            controller.onGpsLocation(gpsFix(nowMs, accuracy = 5f, bearing = 0f))
            assertEquals(1, realPositions.size)
            assertNotNull(scheduler.pending)

            for (step in 1..120) {
                nowMs += 100L
                scheduler.runPending()
                assertNotNull("Ticker stopped prematurely at nowMs=$nowMs", scheduler.pending)

                if (step % 10 == 0) {
                    if (step <= 60) {
                        controller.onGpsLocation(gpsFix(nowMs, accuracy = 85f, lat = 40.05))
                    } else {
                        controller.onGnssQualityChanged(GnssFixQuality.SEARCHING)
                        controller.onGpsLocation(gpsFix(nowMs, accuracy = 5f, lat = 40.05))
                    }
                    assertEquals(1, realPositions.size)
                    assertNotNull("Degraded GPS fix killed ticker at nowMs=$nowMs", scheduler.pending)
                }
            }

            assertEquals(120, predictedTicks)
            assertTrue(lastPredictedLat > 40.0)

            nowMs += 100L
            scheduler.runPending()
            assertEquals(120, predictedTicks)
            assertNull("Ticker must stop after exceeding 12 s dead-reckon timeout", scheduler.pending)
        } finally {
            controller.stop()
        }
    }

    private fun gpsFix(
        sampledAtMs: Long,
        accuracy: Float = 5f,
        lat: Double = 40.0,
        bearing: Float = 0f
    ): Location = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = lat
        longitude = -3.7
        this.accuracy = accuracy
        speed = 10f
        this.bearing = bearing
        elapsedRealtimeNanos = sampledAtMs * 1_000_000L
        time = 1_700_000_000_000L + sampledAtMs
    }

    private class RecordingTicker : FusionTickerScheduler {
        var pending: Runnable? = null

        override fun postDelayed(task: Runnable, delayMs: Long) {
            pending = task
        }

        override fun removeCallbacks(task: Runnable) {
            if (pending === task) pending = null
        }

        fun runPending() {
            val task = requireNotNull(pending)
            pending = null
            task.run()
        }
    }
}
