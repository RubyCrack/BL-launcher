package com.ruben.launcherruby.ui.views

import android.content.Intent
import android.graphics.LinearGradient
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
class AnimatedGradientRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout
    private lateinit var view: AnimatedGradientView

    @Before fun open() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MotionTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        onMain {
            parent = FrameLayout(activity)
            view = AnimatedGradientView(activity).apply { pausarAnimador() }
            parent.addView(view, FrameLayout.LayoutParams(320, 180))
            activity.setContentView(parent)
        }
        instrumentation.waitForIdleSync()
    }
    @After fun close() = onMain { activity.finish() }

    @Test fun pausedPresentationUsesStaticShaderAndHasNoPeriodicDrawing() {
        var draws = 0
        var phase = 0f
        onMain {
            assertTrue((field(view, "paint") as Paint).shader is LinearGradient)
            view.viewTreeObserver.addOnDrawListener { draws++ }
            phase = field(view, "faseMs") as Float
        }
        SystemClock.sleep(220L)
        instrumentation.waitForIdleSync()
        val settled = draws
        SystemClock.sleep(220L)
        onMain {
            assertEquals(settled, draws)
            assertEquals(phase, field(view, "faseMs"))
            assertFalse(field(view, "animadorActivo") as Boolean)
        }
    }

    @Test fun animationAndPaletteBurstsShareOneFrameBudget() {
        lateinit var probe: Probe
        onMain { probe = Probe(); view.reanudarAnimador(); view.setCanvasMode(true) }
        repeat(50) { index ->
            onMain {
                view.setColores(0xff120000.toInt() + index, 0xff000010.toInt() + index)
                view.setCanvasIntensity(if (index % 2 == 0) "high" else "soft")
                view.setCanvasMode(index % 3 != 0)
            }
            SystemClock.sleep(5L)
        }
        SystemClock.sleep(150L)
        onMain {
            view.pausarAnimador()
            assertTrue("No frames admitted", probe.frames.size > 2)
            for ((before, after) in probe.frames.zipWithNext()) assertTrue("Frames $before → $after", after - before >= 34L)
            for (start in probe.frames) assertTrue(probe.frames.count { it >= start && it < start + 1000L } <= 30)
            assertTrue(probe.pending.isEmpty())
        }
    }

    @Test fun animationTickWaitsForTheFrameBudgetAlreadyUsedByAPaletteChange() = onMain {
        val probe = Probe(LongSupplier { 0L })
        view.reanudarAnimador()
        probe.scheduler.cancel()
        view.setColores(0xff120010.toInt(), 0xff000020.toInt())
        assertEquals(2, probe.frames.size)
        assertTrue(probe.pending.isEmpty())

        view.javaClass.getDeclaredField("ultimoTickMs").apply { isAccessible = true }
            .setLong(view, SystemClock.uptimeMillis() - 150L)
        (field(view, "animRunnable") as Runnable).run()

        assertEquals(2, probe.frames.size)
        assertEquals(1, probe.pending.size)
        view.pausarAnimador()
    }

    @Test fun animationStateFollowsVisibilityAndStaticPresentation() = onMain {
        val transitions = mutableListOf<Boolean>()
        view.onAnimationChanged = { transitions += view.isAnimating }
        view.reanudarAnimador()
        parent.visibility = View.GONE
        parent.visibility = View.VISIBLE
        view.setStaticPresentation(true)
        view.reanudarAnimador()
        parent.removeView(view)
        assertEquals(listOf(true, false, true, false), transitions)
    }

    @Test fun pauseVisibilityAndDetachCancelEvenLateCallbacksWithoutLosingPaletteLock() {
        for (mode in 0..3) {
            lateinit var probe: Probe
            var phase = 0f
            var frames = 0
            onMain {
                parent.visibility = View.VISIBLE
                view.visibility = View.VISIBLE
                if (!view.isAttachedToWindow) parent.addView(view, FrameLayout.LayoutParams(320, 180))
                view.setStaticPresentation(false)
                view.reanudarAnimador()
                probe = Probe()
                probe.scheduler.request()
                probe.scheduler.request()
                when (mode) {
                    0 -> view.pausarAnimador()
                    1 -> view.visibility = View.GONE
                    2 -> parent.visibility = View.GONE
                    else -> parent.removeView(view)
                }
                assertFalse(field(view, "animadorActivo") as Boolean)
                assertTrue(probe.pending.isEmpty())
                phase = field(view, "faseMs") as Float
                frames = probe.frames.size
                (field(view, "animRunnable") as Runnable).run()
            }
            SystemClock.sleep(160L)
            onMain {
                assertEquals(phase, field(view, "faseMs"))
                assertEquals(frames, probe.frames.size)
                assertTrue(probe.pending.isEmpty())
            }
        }
        onMain {
            parent.visibility = View.VISIBLE
            parent.addView(view, FrameLayout.LayoutParams(320, 180))
            view.setStaticPresentation(true)
            view.reanudarAnimador()
            view.setCanvasMode(true)
            assertFalse(field(view, "animadorActivo") as Boolean)
        }
    }

    private inner class Probe(private val clock: LongSupplier = LongSupplier { SystemClock.uptimeMillis() }) {
        val frames = mutableListOf<Long>()
        val pending = mutableSetOf<Runnable>()
        val scheduler: ViewFrameScheduler
        init {
            val slot = view.javaClass.getDeclaredField("frameScheduler").apply { isAccessible = true }
            (slot.get(view) as ViewFrameScheduler).cancel()
            val posted = mutableMapOf<Runnable, Runnable>()
            scheduler = ViewFrameScheduler(100L, { field(view, "animadorActivo") == true },
                clock, Runnable { frames += clock.asLong; view.invalidate() },
                ObjLongConsumer { task, delay ->
                    val runner = Runnable {
                        posted.remove(task)
                        pending -= task
                        task.run()
                    }
                    posted[task] = runner
                    pending += task
                    view.postDelayed(runner, delay)
                },
                Consumer { task ->
                    pending -= task
                    view.removeCallbacks(posted.remove(task) ?: task)
                })
            slot.set(view, scheduler)
        }
    }
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
