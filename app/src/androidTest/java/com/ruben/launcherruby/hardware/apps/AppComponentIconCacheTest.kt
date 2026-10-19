package com.ruben.launcherruby.hardware.apps

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.testing.MotionTestActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AppComponentIconCacheTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun clearCache() = AppIconCache.trim()
    @After fun releaseCache() = AppIconCache.trim()

    @Test fun sameKeySharesOneDecodeWhileOtherKeysKeepLoading() {
        val executor = Executors.newFixedThreadPool(3)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val decodes = AtomicInteger()
        try {
            val first = executor.submit<Drawable?> {
                AppIconCache.loadCached("com.example.shared") {
                    decodes.incrementAndGet()
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    ColorDrawable(Color.RED)
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val second = executor.submit<Drawable?> {
                secondStarted.countDown()
                AppIconCache.loadCached("com.example.shared") {
                    decodes.incrementAndGet()
                    ColorDrawable(Color.BLUE)
                }
            }
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS))
            try {
                second.get(150, TimeUnit.MILLISECONDS)
                fail("A second caller must wait for the shared decode")
            } catch (_: TimeoutException) { }
            assertNotNull(executor.submit<Drawable?> {
                AppIconCache.loadCached("com.example.other") { ColorDrawable(Color.GREEN) }
            }.get(5, TimeUnit.SECONDS))

            release.countDown()
            val firstIcon = requireNotNull(first.get(5, TimeUnit.SECONDS))
            val secondIcon = requireNotNull(second.get(5, TimeUnit.SECONDS))
            assertEquals(1, decodes.get())
            assertNotSame(firstIcon, secondIcon)
            firstIcon.alpha = 40
            assertEquals(255, secondIcon.alpha)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun freshLoadAfterInvalidationDoesNotWaitForTheOldDecode() {
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val old = executor.submit<Drawable?> {
                AppIconCache.loadCached("com.example.app") {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    ColorDrawable(Color.RED)
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            AppIconCache.invalidate("com.example.app")
            val fresh = AppIconCache.loadCached("com.example.app") { ColorDrawable(Color.BLUE) }
            assertNotNull(fresh)
            release.countDown()
            assertNull(old.get(5, TimeUnit.SECONDS))
            assertEquals(Color.BLUE, (AppIconCache["com.example.app"] as ColorDrawable).color)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun failedDecodeKeepsItsErrorAndAllowsRetry() {
        val failure = IllegalStateException("decode failed")
        try {
            AppIconCache.loadCached("com.example.failed") { throw failure }
            fail("Decode failure must reach the caller")
        } catch (error: IllegalStateException) {
            assertSame(failure, error)
        }
        assertNotNull(AppIconCache.loadCached("com.example.failed") { ColorDrawable(Color.GREEN) })
    }

    @Test fun activitiesInSamePackageKeepTheirOwnIconsAndViewState() {
        val compass = ComponentName(context, MotionTestActivity::class.java)
        val map = ComponentName(context, MapSettingsTestActivity::class.java)
        val first = requireNotNull(AppIconCache.load(context, compass))
        val second = requireNotNull(AppIconCache.load(context, map))
        val firstPixels = pixels(first)
        val secondPixels = pixels(second)
        try {
            assertFalse(firstPixels.sameAs(secondPixels))
            first.alpha = 40
            assertEquals(255, requireNotNull(AppIconCache[compass]).alpha)
            assertEquals(255, requireNotNull(AppIconCache[map]).alpha)
            assertNotSame(first, AppIconCache[compass])
        } finally {
            firstPixels.recycle()
            secondPixels.recycle()
        }
    }

    @Test fun missingActivityAndActivityWithoutOverrideUseTheApplicationIcon() {
        val application = pixels(requireNotNull(AppIconCache.load(context, context.packageName)))
        try {
            for (component in listOf(
                ComponentName(context, DiagnosticTestActivity::class.java),
                ComponentName(context.packageName, "missing.Activity")
            )) {
                val fallback = pixels(requireNotNull(AppIconCache.load(context, component)))
                try { assertTrue(application.sameAs(fallback)) }
                finally { fallback.recycle() }
                assertNotNull(AppIconCache[component])
            }
            assertNull(AppIconCache.load(context, ComponentName("missing.package", "missing.Activity")))
        } finally { application.recycle() }
    }

    @Test fun packageInvalidationRemovesApplicationAndActivityIconsOnlyForThatPackage() {
        val component = ComponentName("com.example.app", "com.example.app.Main")
        AppIconCache.loadCached("com.example.app") { ColorDrawable(Color.RED) }
        AppIconCache.loadCached(component.flattenToString()) { ColorDrawable(Color.RED) }
        AppIconCache.loadCached("com.example.other/.Main") { ColorDrawable(Color.BLUE) }
        assertNotNull(AppIconCache[component])

        AppIconCache.invalidate("com.example.app")

        assertNull(AppIconCache["com.example.app"])
        assertNull(AppIconCache[component])
        assertNotNull(AppIconCache["com.example.other/.Main"])
        assertNotNull(AppIconCache.loadCached("com.example.other") {
            AppIconCache.invalidate("com.example.app")
            ColorDrawable(Color.BLUE)
        })
    }

    @Test fun invalidationDropsOldLoadsButTrimStillDeliversWithoutRetaining() {
        for ((invalidateIndex, invalidate) in listOf<() -> Unit>(
            { AppIconCache.invalidate("com.example.app") },
            { AppIconCache.trim() }
        ).withIndex()) {
            val executor = Executors.newSingleThreadExecutor()
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            try {
                val loading = executor.submit<Drawable?> {
                    AppIconCache.loadCached("com.example.app") {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        ColorDrawable(Color.RED)
                    }
                }
                assertTrue(started.await(5, TimeUnit.SECONDS))
                invalidate()
                release.countDown()
                val delivered = loading.get(5, TimeUnit.SECONDS)
                if (invalidateIndex == 0) assertNull(delivered) else assertNotNull(delivered)
                assertNull(AppIconCache["com.example.app"])
                assertNotNull(AppIconCache.loadCached("com.example.app") { ColorDrawable(Color.BLUE) })
            } finally {
                release.countDown()
                executor.shutdownNow()
                AppIconCache.trim()
            }
        }
    }

    private fun pixels(drawable: Drawable): Bitmap =
        Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, it.width, it.height)
            drawable.draw(Canvas(it))
        }
}
