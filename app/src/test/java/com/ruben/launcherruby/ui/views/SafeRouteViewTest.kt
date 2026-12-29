package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.features.maps.RadarPosition
import android.animation.ValueAnimator
import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafeRouteViewTest {

    private fun field(view: SafeRouteView, name: String): Any? =
        SafeRouteView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(view)

    @Test
    fun `repeated setData with unchanged inputs avoids presentation churn and invalidate`() {
        withAttachedSafeRouteView { view, _ ->
            view.setData(
                radarTitle = "Radar A-62",
                radarDistance = "300 m",
                radarAhead = true,
                radarStatus = RadarRuntimeStatus.READY,
                position = RadarPosition.FRESH,
                rangeKm = 420,
                recordingBadge = SafeRouteLogBadgeState.IDLE
            )

            val initialPresentation = field(view, "radarPresentation")
            val initialBadgeState = field(view, "logBadgeState")
            val initialContentDescription = view.contentDescription
            shadowOf(view).clearWasInvalidated()

            view.setData(
                radarTitle = "Radar A-62",
                radarDistance = "300 m",
                radarAhead = true,
                radarStatus = RadarRuntimeStatus.READY,
                position = RadarPosition.FRESH,
                rangeKm = 420,
                recordingBadge = SafeRouteLogBadgeState.IDLE
            )

            assertFalse(shadowOf(view).wasInvalidated())
            assertSame(initialPresentation, field(view, "radarPresentation"))
            assertSame(initialBadgeState, field(view, "logBadgeState"))
            assertSame(initialContentDescription, view.contentDescription)

            assertSame(
                SafeRouteLogBadgeState.resolve(canLogActive = true, perfLogActive = false, fpsLogActive = false),
                SafeRouteLogBadgeState.resolve(canLogActive = true, perfLogActive = false, fpsLogActive = false)
            )
        }
    }

    @Test
    fun `setMotionActive false cancels active badge animators and snaps color and scale`() {
        assertStopMotionCancelsAndSnaps { view, _ ->
            view.setMotionActive(false)
        }
    }

    @Test
    fun `thermal hot cancels active badge animators and snaps color and scale`() {
        assertStopMotionCancelsAndSnaps { view, _ ->
            view.setThermalLevel(ThermalLevel.HOT)
        }
    }

    @Test
    fun `visibility gone cancels active badge animators and snaps color and scale`() {
        assertStopMotionCancelsAndSnaps { view, _ ->
            view.visibility = View.GONE
        }
    }

    @Test
    fun `compact view scales status messages so they do not truncate to short stubs`() {
        withAttachedSafeRouteView { view, _ ->
            for (status in listOf("SIN POSICIÓN GPS", "GPS IMPRECISO")) {
                val position = if (status == "GPS IMPRECISO") {
                    com.ruben.launcherruby.features.maps.RadarPosition.IMPRECISE
                } else {
                    com.ruben.launcherruby.features.maps.RadarPosition.MISSING
                }
                view.setData(
                    radarTitle = null,
                    radarDistance = null,
                    radarAhead = false,
                    radarStatus = com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus.READY,
                    position = position,
                    rangeKm = 500
                )
                val rendered = field(view, "radarPrimaryText") as String
                assertEquals(status, rendered)
            }
        }
    }

    @Test
    fun `detaching from window cancels active badge animators and snaps color and scale`() {
        assertStopMotionCancelsAndSnaps { view, parent ->
            parent.removeView(view)
        }
    }

    @Test
    fun `setData with unchanged badge state while color animator is running does not clobber currentBadgeColor`() {
        withAttachedSafeRouteView { view, _ ->
            view.setData(null, null, radarAhead = false, canLogActive = false, rangeKm = 500)
            view.setData(null, null, radarAhead = false, canLogActive = true, rangeKm = 500)

            val looper = shadowOf(Looper.getMainLooper())
            repeat(3) { looper.idleFor(FRAME_DURATION) }

            val runningColorAnim = field(view, "badgeColorAnimator") as? ValueAnimator
            assertTrue("Expected badgeColorAnimator to be running", runningColorAnim?.isRunning == true)

            val midFlightColor = field(view, "currentBadgeColor") as Int
            assertNotEquals(COLOR_IDLE, midFlightColor)
            assertNotEquals(COLOR_AHEAD, midFlightColor)

            view.setData(null, null, radarAhead = false, canLogActive = true, rangeKm = 499)

            assertTrue((field(view, "badgeColorAnimator") as? ValueAnimator)?.isRunning == true)
            assertEquals(midFlightColor, field(view, "currentBadgeColor") as Int)

            repeat(20) { looper.idleFor(FRAME_DURATION) }
            assertEquals(COLOR_AHEAD, field(view, "currentBadgeColor") as Int)
        }
    }

    private fun assertStopMotionCancelsAndSnaps(stopAction: (SafeRouteView, FrameLayout) -> Unit) {
        withAttachedSafeRouteView { view, parent ->
            view.setData(null, null, radarAhead = false, canLogActive = false)
            view.setData(null, null, radarAhead = false, canLogActive = true)

            val looper = shadowOf(Looper.getMainLooper())
            repeat(3) { looper.idleFor(FRAME_DURATION) }

            val colorAnim = field(view, "badgeColorAnimator") as? ValueAnimator
            val scaleAnim = field(view, "badgeScaleAnimator") as? ValueAnimator
            assertTrue("Expected badgeColorAnimator to be running", colorAnim?.isRunning == true)
            assertTrue("Expected badgeScaleAnimator to be running", scaleAnim?.isRunning == true)

            stopAction(view, parent)

            assertNull(field(view, "badgeColorAnimator"))
            assertNull(field(view, "badgeScaleAnimator"))
            assertFalse(colorAnim!!.isRunning)
            assertFalse(scaleAnim!!.isRunning)
            assertEquals(COLOR_AHEAD, field(view, "currentBadgeColor") as Int)
            assertEquals(1f, field(view, "badgeScale") as Float, 0f)
        }
    }

    private fun withAttachedSafeRouteView(block: (SafeRouteView, FrameLayout) -> Unit) {
        val getScaleMethod = ValueAnimator::class.java.getDeclaredMethod("getDurationScale")
        val setScaleMethod = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        val previousScale = getScaleMethod.invoke(null) as Float
        setScaleMethod.invoke(null, 1f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val view = SafeRouteView(host.get())
            val parent = FrameLayout(host.get()).apply {
                addView(view, FrameLayout.LayoutParams(320, 120))
            }
            host.get().setContentView(parent)
            host.visible()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Expected view to be attached to window", view.isAttachedToWindow)
            assertEquals(View.VISIBLE, view.windowVisibility)
            assertTrue(view.isShown)
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(FRAME_DURATION)
            block(view, parent)
        } finally {
            host.pause().stop().destroy()
            ShadowChoreographer.reset()
            setScaleMethod.invoke(null, previousScale)
        }
    }

    private companion object {
        private val FRAME_DURATION = Duration.ofMillis(16)
        private const val COLOR_IDLE = 0xFFFF7043.toInt()
        private const val COLOR_AHEAD = 0xFFFFA726.toInt()
    }
}
