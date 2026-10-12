package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.testing.MotionTestActivity
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeVinylVisibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout
    private lateinit var card: AlbumArtCardView
    private lateinit var scope: LifecycleCoroutineScope
    private lateinit var controller: HomeVinylController

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MotionTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MotionTestActivity
        instrumentation.runOnMainSync {
            parent = FrameLayout(activity)
            card = AlbumArtCardView(ContextThemeWrapper(activity,
                com.google.android.material.R.style.Theme_MaterialComponents))
            parent.addView(card, FrameLayout.LayoutParams(200, 200))
            activity.setContentView(parent)
            scope = TestOwner().lifecycleScope
            controller = HomeVinylController(
                port = AndroidHomeVinylPort(scope) { card },
                vinylEnabled = { true },
                stateProvider = { MusicManager.MusicState(reproduciendo = true) },
                timestampProvider = { SystemClock.elapsedRealtime() },
                isHostAvailable = { !activity.isFinishing }
            )
        }
        await { card.isAttachedToWindow && card.isShown }
        instrumentation.runOnMainSync { controller.onResume() }
        await { card.rotation > 0f && card.layerType == View.LAYER_TYPE_HARDWARE }
    }

    @After fun closeHost() = instrumentation.runOnMainSync {
        controller.onDestroy()
        scope.cancel()
        activity.finish()
    }

    @Test fun ancestorGoneAndInvisibleStopAndShowingRestartsWithoutMusicEvent() {
        for (hidden in listOf(View.GONE, View.INVISIBLE)) {
            instrumentation.runOnMainSync { parent.visibility = hidden }
            await { card.layerType == View.LAYER_TYPE_NONE }
            assertRotationStaysStill()
            instrumentation.runOnMainSync { parent.visibility = View.VISIBLE }
            await { card.layerType == View.LAYER_TYPE_HARDWARE }
            assertRotationAdvances()
        }
    }

    @Test fun targetHideAndDetachStopAndReattachRestarts() {
        instrumentation.runOnMainSync { card.visibility = View.GONE }
        await { card.layerType == View.LAYER_TYPE_NONE }
        assertRotationStaysStill()
        instrumentation.runOnMainSync { card.visibility = View.VISIBLE }
        await { card.layerType == View.LAYER_TYPE_HARDWARE }
        instrumentation.runOnMainSync {
            parent.removeView(card)
            assertEquals(View.LAYER_TYPE_NONE, card.layerType)
        }
        assertRotationStaysStill()
        instrumentation.runOnMainSync { parent.addView(card, FrameLayout.LayoutParams(200, 200)) }
        await { card.layerType == View.LAYER_TYPE_HARDWARE }
        assertRotationAdvances()
    }

    @Test fun hiddenFrameBeforeTraversalCannotLoseVisibleRestart() {
        instrumentation.runOnMainSync {
            parent.visibility = View.INVISIBLE
            assertEquals(View.LAYER_TYPE_NONE, card.layerType)
            parent.visibility = View.VISIBLE
        }
        await { card.layerType == View.LAYER_TYPE_HARDWARE }
        assertRotationAdvances()
    }

    @Test fun pauseAndDestroyRemoveObserversAndCannotRestartFromViewEvents() {
        lateinit var pausedObserver: Any
        instrumentation.runOnMainSync {
            pausedObserver = visibilityWork()!!
            controller.onPause()
            assertNull(visibilityWork())
            assertObserverRemoved(pausedObserver)
            assertEquals(View.LAYER_TYPE_NONE, card.layerType)
            parent.visibility = View.GONE
            parent.visibility = View.VISIBLE
        }
        assertRotationStaysStill()
        instrumentation.runOnMainSync { controller.onResume() }
        await { card.layerType == View.LAYER_TYPE_HARDWARE }
        instrumentation.runOnMainSync {
            val destroyedObserver = visibilityWork()!!
            controller.onDestroy()
            assertNull(visibilityWork())
            assertObserverRemoved(destroyedObserver)
            parent.removeView(card)
            parent.addView(card)
            controller.onResume()
            assertEquals(View.LAYER_TYPE_NONE, card.layerType)
        }
        assertRotationStaysStill()
    }

    @Test fun rotatingCardDoesNotPollVisibilityOnWindowDraws() {
        var callbacks = 0
        lateinit var delegate: (Boolean) -> Unit
        instrumentation.runOnMainSync {
            delegate = card.onRenderingVisibilityChanged!!
            card.onRenderingVisibilityChanged = { visible -> callbacks++; delegate(visible) }
        }
        try {
            assertRotationAdvances()
            assertRotationAdvances()
            instrumentation.runOnMainSync { assertEquals(0, callbacks) }
        } finally {
            instrumentation.runOnMainSync { card.onRenderingVisibilityChanged = delegate }
        }
    }

    private fun visibilityWork(): Any? = field(controller, "visibilityWork")

    private fun assertObserverRemoved(observer: Any) {
        assertEquals(true, field(observer, "canceled"))
        assertNull(card.onRenderingVisibilityChanged)
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun rotation(): Float {
        var result = 0f
        instrumentation.runOnMainSync { result = card.rotation }
        return result
    }

    private fun assertRotationStaysStill() {
        val before = rotation()
        SystemClock.sleep(150L)
        assertEquals(before, rotation(), 0f)
    }

    private fun assertRotationAdvances() {
        val before = rotation()
        await { card.rotation != before }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(25L)
        }
        var state = ""
        instrumentation.runOnMainSync {
            val observer = visibilityWork()
            state = "attached=${card.isAttachedToWindow} shown=${card.isShown} " +
                "window=${card.windowVisibility} layer=${card.layerType} " +
                "controllerVisible=${field(controller, "renderingVisible")} " +
                "observerActive=${observer != null}"
        }
        fail("Vinyl visibility did not reach expected state: $state")
    }

    private class TestOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }
}
