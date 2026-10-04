package com.ruben.launcherruby.features.maps

import android.animation.ValueAnimator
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
