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
        val draws = mutableListOf<Long>()
        onMain {
            view.viewTreeObserver.addOnDrawListener { draws += SystemClock.uptimeMillis() }
            view.setMusicPanelPresentation(true)
            view.configureCanvas(enabled = true, intensity = "medium")
            view.reanudarAnimador()
        }
        repeat(80) { index ->
            onMain {
                view.setColores(0xff120000.toInt() + index, 0xff000010.toInt() + index)
                view.configureCanvas(enabled = index % 3 != 0, intensity = if (index % 2 == 0) "high" else "soft")
            }
            SystemClock.sleep(12L)
        }
        SystemClock.sleep(150L)
        onMain {
            view.pausarAnimador()
            assertTrue("No animation frames drawn", draws.size > 2)
            for (start in draws) {
                assertTrue("Animation and palette drew more than 30 frames in one second",
                    draws.count { it >= start && it < start + 1_000L } <= 30)
            }
        }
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
            var phase = 0f
            onMain {
                parent.visibility = View.VISIBLE
                view.visibility = View.VISIBLE
                if (!view.isAttachedToWindow) parent.addView(view, FrameLayout.LayoutParams(320, 180))
                view.setStaticPresentation(false)
                view.reanudarAnimador()
                when (mode) {
                    0 -> view.pausarAnimador()
                    1 -> view.visibility = View.GONE
                    2 -> parent.visibility = View.GONE
                    else -> parent.removeView(view)
                }
                assertFalse(field(view, "animadorActivo") as Boolean)
                phase = field(view, "faseMs") as Float
                (field(view, "animRunnable") as Runnable).run()
            }
            SystemClock.sleep(160L)
            onMain {
                assertEquals(phase, field(view, "faseMs"))
            }
        }
        onMain {
            parent.visibility = View.VISIBLE
            parent.addView(view, FrameLayout.LayoutParams(320, 180))
            view.setStaticPresentation(true)
            view.reanudarAnimador()
            view.configureCanvas(enabled = true, intensity = "medium")
            assertFalse(field(view, "animadorActivo") as Boolean)
        }
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
