package com.ruben.launcherruby.features.maps

import android.animation.ValueAnimator
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.LatLng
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

/** Uses the real Android animator; no network or map renderer is needed to prove cancellation. */
@RunWith(AndroidJUnit4::class)
class MapRadarOverlayPauseTest {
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
            val active = overlay.javaClass.getDeclaredField("activeRadarRecords").apply { isAccessible = true }
                .get(overlay) as MutableMap<*, *>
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
                assertTrue(active.isEmpty())
                assertFalse(animator.isStarted)
                assertNull(animatorField.get(overlay))
            } finally {
                animator.cancel()
                markers.clear()
                overlay.liberar()
            }
        }
    }

    @Test fun pauseCancelsInfiniteAnimatorAndCannotBeUndoneByPreferenceUpdates() {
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
