package com.ruben.launcherruby.ui.views

import android.content.Intent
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
class MiniEqualizerMotionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout
    private lateinit var view: MiniEqualizerView

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            MotionTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        instrumentation.runOnMainSync {
            parent = FrameLayout(activity)
            view = MiniEqualizerView(activity)
            parent.addView(view, FrameLayout.LayoutParams(120, 80))
            activity.setContentView(parent)
            view.setPlaying(true)
            view.setAnimationBudget(33L)
        }
        awaitScheduled()
    }

    @After fun closeHost() = instrumentation.runOnMainSync { activity.finish() }

    @Test fun blockedBudgetFreezesWithoutLosingPlaybackAndRecovers() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            assertFalse(field("frameScheduled") as Boolean)
            assertTrue(field("isPlaying") as Boolean)
        }
        assertStatic()
        instrumentation.runOnMainSync { view.setAnimationBudget(33L) }
        awaitScheduled()
    }

    @Test fun warmBudgetAndHotRecoveryKeepRequestedInterval() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(50L)
            assertEquals(50L, field("frameIntervalMs"))
        }
        awaitScheduled()
        instrumentation.runOnMainSync { view.setAnimationBudget(null) }
        assertStatic()
        instrumentation.runOnMainSync { view.setAnimationBudget(50L) }
        awaitScheduled()
    }

    @Test fun ancestorHideDetachAndReattachCancelAndRestoreSingleFrameOwner() {
        for (hidden in listOf(View.GONE, View.INVISIBLE)) {
            instrumentation.runOnMainSync {
                parent.visibility = hidden
                assertFalse(field("frameScheduled") as Boolean)
            }
            assertStatic()
            instrumentation.runOnMainSync { parent.visibility = View.VISIBLE }
            awaitScheduled()
        }
        instrumentation.runOnMainSync {
            parent.removeView(view)
            assertFalse(field("frameScheduled") as Boolean)
        }
        assertStatic()
        instrumentation.runOnMainSync { parent.addView(view, FrameLayout.LayoutParams(120, 80)) }
        awaitScheduled()
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            parent.visibility = View.GONE
            parent.visibility = View.VISIBLE
        }
        assertStatic()
    }

    private fun assertStatic() {
        var before = floatArrayOf()
        instrumentation.runOnMainSync { before = (field("currentHeights") as FloatArray).clone() }
        SystemClock.sleep(180L)
        instrumentation.runOnMainSync {
            assertFalse(field("frameScheduled") as Boolean)
            assertArrayEquals(before, field("currentHeights") as FloatArray, 0f)
        }
    }

    private fun awaitScheduled() {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var scheduled = false
            instrumentation.runOnMainSync { scheduled = field("frameScheduled") as Boolean }
            if (scheduled) return
            SystemClock.sleep(10L)
        }
        fail("No equalizer frame scheduled")
    }

    private fun field(name: String): Any? = view.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(view)
}
