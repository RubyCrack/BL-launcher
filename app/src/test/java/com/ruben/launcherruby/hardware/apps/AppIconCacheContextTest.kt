package com.ruben.launcherruby.hardware.apps

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppIconCacheContextTest {
    @Test fun packageContextIsNormalizedBeforeWaitingForASharedDecode() {
        checkContext("test.context.package") { AppIconCache.load(it, "test.context.package") }
    }

    @Test fun componentContextIsNormalizedBeforeWaitingForASharedDecode() {
        val component = ComponentName("test.context.component", "test.context.component.Main")
        checkContext(component.flattenToString()) { AppIconCache.load(it, component) }
    }

    private fun checkContext(key: String, load: (Context) -> Drawable?) {
        AppIconCache.trim()
        val executor = Executors.newFixedThreadPool(2)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val normalized = CountDownLatch(1)
        val application = RuntimeEnvironment.getApplication()
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context {
                normalized.countDown()
                return application
            }
        }
        try {
            val first = executor.submit<Drawable?> {
                AppIconCache.loadCached(key) {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    ColorDrawable(Color.RED)
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val second = executor.submit<Drawable?> { load(context) }
            // Resolve the application before joining the process-owned pending task.
            assertTrue(normalized.await(5, TimeUnit.SECONDS))
            assertFalse(second.isDone)
            release.countDown()
            val firstIcon = requireNotNull(first.get(5, TimeUnit.SECONDS))
            val secondIcon = requireNotNull(second.get(5, TimeUnit.SECONDS))
            assertNotSame(firstIcon, secondIcon)
            assertEquals(Color.RED, (secondIcon as ColorDrawable).color)
        } finally {
            release.countDown()
            executor.shutdownNow()
            AppIconCache.trim()
        }
    }
}
