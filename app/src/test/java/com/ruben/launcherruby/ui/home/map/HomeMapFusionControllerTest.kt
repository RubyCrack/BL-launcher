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
    fun degradedAccuracyAndSearchingFixesKeepTunnelTickerAliveUntilDeadReckonTimeout() {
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
            assertEquals(1_200L, scheduler.lastDelayMs)

            for (step in 1..22) {
                nowMs += if (step == 1) 1_200L else 500L
                scheduler.runPending()
                assertNotNull("Ticker stopped prematurely at nowMs=$nowMs", scheduler.pending)
                assertEquals(500L, scheduler.lastDelayMs)

                if (step <= 12) {
                    controller.onGpsLocation(gpsFix(nowMs, accuracy = 85f, lat = 40.05))
                } else {
                    controller.onGnssQualityChanged(GnssFixQuality.SEARCHING)
                    controller.onGpsLocation(gpsFix(nowMs, accuracy = 5f, lat = 40.05))
                }
                assertEquals(1, realPositions.size)
                assertNotNull("Degraded GPS fix killed ticker at nowMs=$nowMs", scheduler.pending)
            }

            assertEquals(22, predictedTicks)
            assertTrue(lastPredictedLat > 40.0)

            nowMs += 500L
            scheduler.runPending()
            assertEquals(22, predictedTicks)
            assertNull("Ticker must stop after exceeding 12 s dead-reckon timeout", scheduler.pending)
        } finally {
            controller.stop()
        }
    }

    @Test
    fun disablingFusionCancelsOnlyThePendingTickAndKeepsForwardingGps() {
        val scheduler = RecordingTicker()
        var enabled = true
        var realFixes = 0
        val controller = HomeMapFusionController(
            isFusionEnabled = { enabled },
            vehicleSpeedSample = { null },
            applyRealLocation = { realFixes++ },
            applyPredictedLocation = { error("Unexpected prediction") },
            ticker = scheduler,
            elapsedRealtimeMs = { 1_000L }
        )
        controller.start()
        controller.onGpsLocation(gpsFix(1_000L))
        assertNotNull(scheduler.pending)
        enabled = false
        repeat(5) { controller.onGpsLocation(gpsFix(2_000L + it * 1_000L)) }
        controller.stop()
        assertEquals(6, realFixes)
        assertNull(scheduler.pending)
        assertEquals(1, scheduler.removals)
    }

    @Test
    fun oneHzRealGpsFixesDeferPredictionAndNeverEmitSyntheticTicks() {
        var nowMs = 1_000L
        var predictedCount = 0
        val realPositions = mutableListOf<Double>()
        val scheduler = RecordingTicker()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { null },
            applyRealLocation = { realPositions += it.latitude },
            applyPredictedLocation = { predictedCount++ },
            ticker = scheduler,
            elapsedRealtimeMs = { nowMs }
        )

        try {
            controller.start()
            repeat(5) { step ->
                controller.onGpsLocation(gpsFix(nowMs, lat = 40.0 + step * 0.0001))
                assertEquals(1_200L, scheduler.lastDelayMs)
                nowMs += 1_000L
                scheduler.advanceTo(nowMs)
            }

            assertEquals(5, realPositions.size)
            assertEquals(0, predictedCount)
        } finally {
            controller.stop()
        }
    }

    @Test
    fun gapPast1200msSwitchesToTunnelPredictionAndResetsOnRealFix() {
        var nowMs = 1_000L
        var predictedCount = 0
        val scheduler = RecordingTicker()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { SpeedSample(10f, SpeedSource.CAN, nowMs) },
            applyRealLocation = {},
            applyPredictedLocation = { predictedCount++ },
            ticker = scheduler,
            elapsedRealtimeMs = { nowMs }
        )

        try {
            controller.start()
            controller.onGpsLocation(gpsFix(nowMs, lat = 40.0))
            assertEquals(1_200L, scheduler.lastDelayMs)

            nowMs += 1_200L
            scheduler.runPending()
            assertEquals(1, predictedCount)
            assertEquals(500L, scheduler.lastDelayMs)

            nowMs += 500L
            scheduler.runPending()
            assertEquals(2, predictedCount)
            assertEquals(500L, scheduler.lastDelayMs)

            nowMs += 1_000L
            controller.onGpsLocation(gpsFix(nowMs, lat = 40.0003))
            assertEquals(1_200L, scheduler.lastDelayMs)
        } finally {
            controller.stop()
        }
    }

    @Test
    fun gpsOnlyPredictionStopsWhenSpeedExpires() {
        var nowMs = 1_000L
        var predictions = 0
        val scheduler = RecordingTicker()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = { predictions++ },
            ticker = scheduler,
            elapsedRealtimeMs = { nowMs }
        )
        try {
            controller.start()
            controller.onGpsLocation(gpsFix(nowMs))
            nowMs += 1_200
            scheduler.runPending()
            nowMs += 500
            scheduler.runPending()
            assertEquals(2, predictions)
            nowMs += 500
            scheduler.runPending()
            assertEquals(2, predictions)
            assertNull(scheduler.pending)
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
        var removals = 0
        var pending: Runnable? = null
        var lastDelayMs: Long = -1L
        private var clockMs = 1_000L
        private var dueMs = Long.MAX_VALUE

        fun advanceTo(timeMs: Long) {
            while (pending != null && dueMs <= timeMs) {
                clockMs = dueMs
                runPending()
            }
            clockMs = timeMs
        }

        override fun postDelayed(task: Runnable, delayMs: Long) {
            pending = task
            lastDelayMs = delayMs
            dueMs = clockMs + delayMs
        }

        override fun removeCallbacks(task: Runnable) {
            removals++
            if (pending === task) pending = null
        }

        fun runPending() {
            val task = requireNotNull(pending)
            pending = null
            task.run()
        }
    }
}
