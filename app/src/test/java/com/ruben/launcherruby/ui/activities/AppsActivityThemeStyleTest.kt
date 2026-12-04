package com.ruben.launcherruby.ui.activities

import android.app.Application
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.models.AppInfo
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppsActivityThemeStyleTest {

    private val sampleApp = AppInfo("Maps", "com.example.maps", "com.example.maps.MainActivity")

    @Before
    fun setUp() {
        AppIconCache.trim()
        mockkObject(AppRegistryManager)
        every { AppRegistryManager.getCachedApps() } returns listOf(sampleApp)
        every { AppRegistryManager.state } returns MutableStateFlow(listOf(sampleApp))
        coEvery { AppRegistryManager.loadApps(any()) } returns listOf(sampleApp)
    }

    @After
    fun tearDown() {
        unmockkObject(AppRegistryManager)
        AppIconCache.trim()
    }

    @Test
    fun lightThemeAppliesDarkForegroundAndHidesDarkGradientFallback() {
        val prefs = ProfilePrefsManager(RuntimeEnvironment.getApplication())
        prefs.putString(Prefs.Key.UI_THEME, "Light")
        prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "standard")

        val controller = Robolectric.buildActivity(AppsActivity::class.java).setup()
        try {
            val activity = controller.get()
            val title = activity.findViewById<TextView>(R.id.txtAppsTitle)
            val gradient = activity.findViewById<ImageView>(R.id.backgroundGradient)

            assertEquals(0xFF1B2130.toInt(), title.currentTextColor)
            assertEquals(View.GONE, gradient.visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun skyGlassEnhancedAppliesWhiteTitleAndHidesExtraGradientLayer() {
        val prefs = ProfilePrefsManager(RuntimeEnvironment.getApplication())
        prefs.putString(Prefs.Key.UI_THEME, "Sky Glass")
        prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "enhanced")

        val controller = Robolectric.buildActivity(AppsActivity::class.java).setup()
        try {
            val activity = controller.get()
            val title = activity.findViewById<TextView>(R.id.txtAppsTitle)
            val gradient = activity.findViewById<ImageView>(R.id.backgroundGradient)

            assertEquals(Color.WHITE, title.currentTextColor)
            assertEquals(View.GONE, gradient.visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
