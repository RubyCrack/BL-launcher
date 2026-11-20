package com.ruben.launcherruby.features.maps.location

import android.app.Application
import android.location.Location
import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocationFusionAdapterTest {

    @Test
    fun networkProviderPassesThroughWhileGnssQualityIsSearching() {
        var nowMs = 1_000L
        val adapter = LocationFusionAdapter(
            vehicleSpeedSample = { SpeedSample(10f, SpeedSource.CAN, nowMs) },
            elapsedRealtimeMs = { nowMs }
        )
        adapter.updateGnssQuality(GnssFixQuality.LOCKED)
        assertNotNull(adapter.fuse(location(LocationManager.GPS_PROVIDER, nowMs, bearing = 90f)))

        adapter.updateGnssQuality(GnssFixQuality.SEARCHING)
        nowMs = 2_000L
        assertNull(adapter.fuse(location(LocationManager.GPS_PROVIDER, nowMs, lat = 40.002)))
        assertEquals(LocationFusionEngine.Source.GPS_RAW, requireNotNull(adapter.lastFix).source)

        nowMs = 2_500L
        val network = location(LocationManager.NETWORK_PROVIDER, nowMs, lat = 40.0001, accuracy = 20f).apply {
            removeBearing()
        }
        val fused = requireNotNull(adapter.fuse(network))
        assertEquals(LocationFusionEngine.Source.GPS_CORRECTED, requireNotNull(adapter.lastFix).source)
        assertTrue(fused.latitude > 40.0)
    }

    @Test
    fun degradedGpsFixPreservesMovingLastFixAndElapsedDeadReckoningTime() {
        var nowMs = 1_000L
        val adapter = LocationFusionAdapter(
            vehicleSpeedSample = { SpeedSample(10f, SpeedSource.CAN, nowMs) },
            elapsedRealtimeMs = { nowMs }
        )
        adapter.updateGnssQuality(GnssFixQuality.LOCKED)
        assertNotNull(adapter.fuse(location(LocationManager.GPS_PROVIDER, nowMs, bearing = 0f)))

        nowMs = 1_500L
        assertNull(adapter.fuse(location(LocationManager.GPS_PROVIDER, nowMs, accuracy = 80f, lat = 40.01)))
        val keptFix = requireNotNull(adapter.lastFix)
        assertEquals(LocationFusionEngine.Source.GPS_RAW, keptFix.source)
        assertEquals(10f, keptFix.speedMps, 0f)

        nowMs = 2_000L
        val predicted = requireNotNull(adapter.predict())
        assertEquals(40.0 + 10.0 / 111_320.0, predicted.latitude, 1e-6)
    }

    @Test
    fun predictPreservesHeadingWhenLatestRealFixHasNoBearingAndReusesLocationInstance() {
        var nowMs = 1_000L
        val adapter = LocationFusionAdapter(
            vehicleSpeedSample = { SpeedSample(10f, SpeedSource.CAN, nowMs) },
            elapsedRealtimeMs = { nowMs }
        )
        assertNotNull(adapter.fuse(location(LocationManager.GPS_PROVIDER, nowMs, bearing = 90f)))

        nowMs = 2_000L
        val withoutBearing = location(LocationManager.NETWORK_PROVIDER, nowMs, lat = 40.0, lng = -3.6999, accuracy = 15f).apply {
            removeBearing()
        }
        assertNotNull(adapter.fuse(withoutBearing))

        nowMs = 2_100L
        val firstPrediction = requireNotNull(adapter.predict())
        assertTrue(firstPrediction.hasBearing())
        assertEquals(90f, firstPrediction.bearing, 0f)
        assertEquals(LocationManager.NETWORK_PROVIDER, firstPrediction.provider)

        nowMs = 2_200L
        val secondPrediction = requireNotNull(adapter.predict())
        assertSame(firstPrediction, secondPrediction)
        assertTrue(secondPrediction.hasBearing())
        assertEquals(90f, secondPrediction.bearing, 0f)
    }

    private fun location(
        provider: String,
        sampledAtMs: Long,
        lat: Double = 40.0,
        lng: Double = -3.7,
        accuracy: Float = 5f,
        speed: Float = 10f,
        bearing: Float = 0f
    ): Location = Location(provider).apply {
        latitude = lat
        longitude = lng
        this.accuracy = accuracy
        this.speed = speed
        this.bearing = bearing
        elapsedRealtimeNanos = sampledAtMs * 1_000_000L
        time = 1_700_000_000_000L + sampledAtMs
    }
}
