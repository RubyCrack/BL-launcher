package com.ruben.launcherruby.features.maps

import android.app.Application
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MapCameraFreshnessTest {
    private val map = mockk<GoogleMap>(relaxed = true)
    private val marker = mockk<Marker>(relaxed = true)
    private val controller = MapCameraController(onAutoCenterPausedChanged = {})

    @Before fun setUp() {
        mockkStatic(CameraUpdateFactory::class)
        every { CameraUpdateFactory.newCameraPosition(any()) } returns mockk<CameraUpdate>()
        every { map.addMarker(any()) } returns marker
    }

    @After fun tearDown() {
        controller.release()
        unmockkStatic(CameraUpdateFactory::class)
    }

    private fun fix(accuracyM: Float = 5f) = Location("gps").apply {
        latitude = 40.0
        longitude = -3.0
        accuracy = accuracyM
    }

    private fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    @Test fun stationaryGpsNoiseDoesNotAnimateButAccumulatedDisplacementStillMovesTheMap() {
        controller.attachMap(map, LatLng(0.0, 0.0))
        controller.resume()
        fun report(latitudeDegrees: Double) {
            controller.updateLocation(fix(3.3f).apply {
                latitude = latitudeDegrees
                speed = 0f
            })
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
        report(40.0)
        clearMocks(map, marker, answers = false)

        report(40.000014)
        report(40.000027)
        verify(exactly = 0) { marker.position = any() }
        verify(exactly = 0) { map.animateCamera(any(), any(), any()) }
        verify(exactly = 0) { map.moveCamera(any()) }

        report(40.000041)
        verify(atLeast = 1) { marker.position = any() }
    }

    @Test fun freshFixAfterExpiryAndRealMotionBypassTheStationaryDeadband() {
        controller.attachMap(map, LatLng(0.0, 0.0))
        controller.resume()
        controller.updateLocation(fix().apply { speed = 0f })
        idle()
        controller.expireLocation()
        controller.updateLocation(fix().apply {
            latitude = 40.00001
            speed = 0f
        })
        idle()
        verify { map.addMarker(match { it.position == LatLng(40.00001, -3.0) }) }

        controller.updateLocation(fix().apply {
            latitude = 40.00002
            speed = 3f
        })
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        verify(atLeast = 1) { marker.position = LatLng(40.00002, -3.0) }
    }

    @Test fun expiryHidesMarkerAndOnlyAcceptedRealFixRestoresIt() {
        controller.attachMap(map, LatLng(0.0, 0.0))
        controller.resume()
        controller.updateLocation(fix())
        idle()
        controller.updateLocation(fix(), isReal = false)
        idle()
        verify(exactly = 1) { map.addMarker(any()) }

        controller.expireLocation()
        verify(exactly = 1) { marker.remove() }
        controller.updateLocation(fix(), isReal = false)
        controller.updateLocation(fix(100f))
        controller.pause()
        controller.resume()
        controller.centerOnCurrentLocation()
        idle()
        verify(exactly = 1) { map.addMarker(any()) }

        controller.updateLocation(fix())
        idle()
        verify(exactly = 2) { map.addMarker(any()) }
    }

    @Test fun queuedFixCannotReappearAfterExpiryAndFreshFixSurvivesDelayedAttachment() {
        controller.resume()
        controller.updateLocation(fix())
        controller.expireLocation()
        idle()
        controller.attachMap(map, LatLng(0.0, 0.0))
        verify(exactly = 0) { map.addMarker(any()) }
        controller.detachMap(map)

        controller.updateLocation(fix())
        idle()
        controller.attachMap(map, LatLng(0.0, 0.0))
        verify(exactly = 1) { map.addMarker(any()) }
    }

    @Test fun pendingFreshFixDoesNotReseedOldMarkerOnResume() {
        controller.attachMap(map, LatLng(0.0, 0.0))
        controller.resume()
        controller.updateLocation(fix())
        idle()
        controller.pause()
        controller.expireLocation()
        verify(exactly = 0) { marker.remove() }
        controller.updateLocation(fix().apply { latitude = 41.0 })
        controller.resume()
        verify(exactly = 1) { marker.remove() }
        verify(exactly = 1) { map.addMarker(any()) }
        idle()
        verify(exactly = 1) { map.addMarker(match { it.position == LatLng(41.0, -3.0) }) }
    }

    @Test fun expiredLocationDoesNotRecenterAutomaticallyAfterGesture() {
        controller.attachMap(map, LatLng(0.0, 0.0))
        controller.resume()
        controller.updateLocation(fix())
        idle()
        controller.pauseAutoCenter(SystemClock.elapsedRealtime())
        controller.expireLocation()
        clearMocks(map, answers = false)

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15))
        verify(exactly = 0) { map.moveCamera(any()) }

        controller.centerOnCurrentLocation()
        idle()
        verify(exactly = 1) { map.moveCamera(any()) }
    }
}
