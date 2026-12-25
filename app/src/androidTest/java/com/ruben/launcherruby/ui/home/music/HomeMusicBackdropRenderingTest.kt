package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.view.View
import android.widget.ImageView
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMusicBackdropRenderingTest {
    private companion object {
        fun requestKey(artwork: ArtworkIdentity) = HomeMusicBackdropRequestKey(
            artwork = artwork,
            geometry = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CLASSIC, 320, 180)
        )
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class RecordingImageView(context: Context) : ImageView(context) {
        var bitmapWrites = 0
        var clears = 0
        var failNextBitmapWrite = false
        override fun setImageBitmap(bitmap: Bitmap?) {
            if (failNextBitmapWrite) {
                failNextBitmapWrite = false
                throw OutOfMemoryError("Simulated presentation allocation failure")
            }
            bitmapWrites++
            super.setImageBitmap(bitmap)
        }
        override fun setImageDrawable(drawable: Drawable?) {
            if (drawable == null) clears++
            super.setImageDrawable(drawable)
        }
    }
    private class Fixture {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = RecordingImageView(context)
        val views = HomeViews().apply { musicAlbumBackdrop = image }
        var mode = Prefs.BG_MODE_MUSIC
        var style = MusicBackgroundStylePolicy.ARTWORK
        var allowTransition = true
        val controller = HomeMusicBackdropController(views,
            { mode }, { style }, { false }, transitionAllowed = { allowTransition })
        val bitmaps = mutableListOf<Bitmap>()
        fun present(crossfade: Boolean = false): Bitmap {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            bitmaps += bitmap
            val field = HomeMusicBackdropController::class.java.getDeclaredField("backdropState").apply { isAccessible = true }
            val state = field.get(controller) as HomeMusicBackdropState
            state.resume()
            state.complete(state.begin(requestKey(ArtworkIdentity(System.identityHashCode(bitmap), bitmap.generationId)))!!)
            HomeMusicBackdropController::class.java.getDeclaredMethod("showBackdrop", Bitmap::class.java, Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(controller, bitmap, crossfade)
            return bitmap
        }
        fun cleanup() {
            controller.onDestroy()
            bitmaps.forEach { it.recycle() }
        }
    }
    private fun withFixture(action: (Fixture) -> Unit) = instrumentation.runOnMainSync {
        val f = Fixture()
        try { action(f) } finally { f.cleanup() }
    }

    @Test fun repeatedReapplyDoesNotReassignTheSameBitmap() = withFixture { f ->
        val bitmap = f.present()
        val drawable = f.image.drawable
        f.image.bitmapWrites = 0
        repeat(20) { f.controller.reapplyPresentation() }
        assertEquals(0, f.image.bitmapWrites)
        assertSame(drawable, f.image.drawable)
        assertSame(bitmap, (f.image.drawable as BitmapDrawable).bitmap)
        assertEquals(View.VISIBLE, f.image.visibility)
    }

    @Test fun reapplyRestoresExternallyReplacedDrawableAndVisibility() = withFixture { f ->
        val bitmap = f.present()
        f.image.setImageDrawable(null)
        f.image.visibility = View.GONE
        f.image.bitmapWrites = 0
        f.controller.reapplyPresentation()
        assertEquals(1, f.image.bitmapWrites)
        assertSame(bitmap, (f.image.drawable as BitmapDrawable).bitmap)
        assertEquals(View.VISIBLE, f.image.visibility)
    }

    @Test fun paletteReapplyPreservesAnActiveCrossfade() = withFixture { f ->
        f.present()
        val finalBitmap = f.present(crossfade = true)
        val transition = f.image.drawable
        val gradient = com.ruben.launcherruby.ui.views.AnimatedGradientView(f.context)
        f.views.musicAnimatedBackground = gradient
        gradient.visibility = View.VISIBLE
        f.image.visibility = View.GONE
        f.controller.reapplyPresentation()
        assertTrue(transition is TransitionDrawable)
        assertSame(transition, f.image.drawable)
        assertEquals(View.VISIBLE, f.image.visibility)
        assertEquals(View.GONE, gradient.visibility)
        f.allowTransition = false
        f.controller.reapplyPresentation()
        assertSame(finalBitmap, (f.image.drawable as BitmapDrawable).bitmap)
    }

    @Test fun completedFadeKeepsTheFinalDrawableAndDropsThePreviousLayer() = withFixture { f ->
        f.present()
        val bitmap = f.present(crossfade = true)
        val finalLayer = (f.image.drawable as TransitionDrawable).getDrawable(1)
        val completion = HomeMusicBackdropController::class.java.getDeclaredField("transitionRunnable")
            .apply { isAccessible = true }.get(f.controller) as Runnable
        completion.run()
        assertSame(finalLayer, f.image.drawable)
        assertSame(bitmap, (f.image.drawable as BitmapDrawable).bitmap)
        assertEquals(255, f.image.drawable.alpha)
    }

    @Test fun hostHiddenCollapsesActiveCrossfadeToFinalBackdrop() = withFixture { f ->
        f.present()
        val finalBitmap = f.present(crossfade = true)
        val state = HomeMusicBackdropController::class.java.getDeclaredField("backdropState")
            .apply { isAccessible = true }.get(f.controller) as HomeMusicBackdropState
        val pending = state.begin(requestKey(ArtworkIdentity(456, 2)))!!
        val pendingJob = Job()
        HomeMusicBackdropController::class.java.getDeclaredField("backdropOperation")
            .apply { isAccessible = true }.set(f.controller, pendingJob)
        assertTrue(f.image.drawable is TransitionDrawable)
        f.controller.onHostHidden()
        assertTrue(pendingJob.isCancelled)
        assertFalse(state.isPending(pending))
        assertEquals(View.VISIBLE, f.image.visibility)
        assertSame(finalBitmap, (f.image.drawable as BitmapDrawable).bitmap)
    }

    @Test fun pauseCollapsesCrossfadeOnceAndRetainsFinalBackdrop() = withFixture { f ->
        f.present()
        val bitmap = f.present(crossfade = true)
        assertTrue(f.image.drawable is TransitionDrawable)
        f.image.bitmapWrites = 0
        f.controller.onPause()
        assertEquals(1, f.image.bitmapWrites)
        assertSame(bitmap, (f.image.drawable as BitmapDrawable).bitmap)
        f.controller.onPause()
        f.controller.onTrimMemory()
        f.controller.onResume()
        assertEquals(1, f.image.bitmapWrites)
    }

    @Test fun disablingPresentationInvalidatesCurrentIdentityAndPendingWork() = withFixture { f ->
        val bitmap = f.present()
        val identity = ArtworkIdentity(System.identityHashCode(bitmap), bitmap.generationId)
        val field = HomeMusicBackdropController::class.java.getDeclaredField("backdropState").apply { isAccessible = true }
        val state = field.get(f.controller) as HomeMusicBackdropState
        val pending = state.begin(requestKey(ArtworkIdentity(123, 1)))!!
        val pendingJob = Job()
        HomeMusicBackdropController::class.java.getDeclaredField("backdropOperation")
            .apply { isAccessible = true }.set(f.controller, pendingJob)
        f.style = MusicBackgroundStylePolicy.GRADIENT
        f.controller.reapplyPresentation()
        assertFalse(state.hasCurrent(requestKey(identity)))
        assertFalse(state.isPending(pending))
        assertTrue(pendingJob.isCancelled)
        assertNull(f.image.drawable)
        // Returning to artwork must allow a new request for the same cover.
        f.style = MusicBackgroundStylePolicy.ARTWORK
        val retried = state.begin(requestKey(identity))
        assertNotNull(retried)
        assertTrue(state.complete(retried!!))
    }

    @Test fun disablingBackdropClearsItOnceAndRepeatedFallbackDoesNoDrawableWork() = withFixture { f ->
        f.present()
        f.image.clears = 0
        f.style = MusicBackgroundStylePolicy.GRADIENT
        f.controller.reapplyPresentation()
        repeat(20) { f.controller.onFallback() }
        assertEquals(1, f.image.clears)
        assertNull(f.image.drawable)
        assertEquals(View.GONE, f.image.visibility)
    }

    @Test fun failedPublicationRestoresFallbackAndAllowsRetryOfTheSameArtwork() {
        lateinit var f: Fixture
        lateinit var source: Bitmap
        lateinit var failedJob: Job
        try {
            instrumentation.runOnMainSync {
                f = Fixture()
                FrameLayout(f.context).apply {
                    addView(f.image)
                    layout(0, 0, 320, 180)
                }
                source = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                f.bitmaps += source
                f.controller.onResume()
                f.image.failNextBitmapWrite = true
                f.controller.onArtwork(source)
                failedJob = operationJob(f.controller)
            }
            runBlocking { withTimeout(5_000) { failedJob.join() } }
            lateinit var retryJob: Job
            instrumentation.runOnMainSync {
                assertNull(f.image.drawable)
                assertEquals(View.GONE, f.image.visibility)
                f.controller.onArtwork(source)
                retryJob = operationJob(f.controller)
            }
            runBlocking { withTimeout(5_000) { retryJob.join() } }
            instrumentation.runOnMainSync {
                assertTrue(f.image.drawable is BitmapDrawable)
                assertEquals(View.VISIBLE, f.image.visibility)
                assertFalse(source.isRecycled)
            }
        } finally { instrumentation.runOnMainSync { f.cleanup() } }
    }

    private fun operationJob(controller: HomeMusicBackdropController): Job =
        HomeMusicBackdropController::class.java.getDeclaredField("backdropOperation")
            .apply { isAccessible = true }.get(controller) as Job
}
