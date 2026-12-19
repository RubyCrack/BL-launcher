package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class HomeMusicBackdropOwnershipTest {
    @Test fun cancelBetweenWorkerAndDeliveryRetainsDisplayedBackdropAndRecyclesOnlyPendingOutput() {
        val main = TestCoroutineScheduler()
        val worker = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(main))
        val context = RuntimeEnvironment.getApplication()
        val view = ImageView(context)
        FrameLayout(context).apply {
            addView(view)
            layout(0, 0, 320, 180)
        }
        val views = HomeViews().apply {
            musicAlbumBackdrop = view
            musicBackdropForegroundAnchors = HomeMusicBackdropForegroundAnchors()
        }
        val inputs = List(3) { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
        val outputs = mutableListOf<Bitmap>()
        val controller = HomeMusicBackdropController(
            views, { Prefs.BG_MODE_MUSIC }, { MusicBackgroundStylePolicy.ARTWORK }, { false },
            transitionAllowed = { false }, scope = scope, worker = StandardTestDispatcher(worker),
            render = { bitmap, _ -> bitmap.copy(Bitmap.Config.ARGB_8888, false).also(outputs::add) }
        )
        fun render(index: Int) {
            controller.onArtwork(inputs[index])
            main.runCurrent()
            worker.runCurrent()
        }
        try {
            controller.onResume()
            render(0)
            main.runCurrent()
            assertSame(outputs[0], (view.drawable as BitmapDrawable).bitmap)

            render(1)
            assertFalse(outputs[1].isRecycled)
            controller.cancelPendingArtwork()
            main.runCurrent()
            assertSame(outputs[0], (view.drawable as BitmapDrawable).bitmap)
            assertTrue(outputs[1].isRecycled)
            assertFalse(outputs[0].isRecycled)
            assertFalse(inputs[1].isRecycled)

            render(2)
            main.runCurrent()
            assertSame(outputs[2], (view.drawable as BitmapDrawable).bitmap)
        } finally {
            controller.onDestroy()
            scope.cancel()
            main.runCurrent()
            (inputs + outputs).forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test fun nullAndThrowingRenderFallBackAndAllowRetry() {
        val main = TestCoroutineScheduler()
        val worker = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(main))
        val context = RuntimeEnvironment.getApplication()
        val view = ImageView(context)
        val gradient = com.ruben.launcherruby.ui.views.AnimatedGradientView(context)
        FrameLayout(context).apply {
            addView(view)
            layout(0, 0, 320, 180)
        }
        val views = HomeViews().apply {
            musicAlbumBackdrop = view
            musicAnimatedBackground = gradient
            musicBackdropForegroundAnchors = HomeMusicBackdropForegroundAnchors()
        }
        val input = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val outputs = mutableListOf<Bitmap>()
        var mode = 2
        var attempts = 0
        val controller = HomeMusicBackdropController(
            views, { Prefs.BG_MODE_MUSIC }, { MusicBackgroundStylePolicy.ARTWORK }, { false },
            transitionAllowed = { false }, scope = scope, worker = StandardTestDispatcher(worker),
            render = { bitmap, _ ->
                attempts++
                when (mode) {
                    0 -> null
                    1 -> error("boom")
                    else -> bitmap.copy(Bitmap.Config.ARGB_8888, false).also(outputs::add)
                }
            }
        )
        fun runArtwork() {
            controller.onArtwork(input)
            main.runCurrent(); worker.runCurrent(); main.runCurrent()
        }
        try {
            controller.onResume()
            runArtwork()
            val first = outputs.first()
            assertSame(first, (view.drawable as BitmapDrawable).bitmap)
            assertEquals(android.view.View.VISIBLE, view.visibility)
            assertEquals(android.view.View.GONE, gradient.visibility)

            controller.onFallback()
            mode = 0
            runArtwork()
            assertEquals(2, attempts)
            assertNull(view.drawable)
            assertEquals(android.view.View.GONE, view.visibility)
            assertEquals(android.view.View.VISIBLE, gradient.visibility)
            assertFalse(first.isRecycled)

            mode = 1
            runArtwork()
            assertEquals(3, attempts)
            assertNull(view.drawable)
            assertEquals(android.view.View.GONE, view.visibility)
            assertEquals(android.view.View.VISIBLE, gradient.visibility)

            mode = 2
            runArtwork()
            assertEquals(4, attempts)
            assertSame(outputs.last(), (view.drawable as BitmapDrawable).bitmap)
            assertEquals(android.view.View.VISIBLE, view.visibility)
            assertEquals(android.view.View.GONE, gradient.visibility)
        } finally {
            controller.onDestroy()
            scope.cancel()
            main.runCurrent()
            if (!input.isRecycled) input.recycle()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
        }
    }
}
