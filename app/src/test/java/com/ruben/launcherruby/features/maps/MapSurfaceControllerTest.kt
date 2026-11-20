package com.ruben.launcherruby.features.maps

import android.app.Application
import android.os.Bundle
import com.google.android.gms.maps.MapView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MapSurfaceControllerTest {

    private fun createController(mapView: MapView): MapSurfaceController =
        MapSurfaceController(
            context = RuntimeEnvironment.getApplication(),
            mapView = mapView,
            onMapAttached = {},
            onMapDetached = {},
            onGesture = {},
            onCarIconLoaded = {},
            onMapLoaded = {},
            onStartupPhase = { _, _ -> }
        )

    @Test
    fun release_balancesOnPauseAndOnStopBeforeOnDestroy() {
        val mapView = mockk<MapView>(relaxed = true)
        val controller = createController(mapView)
        try {
            controller.initialize(null)
            controller.start()
            controller.resume()
        } finally {
            controller.release()
        }

        verifyOrder {
            mapView.onCreate(null)
            mapView.onStart()
            mapView.onResume()
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    @Test
    fun release_afterStartOnlyCallsOnStopBeforeOnDestroyWithoutOnPause() {
        val mapView = mockk<MapView>(relaxed = true)
        val controller = createController(mapView)
        try {
            controller.initialize(null)
            controller.start()
        } finally {
            controller.release()
        }

        verifyOrder {
            mapView.onCreate(null)
            mapView.onStart()
            mapView.onStop()
            mapView.onDestroy()
        }
        verify(exactly = 0) { mapView.onPause() }
    }

    @Test
    fun failedOnCreate_skipsAllLifecycleCallsAndOnDestroy() {
        val mapView = mockk<MapView>(relaxed = true)
        every { mapView.onCreate(any()) } throws IllegalStateException("MapView init failed")
        val controller = createController(mapView)
        try {
            controller.initialize(null)
            controller.start()
            controller.resume()
            controller.pause()
            controller.stop()
            controller.onLowMemory()
            controller.saveState(Bundle())
        } finally {
            controller.release()
        }

        verify(exactly = 1) { mapView.onCreate(null) }
        verify(exactly = 0) {
            mapView.onStart()
            mapView.onResume()
            mapView.onPause()
            mapView.onStop()
            mapView.onLowMemory()
            mapView.onSaveInstanceState(any())
            mapView.onDestroy()
        }
    }

    @Test
    fun release_withoutInitializeStillBalancesStartStopAndDestroy() {
        val mapView = mockk<MapView>(relaxed = true)
        val controller = createController(mapView)
        try {
            controller.start()
        } finally {
            controller.release()
        }

        verifyOrder {
            mapView.onStart()
            mapView.onStop()
            mapView.onDestroy()
        }
        verify(exactly = 0) { mapView.onPause() }
    }
}
