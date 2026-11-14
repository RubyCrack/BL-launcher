package com.ruben.launcherruby.features.maps.location

import android.app.Application
import android.location.Location
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocationFusionAdapterExtrasTest {

    @Test
    fun gnssExtrasAreDroppedOnceSoTenHertzPredictionsNeverCloneTheBundle() {
        var nowMs = 10_000L
        val adapter = LocationFusionAdapter(vehicleSpeedSample = { null }, elapsedRealtimeMs = { nowMs })
        val raw = Location("gps").apply {
            latitude = 40.0
            longitude = -3.0
            accuracy = 5f
            speed = 10f
            bearing = 90f
            elapsedRealtimeNanos = 9_900_000_000L
            extras = Bundle().apply { putInt("satellites", 9) }
        }

        val fused = requireNotNull(adapter.fuse(raw))
        assertNull(fused.extras)
        assertEquals(9, raw.extras?.getInt("satellites"))

        nowMs = 10_100L
        val predicted = requireNotNull(adapter.predict())
        assertNull(predicted.extras)
        assertEquals("gps", predicted.provider)
    }
}
