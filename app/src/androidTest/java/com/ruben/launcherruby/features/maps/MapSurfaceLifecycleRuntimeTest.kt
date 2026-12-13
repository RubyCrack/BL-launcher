package com.ruben.launcherruby.features.maps

import android.os.Bundle
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapSurfaceLifecycleRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun managerCreatesOnlyOneRendererAndCannotReattachAfterRelease() {
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            var creates = 0
            var requests = 0
            val view = object : MapView(context) {
                override fun onCreate(state: Bundle?) { creates++ }
                override fun getMapAsync(callback: OnMapReadyCallback) { requests++ }
                override fun onDestroy() {}
            }
            val manager = MapManager(context, view)
            try {
                repeat(2) { manager.inicializar(null) }
                assertSame(manager, MapManager.getInstancia())
            } finally {
                manager.liberar()
            }
            manager.inicializar(null)
            assertNotSame(manager, MapManager.getInstancia())
            assertEquals(1, creates)
            assertEquals(1, requests)
        }
    }

    @Test fun duplicateLifecycleSignalsOnlyReachTheSdkOncePerTransition() = fixture { surface, calls, _ ->
        repeat(2) { surface.start() }
        repeat(2) { surface.resume() }
        // Reverse pauses rendering; Activity.onPause then signals the same state.
        repeat(2) { surface.pause() }
        repeat(2) { surface.stop() }
        repeat(2) { surface.start() }
        repeat(2) { surface.resume() }
        repeat(2) { surface.pause() }
        repeat(2) { surface.stop() }
        assertEquals(listOf("start", "resume", "pause", "stop", "start", "resume", "pause", "stop"), calls)
    }

    @Test fun aMapCreatedWhileHiddenDoesNotPauseAnUnresumedSurface() = fixture { surface, calls, _ ->
        surface.start()
        surface.pause()
        surface.stop()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun failedTransitionsCanBeRetried() = fixture { surface, calls, fail ->
        for ((name, operation) in listOf(
            "start" to surface::start, "resume" to surface::resume,
            "pause" to surface::pause, "stop" to surface::stop
        )) {
            fail(name)
            assertThrows(IllegalStateException::class.java) { operation() }
            operation()
            operation()
        }
        assertEquals(listOf("start", "start", "resume", "resume", "pause", "pause", "stop", "stop"), calls)
    }

    private fun fixture(test: (MapSurfaceController, MutableList<String>, (String) -> Unit) -> Unit) {
        instrumentation.runOnMainSync {
            val calls = mutableListOf<String>()
            var failure: String? = null
            fun record(name: String) {
                calls += name
                if (failure == name) {
                    failure = null
                    error("Simulated SDK failure: $name")
                }
            }
            val mapView = object : MapView(instrumentation.targetContext) {
                override fun onStart() = record("start")
                override fun onResume() = record("resume")
                override fun onPause() = record("pause")
                override fun onStop() = record("stop")
                override fun onDestroy() {}
            }
            val surface = MapSurfaceController(instrumentation.targetContext, mapView,
                onMapAttached = {}, onMapDetached = {}, onGesture = {}, onCarIconLoaded = {},
                onMapLoaded = {}, onStartupPhase = { _, _ -> })
            try { test(surface, calls) { failure = it } }
            finally { surface.release() }
        }
    }
}
