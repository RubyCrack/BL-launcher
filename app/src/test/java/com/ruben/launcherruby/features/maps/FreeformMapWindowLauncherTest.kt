package com.ruben.launcherruby.features.maps

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.provider.Settings
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class FreeformMapWindowLauncherTest {

    @Test
    fun resolveNavigationIntentPrefersConfiguredPackageBeforeFallbacks() {
        val wazeIntent = Intent("waze")
        val mapsIntent = Intent("maps")
        val resolved = FreeformMapWindowLauncher.resolveNavigationIntent("com.waze") { pkg ->
            when (pkg) {
                "com.waze" -> wazeIntent
                "com.google.android.apps.maps" -> mapsIntent
                else -> null
            }
        }
        assertEquals(wazeIntent, resolved)
    }

    @Test
    fun resolveNavigationIntentFallsBackToWazeOrMapsWhenPreferredMissing() {
        val mapsIntent = Intent("maps")
        val resolved = FreeformMapWindowLauncher.resolveNavigationIntent("com.missing.nav") { pkg ->
            if (pkg == "com.google.android.apps.maps") mapsIntent else null
        }
        assertEquals(mapsIntent, resolved)
    }

    @Test
    fun resolveNavigationIntentReturnsNullWhenNoAppInstalled() {
        val resolved = FreeformMapWindowLauncher.resolveNavigationIntent("com.missing.nav") { null }
        assertNull(resolved)
    }

    @Test
    fun adbCommandsIncludeBothFreeformSettings() {
        assertTrue(FreeformMapWindowLauncher.ADB_ENABLE_COMMANDS.contains("enable_freeform_support 1"))
        assertTrue(FreeformMapWindowLauncher.ADB_ENABLE_COMMANDS.contains("force_resizable_activities 1"))
    }

    @Test
    fun buildFreeformOptionsBundleReturnsBundleForBounds() {
        val bundle = FreeformMapWindowLauncher.buildFreeformOptionsBundle(Rect(6, 0, 828, 620))
        assertNotNull(bundle)
    }

    @Test
    fun computeTargetBoundsUsesScreenPositionAndMeasuredSize() {
        val view = View(RuntimeEnvironment.getApplication())
        view.layout(6, 6, 828, 626)
        val bounds = FreeformMapWindowLauncher.computeTargetBounds(view)
        assertNotNull(bounds)
        assertEquals(0, bounds!!.top)
        assertEquals(620, bounds.bottom)
        assertEquals(822, bounds.width())
    }

    @Test
    fun launchInViewBoundsReusesExistingTaskWithoutMultipleTaskFlag() {
        val app = RuntimeEnvironment.getApplication()
        Settings.Global.putInt(app.contentResolver, "enable_freeform_support", 1)
        val pkgManager = shadowOf(app.packageManager)
        val navIntent = Intent(Intent.ACTION_MAIN).apply { setPackage("com.waze") }
        pkgManager.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.waze"),
            android.content.pm.ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().apply {
                    packageName = "com.waze"
                    name = "com.waze.FreeMapAppActivity"
                }
            }
        )
        val view = View(app).apply { layout(6, 6, 828, 626) }
        val result = FreeformMapWindowLauncher.launchInViewBounds(app, view, "com.waze")
        assertEquals(FreeformMapWindowLauncher.LaunchResult.LAUNCHED, result)
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0)
        assertFalse((started.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK) != 0)
        assertEquals(navIntent.`package`, started.`package`)
    }

    @Test
    fun launchInViewBoundsReturnsFailedWithoutStartingWhenWindowingUnsupported() {
        val app = RuntimeEnvironment.getApplication()
        Settings.Global.putInt(app.contentResolver, "enable_freeform_support", 1)
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.waze"),
            android.content.pm.ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().apply {
                    packageName = "com.waze"
                    name = "com.waze.FreeMapAppActivity"
                }
            }
        )
        val view = View(app).apply { layout(6, 6, 828, 626) }
        mockkObject(FreeformMapWindowLauncher)
        try {
            every { FreeformMapWindowLauncher.buildFreeformOptionsBundle(any()) } returns null
            val result = FreeformMapWindowLauncher.launchInViewBounds(app, view, "com.waze")
            assertEquals(FreeformMapWindowLauncher.LaunchResult.FAILED, result)
            assertNull(shadowOf(app).nextStartedActivity)
        } finally {
            unmockkObject(FreeformMapWindowLauncher)
        }
    }

    @Test
    fun bringHostToFrontDispatchesSingleTopReorderIntentWithoutDismissRestoreFlagMissing() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        assertTrue(FreeformMapWindowLauncher.bringHostToFront(activity))
        val launched = shadowOf(activity).nextStartedActivity
        assertNotNull(launched)
        assertTrue((launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((launched.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)
        assertTrue((launched.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0)
        assertTrue(FreeformMapWindowLauncher.isDismissFreeformIntent(launched))
        assertFalse(FreeformMapWindowLauncher.isDismissFreeformIntent(Intent()))
    }
}
