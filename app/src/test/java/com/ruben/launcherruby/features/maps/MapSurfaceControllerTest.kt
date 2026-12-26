package com.ruben.launcherruby.features.maps

import android.app.Application
import android.os.Bundle
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.MapStyleOptions
import com.ruben.launcherruby.R
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Assert.assertEquals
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

    @Test
    fun onMapReady_loadsThemedCarIconDirectlyWithoutDecodingDefaultCarFirst() {
        val mapView = mockk<MapView>(relaxed = true)
        val map = mockk<GoogleMap>(relaxed = true) {
            every { setMapStyle(any()) } returns true
        }
        val assetLoader = mockk<MapAssetLoader>(relaxed = true)
        val styleSlot = slot<(MapStyleOptions) -> Unit>()
        val iconCallbacks = mutableListOf<(android.graphics.Bitmap, BitmapDescriptor) -> Unit>()
        every { assetLoader.loadStyle(R.raw.map_style_light, any(), capture(styleSlot)) } answers {}
        every { assetLoader.loadCarIcon(any(), R.drawable.ic_c4_white_solid, any()) } answers {
            iconCallbacks += thirdArg<(android.graphics.Bitmap, BitmapDescriptor) -> Unit>()
        }

        val loadedIcons = mutableListOf<BitmapDescriptor>()
        val controller = MapSurfaceController(
            context = RuntimeEnvironment.getApplication(),
            mapView = mapView,
            onMapAttached = {},
            onMapDetached = {},
            onGesture = {},
            onCarIconLoaded = { loadedIcons += it },
            onMapLoaded = {},
            onStartupPhase = { _, _ -> },
            assetLoader = assetLoader
        )
        try {
            controller.setStylePreference("light")
            controller.onMapReady(map)

            verify(exactly = 0) { assetLoader.loadCarIcon(any(), R.drawable.ic_c4, any()) }
            verify(exactly = 1) { assetLoader.loadCarIcon(any(), R.drawable.ic_c4_white_solid, any()) }

            val descriptor = mockk<BitmapDescriptor>()
            iconCallbacks[0].invoke(mockk(relaxed = true), descriptor)
            assertEquals(1, loadedIcons.size)

            styleSlot.captured.invoke(MapStyleOptions("[]"))
            assertEquals(2, iconCallbacks.size)
            iconCallbacks[1].invoke(mockk(relaxed = true), descriptor)
            // Already published matching icon must not re-publish after setMapStyle succeeds.
            assertEquals(1, loadedIcons.size)
        } finally {
            controller.release()
        }
    }

    @Test
    fun onMapReady_fallsBackToDefaultCarIconWhenStyleFailsAfterOptimisticThemedPublish() {
        val mapView = mockk<MapView>(relaxed = true)
        val map = mockk<GoogleMap>(relaxed = true) {
            every { setMapStyle(any()) } returns false
        }
        val assetLoader = mockk<MapAssetLoader>(relaxed = true)
        val styleSlot = slot<(MapStyleOptions) -> Unit>()
        val themedCallback = slot<(android.graphics.Bitmap, BitmapDescriptor) -> Unit>()
        val defaultCallback = slot<(android.graphics.Bitmap, BitmapDescriptor) -> Unit>()
        every { assetLoader.loadStyle(R.raw.map_style_light, any(), capture(styleSlot)) } answers {}
        every { assetLoader.loadCarIcon(any(), R.drawable.ic_c4_white_solid, capture(themedCallback)) } answers {}
        every { assetLoader.loadCarIcon(any(), R.drawable.ic_c4, capture(defaultCallback)) } answers {}

        val loadedIcons = mutableListOf<BitmapDescriptor>()
        val controller = MapSurfaceController(
            context = RuntimeEnvironment.getApplication(),
            mapView = mapView,
            onMapAttached = {},
            onMapDetached = {},
            onGesture = {},
            onCarIconLoaded = { loadedIcons += it },
            onMapLoaded = {},
            onStartupPhase = { _, _ -> },
            assetLoader = assetLoader
        )
        try {
            controller.setStylePreference("light")
            controller.onMapReady(map)

            val themedDescriptor = mockk<BitmapDescriptor>()
            themedCallback.captured.invoke(mockk(relaxed = true), themedDescriptor)
            assertEquals(listOf(themedDescriptor), loadedIcons)

            styleSlot.captured.invoke(MapStyleOptions("[]"))
            verify(exactly = 1) { assetLoader.loadCarIcon(any(), R.drawable.ic_c4, any()) }

            val defaultDescriptor = mockk<BitmapDescriptor>()
            defaultCallback.captured.invoke(mockk(relaxed = true), defaultDescriptor)
            assertEquals(listOf(themedDescriptor, defaultDescriptor), loadedIcons)
        } finally {
            controller.release()
        }
    }

    @Test
    fun stop_whileResumedBalancesOnPauseBeforeOnStopAndAllowsSubsequentResume() {
        val mapView = mockk<MapView>(relaxed = true)
        val controller = createController(mapView)
        try {
            controller.initialize(null)
            controller.start()
            controller.resume()
            controller.stop()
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
            mapView.onStart()
            mapView.onResume()
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
        verify(exactly = 2) { mapView.onResume() }
    }
}
