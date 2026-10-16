package com.ruben.launcherruby.features.maps.location

import android.location.Location
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.home.map.FusionTickerScheduler
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocationFusionAdapterTest {
    @Test
    fun predictionPublishesCalculatedPositionHeadingAndCanSpeedWithoutRenewingGpsAge() = onMain {
        var nowMs = 1_000L
        var can: SpeedSample? = null
        val adapter = LocationFusionAdapter(vehicleSpeedSample = { can }, elapsedRealtimeMs = { nowMs })
        adapter.fuse(location(1_000L, bearing = 0f))
        nowMs = 2_000L
        val real = location(2_000L, bearing = 30f, latitude = LAT + 10.0 / 111_320.0)
        adapter.fuse(real)
        nowMs = 2_100L
        can = SpeedSample(20f, SpeedSource.CAN, 2_100L)

        val predicted = requireNotNull(adapter.predict())
        val fix = requireNotNull(adapter.lastFix)

        assertEquals(LocationFusionEngine.Source.DEAD_RECKONED, fix.source)
        assertEquals(fix.lat, predicted.latitude, 0.0)
        assertEquals(fix.lng, predicted.longitude, 0.0)
        assertEquals(fix.headingDeg, predicted.bearing, 0f)
        assertTrue(predicted.bearing > real.bearing)
        assertEquals(20f, predicted.speed, 0f)
        assertEquals(fix.speedMps, predicted.speed, 0f)
        assertEquals(real.elapsedRealtimeNanos, predicted.elapsedRealtimeNanos)
        assertEquals(real.time, predicted.time)
        assertEquals(real.accuracy, predicted.accuracy, 0f)
        assertEquals(real.provider, predicted.provider)
        nowMs = 2_200L
        val corrected = requireNotNull(adapter.fuse(location(2_200L, speed = 10f, bearing = 35f)))
        assertEquals(20f, corrected.speed, 0f)
        assertEquals(requireNotNull(adapter.lastFix).headingDeg, corrected.bearing, 0f)
    }

    @Test
    fun duplicateAndFutureFixDoNotPublishOrReplaceAcceptedGpsSpeedAndMetadata() = onMain {
        var nowMs = 1_000L
        val adapter = LocationFusionAdapter(vehicleSpeedSample = { null }, elapsedRealtimeMs = { nowMs })
        val accepted = location(1_000L, bearing = 90f)
        adapter.fuse(accepted)
        nowMs = 1_100L

        assertNull(adapter.fuse(location(1_000L, speed = 0f, bearing = 180f)))
        assertEquals(LocationFusionEngine.Source.HOLD, requireNotNull(adapter.lastFix).source)
        assertNull(adapter.fuse(location(9_000L, speed = 0f, bearing = 180f)))
        nowMs = 1_200L
        val predicted = requireNotNull(adapter.predict())

        assertEquals(10f, predicted.speed, 0f)
        assertEquals(90f, predicted.bearing, 0f)
        assertEquals(accepted.time, predicted.time)
        assertEquals(accepted.elapsedRealtimeNanos, predicted.elapsedRealtimeNanos)
    }

    @Test
    fun expiredFixCannotAnchorOrRefreshExistingPosition() = onMain {
        var nowMs = 50_000L
        val adapter = LocationFusionAdapter(vehicleSpeedSample = { null }, elapsedRealtimeMs = { nowMs })

        assertNull(adapter.fuse(location(1_000L)))
        assertNull(adapter.predict())
        val accepted = requireNotNull(adapter.fuse(location(50_000L)))
        nowMs = 70_000L
        assertNull(adapter.fuse(location(51_000L, latitude = LAT + 0.01)))
        assertEquals(accepted.latitude, requireNotNull(adapter.lastFix).lat, 0.0)
        assertNull(adapter.predict())
    }

    @Test
    fun missingGpsBearingHoldsPositionUntilARealHeadingArrives() = onMain {
        var nowMs = 1_000L
        val adapter = LocationFusionAdapter(vehicleSpeedSample = { null }, elapsedRealtimeMs = { nowMs })
        val real = location(1_000L).apply { removeBearing() }

        assertFalse(requireNotNull(adapter.fuse(real)).hasBearing())
        nowMs = 1_100L
        assertNull(adapter.predict())
        val hold = requireNotNull(adapter.lastFix)
        assertEquals(LocationFusionEngine.Source.HOLD, hold.source)
        assertEquals(real.latitude, hold.lat, 0.0)
        assertEquals(real.longitude, hold.lng, 0.0)
        nowMs = 1_200L
        adapter.fuse(location(nowMs, bearing = 90f))
        nowMs = 1_300L
        val prediction = requireNotNull(adapter.predict())
        assertTrue(prediction.hasBearing())
        assertEquals(90f, prediction.bearing, 0f)
        assertEquals(real.latitude, prediction.latitude, 1e-9)
        assertTrue(prediction.longitude > real.longitude)
    }

    @Test
    fun nonFiniteGpsSpeedCannotReplaceTheLastHealthySpeedSample() = onMain {
        for (speed in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            var nowMs = 1_000L
            val adapter = LocationFusionAdapter(vehicleSpeedSample = { null }, elapsedRealtimeMs = { nowMs })
            adapter.fuse(location(nowMs, bearing = 90f))
            nowMs = 1_100L
            assertEquals(10f, requireNotNull(adapter.fuse(location(nowMs, speed = speed, bearing = 90f))).speed, 0f)
            nowMs = 1_200L
            val predicted = requireNotNull(adapter.predict())
            assertEquals(10f, predicted.speed, 0f)
            assertTrue(predicted.latitude.isFinite() && predicted.longitude.isFinite())
            nowMs = 3_001L
            assertNull(adapter.predict())
        }
    }

    @Test
    fun callerMutationCannotChangePredictionTemplate() = onMain {
        var nowMs = 1_000L
        val adapter = LocationFusionAdapter(vehicleSpeedSample = { null }, elapsedRealtimeMs = { nowMs })
        val real = location(1_000L, bearing = 90f)
        val accepted = requireNotNull(adapter.fuse(real))
        real.bearing = 180f
        real.speed = 0f
        real.time = 0L
        real.elapsedRealtimeNanos = 0L
        real.accuracy = 200f
        nowMs = 1_100L

        val predicted = requireNotNull(adapter.predict())

        assertEquals(90f, predicted.bearing, 0f)
        assertEquals(10f, predicted.speed, 0f)
        assertEquals(accepted.time, predicted.time)
        assertEquals(accepted.elapsedRealtimeNanos, predicted.elapsedRealtimeNanos)
        assertEquals(accepted.accuracy, predicted.accuracy, 0f)
    }

    @Test
    fun controllerResumeWaitsForNewGpsFixDespiteFreshCanSpeed() = onMain {
        var nowMs = 1_000L
        var can = SpeedSample(10f, SpeedSource.CAN, 1_000L)
        val predicted = mutableListOf<Location>()
        val scheduler = RecordingTicker()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { can },
            applyRealLocation = {},
            applyPredictedLocation = { predicted += it },
            ticker = scheduler,
            elapsedRealtimeMs = { nowMs }
        )
        controller.onGpsLocation(location(1_000L, bearing = 0f))
        repeat(3) { controller.start() }
        nowMs = 1_100L
        scheduler.runPending()
        assertEquals(1, predicted.size)
        assertNotNull(scheduler.pending)
        controller.stop()
        nowMs = 5_000L
        can = SpeedSample(10f, SpeedSource.CAN, 5_000L)
        controller.start()
        assertNull(scheduler.pending)
        assertEquals(1, predicted.size)
        nowMs = 5_100L
        val resumedGps = location(5_100L, bearing = 90f, latitude = LAT + 0.001)
        controller.onGpsLocation(resumedGps)
        nowMs = 5_200L
        scheduler.runPending()
        val resumedPrediction = predicted.last()
        assertEquals(2, predicted.size)
        assertEquals(resumedGps.latitude, resumedPrediction.latitude, 1e-9)
        assertTrue(resumedPrediction.longitude > resumedGps.longitude)
        assertEquals(90f, resumedPrediction.bearing, 0f)
        assertEquals(resumedGps.elapsedRealtimeNanos, resumedPrediction.elapsedRealtimeNanos)
        controller.stop()
        assertNull(scheduler.pending)
    }

    @Test
    fun stationaryGpsStopsTickerAndNewMovingGpsRearmsItOnlyWhileStarted() = onMain {
        var nowMs = 1_000L
        val scheduler = RecordingTicker()
        val predicted = mutableListOf<Location>()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true }, vehicleSpeedSample = { null },
            applyRealLocation = {}, applyPredictedLocation = { predicted += it },
            ticker = scheduler, elapsedRealtimeMs = { nowMs }
        )
        try {
            controller.start()
            assertNull(scheduler.pending)
            controller.onGpsLocation(location(nowMs, speed = 0f, bearing = 90f))
            assertNull(scheduler.pending)
            nowMs = 2_000L
            controller.onGpsLocation(location(nowMs, bearing = 90f))
            assertTrue(scheduler.pending != null)
            nowMs += 100L
            scheduler.runPending()
            assertEquals(1, predicted.size)
            assertTrue(scheduler.pending != null)

            nowMs += 100L
            val stopped = location(nowMs, speed = 0f, bearing = 90f).apply {
                latitude = predicted.last().latitude
                longitude = predicted.last().longitude
            }
            controller.onGpsLocation(stopped)
            assertNull(scheduler.pending)
            repeat(5) {
                nowMs += 1_000L
                controller.onGpsLocation(Location(stopped).apply { elapsedRealtimeNanos = nowMs * 1_000_000L })
                assertNull(scheduler.pending)
            }
            controller.stop()
            nowMs += 1_000L
            controller.onGpsLocation(location(nowMs, bearing = 90f))
            assertNull(scheduler.pending)
            assertEquals(1, predicted.size)
        } finally { controller.stop() }
    }

    @Test
    fun expiredSpeedProducesHoldAndStopsReschedulingUntilNewGps() = onMain {
        var nowMs = 1_000L
        val scheduler = RecordingTicker()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true }, vehicleSpeedSample = { null },
            applyRealLocation = {}, applyPredictedLocation = { error("Expired speed must not move") },
            ticker = scheduler, elapsedRealtimeMs = { nowMs }
        )
        try {
            controller.start()
            controller.onGpsLocation(location(nowMs))
            assertTrue(scheduler.pending != null)
            nowMs = 3_001L
            scheduler.runPending()
            assertNull(scheduler.pending)
            controller.onGpsLocation(location(nowMs, speed = 0f))
            assertNull(scheduler.pending)
            nowMs += 1_000L
            controller.onGpsLocation(location(nowMs))
            assertTrue(scheduler.pending != null)
        } finally { controller.stop() }
    }

    private class RecordingTicker : FusionTickerScheduler {
        var pending: Runnable? = null
        override fun postDelayed(task: Runnable, delayMs: Long) { pending = task }
        override fun removeCallbacks(task: Runnable) { if (pending === task) pending = null }
        fun runPending() {
            val task = requireNotNull(pending)
            pending = null
            task.run()
        }
    }

    private fun location(sampledAtMs: Long, speed: Float = 10f, bearing: Float = 0f,
                         latitude: Double = LAT) = Location("gps").apply {
        this.latitude = latitude
        longitude = -3.7
        this.speed = speed
        this.bearing = bearing
        accuracy = 5f
        elapsedRealtimeNanos = sampledAtMs * 1_000_000L
        time = 1_700_000_000_000L + sampledAtMs
    }

    private fun onMain(action: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { action() }
    }

    private companion object { const val LAT = 40.0 }
}
