package com.ruben.launcherruby.features.maps

import android.app.Application
import android.location.Location
import android.os.Looper
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MapCameraControllerTest {
    @Test
    fun pauseAndDetachStopCameraAnimation() {
        val controller = MapCameraController(onAutoCenterPausedChanged = {})
        val map = mockk<GoogleMap>(relaxed = true)
        try {
            controller.attachMap(map, LatLng(40.0, -3.0))
            controller.resume()
            controller.pause()
            verify(exactly = 1) { map.stopAnimation() }
            controller.detachMap(map)
            verify(exactly = 2) { map.stopAnimation() }
        } finally {
            controller.release()
        }
    }

    private val capturedPositions = mutableListOf<CameraPosition>()

    @Before
    fun setUp() {
        capturedPositions.clear()
        mockkStatic(CameraUpdateFactory::class)
        every { CameraUpdateFactory.newCameraPosition(any()) } answers {
            capturedPositions += firstArg<CameraPosition>()
            mockk<CameraUpdate>(relaxed = true)
        }
    }

    @After
    fun tearDown() {
        unmockkStatic(CameraUpdateFactory::class)
    }

    @Test
    fun attachMap_seedsCarMarkerImmediatelyWhenGpsArrivedBeforeMapReady() {
        val controller = MapCameraController(onAutoCenterPausedChanged = {})
        val gpsPosition = LatLng(40.4168, -3.7038)
        val fallbackPosition = LatLng(0.0, 0.0)
        val map = mockk<GoogleMap>(relaxed = true)
        every { map.addMarker(any()) } returns mockk(relaxed = true)

        try {
            controller.resume()
            controller.updateLocation(
                Location("gps").apply {
                    latitude = gpsPosition.latitude
                    longitude = gpsPosition.longitude
                    accuracy = 5f
                    speed = 0f
                    bearing = 45f
                }
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            capturedPositions.clear()
            controller.attachMap(map, fallbackPosition)

            verify(exactly = 1) { map.addMarker(match { it.position == gpsPosition }) }
            verify(exactly = 1) { map.moveCamera(any()) }
            assertEquals(1, capturedPositions.size)
            assertEquals(gpsPosition, capturedPositions.single().target)
        } finally {
            controller.release()
        }
    }

    @Test
    fun pause_resetsAutoZoomStabilizerAndHighwayZoomProfile() {
        val controller = MapCameraController(onAutoCenterPausedChanged = {})
        val map = mockk<GoogleMap>(relaxed = true)
        every { map.addMarker(any()) } returns mockk(relaxed = true)
        val stoppedZoom = MapCameraPolicy().resolveZoom(0f)

        try {
            controller.attachMap(map, LatLng(40.0, -3.0))
            controller.resume()

            var lat = 40.0
            repeat(12) {
                lat += 0.00015
                ShadowSystemClock.advanceBy(500, TimeUnit.MILLISECONDS)
                controller.updateLocation(
                    Location("gps").apply {
                        latitude = lat
                        longitude = -3.0
                        accuracy = 5f
                        speed = 33.33f
                        bearing = 0f
                    }
                )
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            assertTrue(
                "Expected highway zoom < 16.5 before pause, got ${capturedPositions.lastOrNull()?.zoom}",
                (capturedPositions.lastOrNull()?.zoom ?: 99f) < 16.5f
            )

            controller.pause()
            capturedPositions.clear()
            controller.resume()

            assertEquals(stoppedZoom, capturedPositions.last().zoom, 0.001f)
        } finally {
            controller.release()
        }
    }

    @Test
    fun movingGpsUpdatesUseAnimateCameraOncePerFixInsteadOfMoveCamera() {
        val controller = MapCameraController(onAutoCenterPausedChanged = {})
        val map = mockk<GoogleMap>(relaxed = true)
        every { map.addMarker(any()) } returns mockk(relaxed = true)

        try {
            controller.attachMap(map, LatLng(40.0, -3.0))
            controller.resume()

            // First fix creates marker and snaps initial camera via moveCamera.
            controller.updateLocation(
                Location("gps").apply {
                    latitude = 40.0
                    longitude = -3.0
                    accuracy = 5f
                    speed = 15f
                    bearing = 0f
                }
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            ShadowSystemClock.advanceBy(1_000, TimeUnit.MILLISECONDS)
            controller.updateLocation(
                Location("gps").apply {
                    latitude = 40.00015
                    longitude = -3.0
                    accuracy = 5f
                    speed = 15f
                    bearing = 0f
                }
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            verify(atLeast = 1) { map.animateCamera(any(), any(), null) }
            // Only initial fallback + initial marker seed used moveCamera; moving follow used animateCamera.
            verify(exactly = 2) { map.moveCamera(any()) }
        } finally {
            controller.release()
        }
    }

    @Test
    fun calmModeMovingFixesAt990msKeepUsingAnimateCameraWithoutMoveCameraTeleports() {
        val controller = MapCameraController(onAutoCenterPausedChanged = {})
        val map = mockk<GoogleMap>(relaxed = true)
        every { map.addMarker(any()) } returns mockk(relaxed = true)

        try {
            controller.setCalmMode(true)
            controller.attachMap(map, LatLng(40.0, -3.0))
            controller.resume()

            // Initial fix seeds marker and camera via moveCamera.
            controller.updateLocation(
                Location("gps").apply {
                    latitude = 40.0
                    longitude = -3.0
                    accuracy = 5f
                    speed = 15f
                    bearing = 0f
                }
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            repeat(3) { step ->
                ShadowSystemClock.advanceBy(990, TimeUnit.MILLISECONDS)
                controller.updateLocation(
                    Location("gps").apply {
                        latitude = 40.0 + (step + 1) * 0.00015
                        longitude = -3.0
                        accuracy = 5f
                        speed = 15f
                        bearing = 0f
                    }
                )
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            verify(atLeast = 3) { map.animateCamera(any(), any(), null) }
            verify(exactly = 2) { map.moveCamera(any()) }
        } finally {
            controller.release()
        }
    }
}
