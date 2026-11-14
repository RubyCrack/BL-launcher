package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import com.ruben.launcherruby.ui.common.FrameIntervalGate
import com.ruben.launcherruby.testing.MotionTestActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class InstrumentMotionVisibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MotionTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MotionTestActivity
        instrumentation.runOnMainSync {
            parent = FrameLayout(activity)
            activity.setContentView(parent)
        }
    }

    @After fun closeHost() = instrumentation.runOnMainSync { activity.finish() }

    @Test fun hidingParentStopsDemoAndItsCallbacksForTenSeconds() {
        val view = attach { AngularTachoView(activity) }
        val callbacks = AtomicInteger()
        instrumentation.runOnMainSync {
            invoke(view, "startDemoMode")
            field<ValueAnimator?>(view, "demoAnimator")!!.addUpdateListener { callbacks.incrementAndGet() }
            field<ValueAnimator>(view, "calibrationAnimator").addUpdateListener { callbacks.incrementAndGet() }
        }
        await { field<ValueAnimator?>(view, "demoAnimator")?.isRunning == true }
        instrumentation.runOnMainSync {
            parent.visibility = View.GONE
            assertStopped(field(view, "demoAnimator"))
            assertStopped(field(view, "calibrationAnimator"))
        }
        val before = callbacks.get()
        SystemClock.sleep(10_000L)
        assertEquals("Hidden instruments must not run animation callbacks", before, callbacks.get())
        instrumentation.runOnMainSync {
            assertStopped(field(view, "demoAnimator"))
            assertStopped(field(view, "calibrationAnimator"))
            parent.visibility = View.VISIBLE
        }
        await { field<ValueAnimator?>(view, "demoAnimator")?.isRunning == true }
    }

    @Test fun hidingBeforeDelayedCalibrationPreventsItsStart() {
        val view = attach { AngularTachoView(activity) }
        instrumentation.runOnMainSync { parent.visibility = View.INVISIBLE }
        SystemClock.sleep(1_500L)
        instrumentation.runOnMainSync {
            assertStopped(field(view, "calibrationAnimator"))
            assertStopped(field(view, "demoAnimator"))
        }
    }

    @Test fun hiddenTachoRestoresNewestRpmWithoutOldCalibration() {
        val view = attach { AngularTachoView(activity) }
        instrumentation.runOnMainSync {
            invoke(view, "startDemoMode")
            parent.visibility = View.GONE
            view.setRpm(1300)
            view.setRpm(4200)
            assertEquals(4200f, field<Float>(view, "rpmDisplay"), 0f)
            parent.visibility = View.VISIBLE
            assertEquals(4200f, field<Float>(view, "rpmDisplay"), 0f)
            assertStopped(field(view, "calibrationAnimator"))
            assertStopped(field(view, "demoAnimator"))
            view.setRpm(4800)
        }
        await { field<Float>(view, "rpmDisplay") == 4800f }
    }

    @Test fun hostPauseStopsTachoEvenWithVisibleWindow() {
        val view = attach { AngularTachoView(activity) }
        instrumentation.runOnMainSync {
            invoke(view, "startDemoMode")
            setMotionActive(view, false)
            assertTrue(view.isShown)
            view.setRpm(3600)
            assertStopped(field(view, "calibrationAnimator"))
            assertStopped(field(view, "demoAnimator"))
            assertEquals(3600f, field<Float>(view, "rpmDisplay"), 0f)
            setMotionActive(view, true)
            assertEquals(3600f, field<Float>(view, "rpmDisplay"), 0f)
        }
    }

    @Test fun invisibleParentStopsClassicAnimatorsAndKeepsLatestValues() {
        val view = attach { ClassicSpeedometerView(activity) }
        instrumentation.runOnMainSync {
            view.setSpeed(60)
            view.setBearing(90f)
            parent.visibility = View.INVISIBLE
            assertStopped(field(view, "speedAnimator"))
            assertStopped(field(view, "bearingAnimator"))
            view.setSpeed(130)
            view.setBearing(270f)
            assertStopped(field(view, "speedAnimator"))
            assertStopped(field(view, "bearingAnimator"))
            assertEquals(130f / 180f, field<Float>(view, "renderedNeedleFraction"), 0.001f)
            assertEquals(270f, field<Float>(view, "renderedBearing"), 0f)
            parent.visibility = View.VISIBLE
            assertEquals(130f / 180f, field<Float>(view, "renderedNeedleFraction"), 0.001f)
            assertEquals(270f, field<Float>(view, "renderedBearing"), 0f)
            view.setSpeed(90)
            view.setBearing(120f)
            assertTrue(field<ValueAnimator?>(view, "speedAnimator")?.isStarted == true)
            assertTrue(field<ValueAnimator?>(view, "bearingAnimator")?.isStarted == true)
        }
    }

    @Test fun hostPauseStopsClassicAndDoesNotReplayOldSensorValues() {
        val view = attach { ClassicSpeedometerView(activity) }
        instrumentation.runOnMainSync {
            view.setSpeed(60)
            view.setBearing(90f)
            setMotionActive(view, false)
            assertTrue(view.isShown)
            view.setSpeed(100)
            view.setBearing(180f)
            assertStopped(field(view, "speedAnimator"))
            assertStopped(field(view, "bearingAnimator"))
            setMotionActive(view, true)
            assertEquals(100f / 180f, field<Float>(view, "renderedNeedleFraction"), 0.001f)
            assertEquals(180f, field<Float>(view, "renderedBearing"), 0f)
        }
    }

    @Test fun realRpmThenZeroDoesNotRestartDemoAfterParentBecomesVisible() {
        val view = attach { AngularTachoView(activity) }
        instrumentation.runOnMainSync {
            view.setRpm(1500)
            view.setRpm(0)
            parent.visibility = View.GONE
            parent.visibility = View.VISIBLE
        }
        SystemClock.sleep(3_400L)
        instrumentation.runOnMainSync {
            assertStopped(field(view, "calibrationAnimator"))
            assertStopped(field(view, "demoAnimator"))
        }
    }

    @Test fun realRpmThenZeroDoesNotRestartDemoAfterHostResume() {
        val view = attach { AngularTachoView(activity) }
        instrumentation.runOnMainSync {
            view.setRpm(1500)
            view.setRpm(0)
            setMotionActive(view, false)
            setMotionActive(view, true)
        }
        SystemClock.sleep(3_400L)
        instrumentation.runOnMainSync {
            assertStopped(field(view, "calibrationAnimator"))
            assertStopped(field(view, "demoAnimator"))
        }
    }

    @Test fun frameRequestsShareThirtyFpsBudgetAndCancelHiddenOrDetachedDeliveries() {
        for (factory in listOf<() -> View>(
            { AngularTachoView(activity) },
            { ClassicSpeedometerView(activity) },
            { CircularGaugeView(activity).apply { configure(0f, 100f, "Test", "", android.graphics.Color.CYAN) } }
        )) {
            val view = attach(factory)
            val scheduler = field<ViewFrameScheduler>(view, "frameScheduler")
            val gate = field<FrameIntervalGate>(scheduler, "gate")
            val lastFrame = gate.javaClass.getDeclaredField("lastFrameMs").apply { isAccessible = true }
            instrumentation.runOnMainSync {
                scheduler.cancel()
                scheduler.request()
                val admittedAt = lastFrame.get(gate) as Long
                repeat(20) { scheduler.request() }
                assertEquals("Repeated requests must retain one frame deadline", admittedAt, lastFrame.get(gate))
                assertEquals(if (view is ClassicSpeedometerView) 34L else 33L, gate.delayUntilNextFrame(admittedAt))
                parent.visibility = View.GONE
                assertEquals(Long.MIN_VALUE, lastFrame.get(gate))
            }
            SystemClock.sleep(80L)
            instrumentation.runOnMainSync {
                assertEquals("Hidden queued delivery must stay cancelled", Long.MIN_VALUE, lastFrame.get(gate))
                parent.visibility = View.VISIBLE
                scheduler.request()
                assertNotEquals(Long.MIN_VALUE, lastFrame.get(gate))
                parent.removeView(view)
                assertEquals(Long.MIN_VALUE, lastFrame.get(gate))
            }
            SystemClock.sleep(80L)
            instrumentation.runOnMainSync {
                assertEquals("Detached view must not rearm its frame callback", Long.MIN_VALUE, lastFrame.get(gate))
            }
        }
    }

    private fun <T : View> attach(factory: () -> T): T {
        lateinit var view: T
        instrumentation.runOnMainSync {
            view = factory()
            parent.addView(view, FrameLayout.LayoutParams(600, 320))
        }
        await { view.isAttachedToWindow && view.isShown }
        return view
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(25L)
        }
        fail("View/animator did not reach expected state")
    }

    private fun assertStopped(animator: ValueAnimator?) {
        assertFalse("Animator must be stopped or paused", animator?.let { it.isStarted && !it.isPaused } == true)
    }

    private fun setMotionActive(view: View, active: Boolean) {
        view.javaClass.getMethod("setMotionActive", Boolean::class.javaPrimitiveType).invoke(view, active)
    }

    private fun invoke(view: View, method: String) =
        view.javaClass.getDeclaredMethod(method).apply { isAccessible = true }.invoke(view)

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(view: Any, name: String): T =
        view.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(view) as T
}
