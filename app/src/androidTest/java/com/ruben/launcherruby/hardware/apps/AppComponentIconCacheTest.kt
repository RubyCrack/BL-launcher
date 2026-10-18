package com.ruben.launcherruby.hardware.apps

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.Color
import android.os.Parcel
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
import com.ruben.launcherruby.models.AppInfo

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

    @Test fun oldLoadsCannotRestoreInvalidatedOrTrimmedIcons() {
        for (invalidate in listOf<() -> Unit>(
            { AppIconCache.invalidate("com.example.app") },
            { AppIconCache.trim() }
        )) {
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
                assertNull(loading.get(5, TimeUnit.SECONDS))
                assertNull(AppIconCache["com.example.app"])
                assertNotNull(AppIconCache.loadCached("com.example.app") { ColorDrawable(Color.BLUE) })
            } finally {
                release.countDown()
                executor.shutdownNow()
                AppIconCache.trim()
            }
        }
    }

    @Test fun parcelRoundTripPreservesIconRevision() {
        val app = AppInfo("App", "com.example.app", "com.example.app.Main", iconRevision = 42L)
        val parcel = Parcel.obtain()
        try {
            app.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            assertEquals(app, AppInfo.CREATOR.createFromParcel(parcel))
        } finally { parcel.recycle() }
    }

    private fun pixels(drawable: Drawable): Bitmap =
        Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, it.width, it.height)
            drawable.draw(Canvas(it))
        }
}
