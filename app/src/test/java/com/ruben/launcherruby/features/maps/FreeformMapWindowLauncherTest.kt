package com.ruben.launcherruby.features.maps

import android.content.Intent
import android.graphics.Rect
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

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
    fun computeTargetBoundsStartsAtTopZeroAndLeavesBottomClearance() {
        val view = View(RuntimeEnvironment.getApplication())
        view.layout(6, 6, 828, 626)
        val bounds = FreeformMapWindowLauncher.computeTargetBounds(view)
        assertNotNull(bounds)
        assertEquals(0, bounds!!.top)
        assertTrue(bounds.bottom < 626)
        assertEquals(822, bounds.width())
    }
}
