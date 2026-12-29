package com.ruben.launcherruby.ui.views

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.testing.MotionTestActivity
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.ObjLongConsumer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClassicFrameBudgetTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MotionTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        instrumentation.runOnMainSync {
            parent = FrameLayout(activity)
            activity.setContentView(parent)
        }
    }

    @After fun closeHost() = instrumentation.runOnMainSync { activity.finish() }

    @Test fun realAnimationsAndSettersShareOneBudgetAndDeliverTheirFinalValues() {
        for ((level, interval, fps) in listOf(Triple(ThermalLevel.NORMAL, 34L, 30), Triple(ThermalLevel.WARM, 50L, 20))) {
            val view = attach()
            lateinit var probe: Probe
            var finalValueDrawn = false
            instrumentation.runOnMainSync {
                probe = Probe(view)
                view.setThermalLevel(level)
                view.viewTreeObserver.addOnDrawListener {
                    // The view advances the needle inside onDraw, after this listener.
                    view.post {
                        if (field(view, "displayText") == "214" && field(view, "renderedNeedleFraction") == 1f &&
                            field(view, "renderedBearing") == 1f) finalValueDrawn = true
                    }
                }
                view.setSpeed(60)
                view.setBearing(359f)
                view.setBearing(1f)
                assertEquals(true, field(view, "speedAnimActive"))
                assertEquals(true, field(view, "bearingAnimActive"))
            }
            repeat(20) { index ->
                instrumentation.runOnMainSync {
                    if (index % 2 == 0) {
                        view.setSpeed(80 + index)
                        view.setSpeedUnit(index % 4 == 0)
                    } else view.setBearing(350f + index)
                    view.setThemeColors(0xff0088cc.toInt() + index, -1)
                }
                SystemClock.sleep(8L)
            }
            instrumentation.runOnMainSync {
                view.setSpeedUnit(true)
                view.setSpeed(214)
                view.setBearing(1f)
            }
            await { finalValueDrawn && probe.pending.isEmpty() &&
                probe.frames.lastOrNull()?.speed == "214" && field(view, "speedAnimActive") == false &&
                field(view, "bearingAnimActive") == false }
            instrumentation.runOnMainSync {
                for ((before, after) in probe.frames.zipWithNext()) assertTrue("$level exceeded interval", after.time - before.time >= interval)
                for (frame in probe.frames) assertTrue("$level exceeded $fps FPS",
                    probe.frames.count { it.time >= frame.time && it.time < frame.time + 1_000L } <= fps)
                parent.removeView(view)
            }
        }
    }

    @Test fun hotCancelsThePendingAnimatedFrameAndImmediatelyAdmitsTheLatestReading() {
        val view = attach()
        lateinit var probe: Probe
        instrumentation.runOnMainSync {
            probe = Probe(view)
            view.setSpeed(60)
            view.setBearing(90f)
            view.setBearing(180f)
            probe.scheduler.request()
            assertFalse(probe.pending.isEmpty())
            view.setThermalLevel(ThermalLevel.HOT)
            assertEquals(false, field(view, "speedAnimActive"))
            assertEquals(false, field(view, "bearingAnimActive"))
            assertTrue(probe.pending.isEmpty())
            view.setSpeed(214)
            view.setBearing(null)
            assertEquals("214", probe.frames.last().speed)
            assertEquals(1f, probe.frames.last().needle, 0f)
            assertNull(probe.frames.last().bearing)
            assertTrue(probe.pending.isEmpty())
            view.setThermalLevel(ThermalLevel.WARM)
            view.setSpeed(99)
            assertEquals(true, field(view, "speedAnimActive"))
            view.setMotionActive(false)
            assertEquals(false, field(view, "speedAnimActive"))
            assertTrue(probe.pending.isEmpty())
        }
        var before = 0
        instrumentation.runOnMainSync { before = probe.frames.size }
        SystemClock.sleep(120L)
        instrumentation.runOnMainSync { assertEquals(before, probe.frames.size) }
    }

    @Test fun smallMovementsSettleWithoutAnimatorsAndUnitSwitchKeepsTheNeedleRunning() {
        val view = attach()
        instrumentation.runOnMainSync {
            view.layout(0, 0, 300, 160)
            view.setBearing(359.8f)
            view.setBearing(0.2f)
            view.setSpeed(1)
            assertEquals(false, field(view, "bearingAnimActive"))
            assertEquals(false, field(view, "speedAnimActive"))
            assertEquals(0.2f, field(view, "renderedBearing") as Float, 0.001f)
            assertEquals(1f / 180f, field(view, "renderedNeedleFraction") as Float, 0f)
            view.setSpeed(90)
            val startedAt = field(view, "speedAnimStartMs")
            view.setSpeedUnit(false)
            assertEquals(startedAt, field(view, "speedAnimStartMs"))
            assertEquals(true, field(view, "speedAnimActive"))
            parent.removeView(view)
        }
    }

    @Test fun repeatedUnavailableBearingDoesNotRequestFrames() {
        val view = attach()
        instrumentation.runOnMainSync {
            val probe = Probe(view)
            view.setThermalLevel(ThermalLevel.HOT)
            view.setBearing(90f)
            view.setBearing(null)
            val framesAfterClear = probe.frames.size
            assertTrue(probe.pending.isEmpty())
            repeat(20) { view.setBearing(null) }
            assertEquals(framesAfterClear, probe.frames.size)
            assertTrue(probe.pending.isEmpty())
            parent.removeView(view)
        }
    }

    private inner class Probe(view: ClassicSpeedometerView) {
        val frames = mutableListOf<Frame>()
        val pending = mutableSetOf<Runnable>()
        val scheduler: ViewFrameScheduler
        init {
            val slot = view.javaClass.getDeclaredField("frameScheduler").apply { isAccessible = true }
            val original = slot.get(view) as ViewFrameScheduler
            assertEquals(34L, field(original, "intervalMs"))
            original.cancel()
            val posted = mutableMapOf<Runnable, Runnable>()
            scheduler = ViewFrameScheduler(34L,
                { view.isAttachedToWindow && view.isShown && field(view, "motionActive") == true },
                LongSupplier { SystemClock.uptimeMillis() }, Runnable {
                    val gate = field(slot.get(view)!!, "gate")!!
                    frames += Frame(field(gate, "lastFrameMs") as Long, field(view, "displayText") as String,
                        field(view, "renderedNeedleFraction") as Float, field(view, "renderedBearing") as Float?)
                    view.invalidate()
                }, ObjLongConsumer { task, delay ->
                    val runner = Runnable {
                        posted.remove(task)
                        pending -= task
                        task.run()
                    }
                    posted[task] = runner
                    pending += task
                    view.postDelayed(runner, delay)
                }, Consumer { task ->
                    pending -= task
                    view.removeCallbacks(posted.remove(task) ?: task)
                })
            slot.set(view, scheduler)
        }
    }

    private data class Frame(val time: Long, val speed: String, val needle: Float, val bearing: Float?)

    private fun attach(): ClassicSpeedometerView {
        lateinit var view: ClassicSpeedometerView
        instrumentation.runOnMainSync {
            view = ClassicSpeedometerView(activity)
            parent.addView(view, FrameLayout.LayoutParams(600, 320))
        }
        await { view.isAttachedToWindow && view.isShown }
        return view
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 4_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(20L)
        }
        fail("Latest instrument value was not drawn")
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)
}
