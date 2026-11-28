package com.ruben.launcherruby.features.maps

import android.animation.ValueAnimator
import android.location.Location
import android.os.Handler
import android.os.Looper
import com.google.android.gms.dynamic.ObjectWrapper
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.internal.IGoogleMapDelegate
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Circle
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import java.lang.reflect.Proxy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.features.maps.radar.MapRadarOverlayCoordinator
import com.ruben.launcherruby.features.maps.radar.MapRadarOverlayState
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Uses the real Android animator; no network or map renderer is needed to prove cancellation. */
@RunWith(AndroidJUnit4::class)
class MapRadarOverlayPauseTest {
    @Test fun pausedAttachmentKeepsLatestRecordsAndResumesOnlyOnce() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val fixture = PublicationFixture()
            try {
                fixture.coordinator.updateLocation(fixture.location)
                fixture.coordinator.updateRecords(listOf(fixture.record(1)))
                fixture.coordinator.attachMap(fixture.map)
                fixture.coordinator.updateRecords(listOf(fixture.record(2)))
                assertEquals(0, fixture.sdkWrites)
                assertTrue(fixture.pending.isEmpty())
                fixture.coordinator.resume()
                fixture.drainBatches()
                assertEquals(listOf("Radar 2"), fixture.addedTitles)
                val writes = fixture.sdkWrites
                fixture.coordinator.resume()
                fixture.drainBatches()
                assertEquals(writes, fixture.sdkWrites)
            } finally { fixture.close() }
        }
    }

    @Test fun pauseCancelsRemainingBatchesAndResumePublishesThePausedReplacement() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var fixture: PublicationFixture? = null
        try {
            instrumentation.runOnMainSync {
                val active = PublicationFixture()
                fixture = active
                active.coordinator.updateLocation(active.location)
                active.coordinator.updateRecords((1L..15L).map(active::record))
                active.coordinator.attachMap(active.map)
                active.coordinator.resume()
                assertEquals(3, active.pending.size)
                active.runBatch(active.pending.first())
                assertEquals(5, active.addedTitles.size)
                assertEquals(2, active.pending.size)
                active.coordinator.pause()
                assertTrue(active.pending.isEmpty())
                active.coordinator.updateRecords(listOf(active.record(99)))
                assertEquals(5, active.sdkWrites)
            }
            val queuePassed = CountDownLatch(1)
            Handler(Looper.getMainLooper()).postDelayed({ queuePassed.countDown() }, 80L)
            assertTrue(queuePassed.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                val active = requireNotNull(fixture)
                assertEquals(5, active.sdkWrites)
                active.coordinator.resume()
                active.drainBatches()
                assertEquals(listOf("Radar 1", "Radar 2", "Radar 3", "Radar 4", "Radar 5", "Radar 99"), active.addedTitles)
                val writes = active.sdkWrites
                active.coordinator.resume()
                active.drainBatches()
                assertEquals(writes, active.sdkWrites)
            }
        } finally { instrumentation.runOnMainSync { fixture?.close() } }
    }

    @Test fun lowMemoryKeepsPendingBatchesWhileTheMapIsVisible() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val fixture = PublicationFixture()
            try {
                val records = (1L..15L).map(fixture::record)
                fixture.coordinator.updateLocation(fixture.location)
                fixture.coordinator.updateRecords(records)
                fixture.coordinator.attachMap(fixture.map)
                fixture.coordinator.resume()
                fixture.runBatch(fixture.pending.first())
                assertEquals(5, fixture.addedTitles.size)

                fixture.coordinator.onLowMemory()
                fixture.coordinator.updateRecords(records)
                fixture.drainBatches()

                assertEquals(records.map { it.title }, fixture.addedTitles)
            } finally { fixture.close() }
        }
    }

    @Test fun nearbyRadarSignalsOnceUntilSelectionChangesOrIsLeft() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val fixture = PublicationFixture()
            try {
                val first = fixture.record(1)
                val second = RadarRecord(2, 40.005, -3.0, "Radar 2")
                fixture.overlay.actualizar(fixture.map, listOf(first, second))
                fixture.drainBatches()
                fixture.overlay.setAnimacionesDecorativas(true)
                fixture.overlay.animarRadarCercano(fixture.map, fixture.location)
                assertEquals(1, fixture.circlesAdded)
                fixture.finishRipple()
                assertEquals(1, fixture.circlesRemoved)
                fixture.overlay.animarRadarCercano(fixture.map, fixture.location)
                assertEquals(1, fixture.circlesAdded)

                fixture.location.latitude = 40.005
                fixture.overlay.animarRadarCercano(fixture.map, fixture.location)
                assertEquals(2, fixture.circlesAdded)
                fixture.overlay.setAnimacionesDecorativas(false)
                assertEquals(2, fixture.circlesRemoved)
                fixture.overlay.setAnimacionesDecorativas(true)
                fixture.overlay.animarRadarCercano(fixture.map, fixture.location)
                assertEquals(2, fixture.circlesAdded)

                fixture.location.latitude = 41.0
                fixture.overlay.animarRadarCercano(fixture.map, fixture.location)
                fixture.location.latitude = 40.005
                fixture.overlay.animarRadarCercano(fixture.map, fixture.location)
                assertEquals(3, fixture.circlesAdded)
            } finally { fixture.close() }
        }
    }

    /** Only SDK delegates and dispatch timing are replaced; diff, queues and pause are real. */
    private class PublicationFixture {
        val overlay = RadarOverlayManager(InstrumentationRegistry.getInstrumentation().targetContext)
        val coordinator = MapRadarOverlayCoordinator(overlay)
        val location = Location("overlay-test").apply { latitude = 40.0; longitude = -3.0 }
        val addedTitles = mutableListOf<String?>()
        var sdkWrites = 0
        var circlesAdded = 0
        var circlesRemoved = 0
        private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val handler = overlay.javaClass.getDeclaredField("handler").apply { isAccessible = true }
            .get(overlay) as Handler
        @Suppress("UNCHECKED_CAST")
        val pending = overlay.javaClass.getDeclaredField("pendientes").apply { isAccessible = true }
            .get(overlay) as MutableList<Runnable>
        val map = GoogleMap(Proxy.newProxyInstance(
            IGoogleMapDelegate::class.java.classLoader, arrayOf(IGoogleMapDelegate::class.java)
        ) { _, method, args ->
            if (method.name == "addMarker") {
                sdkWrites++
                addedTitles += (args!![0] as MarkerOptions).title
                val markerDelegate = Marker::class.java.constructors.single().parameterTypes.single()
                Proxy.newProxyInstance(markerDelegate.classLoader, arrayOf(markerDelegate)) { _, _, _ ->
                    sdkWrites++
                    null
                }
            } else if (method.name == "addCircle") {
                circlesAdded++
                val circleDelegate = Circle::class.java.constructors.single().parameterTypes.single()
                Proxy.newProxyInstance(circleDelegate.classLoader, arrayOf(circleDelegate)) { _, circleMethod, _ ->
                    if (circleMethod.parameterCount == 0 && circleMethod.returnType == Void.TYPE) circlesRemoved++
                    null
                }
            } else null
        } as IGoogleMapDelegate)

        init {
            val scopeField = overlay.javaClass.getDeclaredField("scope").apply { isAccessible = true }
            (scopeField.get(overlay) as CoroutineScope).cancel()
            scopeField.set(overlay, mainScope)
            overlay.javaClass.getDeclaredField("icono").apply { isAccessible = true }
                .set(overlay, BitmapDescriptor(ObjectWrapper.wrap(Any())))
        }

        fun record(id: Long) = RadarRecord(id, 40.0, -3.0, "Radar $id")

        fun runBatch(task: Runnable) {
            handler.removeCallbacks(task)
            task.run()
        }

        fun drainBatches() {
            while (pending.isNotEmpty()) runBatch(pending.first())
        }

        fun finishRipple() {
            val field = overlay.javaClass.getDeclaredField("rippleAnimator").apply { isAccessible = true }
            (field.get(overlay) as ValueAnimator).end()
            assertNull(field.get(overlay))
        }

        fun close() = coordinator.release()
    }

    @Test fun failedMarkerRemovalStillStopsRippleAndRemovesRemainingMarkers() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val overlay = RadarOverlayManager(instrumentation.targetContext)
            var removalAttempts = 0
            val failure = IllegalStateException("marker unavailable")
            val markerConstructor = Marker::class.java.constructors.single()
            val delegateType = markerConstructor.parameterTypes.single()
            fun marker(fail: Boolean): Marker {
                val delegate = Proxy.newProxyInstance(delegateType.classLoader, arrayOf(delegateType)) { _, _, _ ->
                    removalAttempts++
                    if (fail) throw failure
                    null
                }
                return markerConstructor.newInstance(delegate) as Marker
            }
            val infoType = Class.forName("com.ruben.launcherruby.features.maps.render.RadarOverlayManager\$InfoMarcador")
            val infoConstructor = infoType.getDeclaredConstructor(Marker::class.java, RadarRecord::class.java, LatLng::class.java)
                .apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val markers = overlay.javaClass.getDeclaredField("marcadores").apply { isAccessible = true }
                .get(overlay) as MutableMap<Long, Any>
            for (id in 1L..2L) {
                val record = RadarRecord(id, 0.0, 0.0, "Radar")
                markers[id] = infoConstructor.newInstance(marker(id == 1L), record, LatLng(0.0, 0.0))
            }
            val animatorField = overlay.javaClass.getDeclaredField("rippleAnimator").apply { isAccessible = true }
            overlay.javaClass.getDeclaredMethod("startRippleAnimator").apply { isAccessible = true }.invoke(overlay)
            val animator = animatorField.get(overlay) as ValueAnimator
            try {
                assertTrue(animator.isStarted)
                assertSame(failure, runCatching { overlay.liberar() }.exceptionOrNull())
                assertEquals(2, removalAttempts)
                assertTrue(markers.isEmpty())
                assertFalse(animator.isStarted)
                assertNull(animatorField.get(overlay))
            } finally {
                animator.cancel()
                markers.clear()
                overlay.liberar()
            }
        }
    }

    @Test fun pauseCancelsAnimatorAndCannotBeUndoneByPreferenceUpdates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val overlay = RadarOverlayManager(instrumentation.targetContext)
            val coordinator = MapRadarOverlayCoordinator(overlay)
            try {
                val stateField = coordinator.javaClass.getDeclaredField("state").apply { isAccessible = true }
                (stateField.get(coordinator) as MapRadarOverlayState).attach()
                val animatorField = overlay.javaClass.getDeclaredField("rippleAnimator").apply { isAccessible = true }
                val motionField = overlay.javaClass.getDeclaredField("animacionesDecorativas").apply { isAccessible = true }
                val start = overlay.javaClass.getDeclaredMethod("startRippleAnimator").apply { isAccessible = true }
                coordinator.setDecorativeAnimations(true)
                coordinator.resume()
                assertTrue(motionField.getBoolean(overlay))
                start.invoke(overlay)
                val running = animatorField.get(overlay) as ValueAnimator
                assertTrue(running.isStarted)
                coordinator.pause()
                assertFalse(running.isStarted)
                assertNull(animatorField.get(overlay))
                coordinator.setDecorativeAnimations(true)
                assertFalse(motionField.getBoolean(overlay))
                coordinator.resume()
                assertTrue(motionField.getBoolean(overlay))
                coordinator.pause()
                coordinator.setDecorativeAnimations(false)
                coordinator.resume()
                assertFalse(motionField.getBoolean(overlay))
            } finally {
                coordinator.release()
            }
        }
    }
}
