package com.ruben.launcherruby.hardware.apps

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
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

@RunWith(AndroidJUnit4::class)
class AppComponentIconCacheTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun clearCache() = AppIconCache.trim()
    @After fun releaseCache() = AppIconCache.trim()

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

    private fun pixels(drawable: Drawable): Bitmap =
        Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, it.width, it.height)
            drawable.draw(Canvas(it))
        }
}
