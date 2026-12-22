package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.ImageButton
import android.widget.ImageView
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.ui.home.HomeViews
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMusicAppIconPortResilienceTest {

    @After
    fun tearDown() {
        unmockkObject(AppIconCache)
        AppIconCache.trim()
    }

    @Test
    fun renderCachedUsesSingleLookupAndPopulatesBothTargetsEvenIfCacheIsTrimmed() {
        val context = RuntimeEnvironment.getApplication()
        val pkg = "com.example.player"
        val cached = ColorDrawable(Color.CYAN)
        mockkObject(AppIconCache)
        // Second lookup returns null to prove renderCached only reads AppIconCache once.
        every { AppIconCache[pkg] } returnsMany listOf(cached, null)

        val btnMusic = ImageButton(context)
        val imgHeader = ImageView(context)
        val views = HomeViews().apply {
            this.btnMusic = btnMusic
            this.imgAppActual = imgHeader
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val controller = HomeMusicAppIconController(scope, context, views) {}
            controller.render(pkg)

            verify(exactly = 1) { AppIconCache[pkg] }
            assertNotNull(btnMusic.drawable)
            assertNotNull(imgHeader.drawable)
            assertNotSame(btnMusic.drawable, imgHeader.drawable)
        } finally {
            controllerDestroySafe(scope)
        }
    }

    @Test
    fun loadReturnsFalseOnExceptionAndPropagatesCancellation() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val pkg = "com.example.failing"
        mockkObject(AppIconCache)
        every { AppIconCache[pkg] } returns null
        every { AppIconCache.load(any(), any<String>()) } throws RuntimeException("PM dead")

        val views = HomeViews().apply { btnMusic = ImageButton(context) }
        val uncaught = mutableListOf<Throwable>()
        val handler = CoroutineExceptionHandler { _, error -> uncaught += error }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + handler)
        var defaultCallbacks = 0
        val defaultRendered = CompletableDeferred<Unit>()
        val controller = HomeMusicAppIconController(scope, context, views) {
            defaultCallbacks++
            defaultRendered.complete(Unit)
        }
        try {
            controller.render(pkg)
            withTimeout(5_000L) { defaultRendered.await() }
            // onDefaultIconRendered runs only when onLoaded(false) resets state after exception.
            assertEquals(1, defaultCallbacks)
            assertTrue(uncaught.isEmpty())
            val previousChildren = scope.coroutineContext.job.children.toSet()
            every { AppIconCache.load(any(), any<String>()) } throws CancellationException("cancelled")
            controller.render("com.example.cancelled")
            val loadJob = (scope.coroutineContext.job.children.toSet() - previousChildren).single()
            withTimeout(5_000L) { loadJob.join() }
            assertTrue(loadJob.isCancelled)
            // Cancellation must not fall back to onLoaded(false) or hit uncaught handler.
            assertEquals(1, defaultCallbacks)
            assertTrue(uncaught.isEmpty())
        } finally {
            controller.onDestroy()
            scope.cancel()
        }
    }

    private fun controllerDestroySafe(scope: CoroutineScope) {
        scope.cancel()
    }
}
