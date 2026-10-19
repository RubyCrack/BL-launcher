package com.ruben.launcherruby.ui.home.startup

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSplashRetirementContractTest {

    private val main = File("src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt").readText()
    private val home = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
    private val dashboard = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt").readText()
    private val backgrounds = File("src/main/java/com/ruben/launcherruby/core/theme/LauncherBackgrounds.kt").readText()
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val themes = File("src/main/res/values/themes.xml").readText()

    @Test
    fun startupDoesNotDecodeCustomSplash() {
        assertFalse(main.contains("applyCustomSplash"))
        assertFalse(home.contains("applyCustomSplash"))
        assertFalse(dashboard.contains("applyCustomSplash"))
        assertFalse(backgrounds.contains("fun applyCustomSplash"))
        assertFalse(backgrounds.contains("SPLASH_PATH"))
    }

    @Test
    fun mainUsesStaticLaunchTheme() {
        assertTrue(manifest.contains("android:theme=\"@style/Theme.LauncherRuby.Launch\""))
        assertTrue(themes.contains("name=\"Theme.LauncherRuby.Launch\""))
        assertTrue(themes.contains("<item name=\"android:windowBackground\">@color/home_launch_bg</item>"))
        assertFalse(themes.contains("Theme.LauncherRuby.Splash"))
    }
}
