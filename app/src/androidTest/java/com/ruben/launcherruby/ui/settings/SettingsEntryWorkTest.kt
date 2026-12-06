package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SettingsEntryWorkTest {
    @Test fun appearancePagesInflateOnlyTheirOwnControls() = withSettings { activity, profiles, styler, host ->
        val container = FrameLayout(activity)
        val picker = object : ActivityResultLauncher<Array<String>>() {
            override fun launch(input: Array<String>, options: ActivityOptionsCompat?) = Unit
            override fun unregister() = Unit
            override fun getContract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()
        }
        val controller = SettingsAppearanceSectionController(activity, container, host,
            SettingsThemeController(activity, profiles, styler, null, {}),
            SettingsImageController(activity, profiles, activity.lifecycleScope, kotlinx.coroutines.Dispatchers.IO,
                { activity.isDestroyed }, {}), picker,
            SettingsDisplayController(activity, profiles, { _, _ -> }, {}, {}, { _, _ -> }),
            SettingsMusicController(activity, profiles, { _, _ -> }, { _, _ -> }),
            styler, styler::applySectionTabState, {})
        for (theme in listOf("Light", "Dark")) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            controller.show("home")
            assertNotNull(container.findViewById<View>(R.id.cardClassicDashboard))
            assertNull(container.findViewById<View>(R.id.themeContainer))
            assertNull(container.findViewById<View>(R.id.switchNeonGlow))
            controller.show("theme", "visual")
            assertNotNull(container.findViewById<View>(R.id.themeContainer))
            assertNull(container.findViewById<View>(R.id.cardClassicDashboard))
            assertNull(container.findViewById<View>(R.id.switchNeonGlow))
            controller.show("effects", "dashboard")
            assertNotNull(container.findViewById<View>(R.id.switchNeonGlow))
            assertNull(container.findViewById<View>(R.id.cardClassicDashboard))
            assertNull(container.findViewById<View>(R.id.themeContainer))
            container.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(440, View.MeasureSpec.EXACTLY))
            container.layout(0, 0, container.measuredWidth, container.measuredHeight)
            val qualityCard = container.findViewById<View>(R.id.txtGraphicsQualityDescription).parent as ViewGroup
            assertTrue("The quality heading must have visible width", qualityCard.getChildAt(0).width > 0)
            profiles.putBoolean(Prefs.Key.PANTALLA_ON, true)
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller.show("theme", "mode")
            assertNotNull(container.findViewById<View>(R.id.btnLight))
            assertNull(container.findViewById<View>(R.id.btnScreenOff))
            assertNull(container.findViewById<View>(R.id.btnMotionOff))
            assertEquals("Theme controls must not configure the screen flag", 0,
                activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            container.findViewById<View>(R.id.btnLight).performClick()
            assertEquals("light", profiles.getString(Prefs.Key.MODO_OSCURO, ""))
            assertEquals("The light button must change the rendered theme", "Light", profiles.getString(Prefs.Key.UI_THEME, ""))
            controller.show("display", "screen")
            assertNotNull(container.findViewById<View>(R.id.btnScreenOff))
            assertNull(container.findViewById<View>(R.id.btnLight))
            assertNull(container.findViewById<View>(R.id.btnMotionOff))
            container.findViewById<View>(R.id.btnScreenOff).performClick()
            assertFalse(profiles.getBoolean(Prefs.Key.PANTALLA_ON, true))
            assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller.show("effects", "motion")
            assertNotNull(container.findViewById<View>(R.id.btnMotionOff))
            assertNull(container.findViewById<View>(R.id.btnLight))
            assertNull(container.findViewById<View>(R.id.btnScreenOff))
            container.findViewById<View>(R.id.btnMotionOff).performClick()
            assertEquals("off", profiles.getString(Prefs.Key.MOTION_MODE, ""))
        }
    }

    @Test fun parentContrastDoesNotRestyleOwnedTab() = withSettings { activity, profiles, styler, host ->
        val container = FrameLayout(activity)
        host.show(container, "home", R.layout.tab_features_dashboard, init = {})
        val control = container.findViewById<View>(R.id.performanceTachoModeContainer)
        val background = control.background
        assertNotNull(background)
        styler.applyLightThemeContrast(container)
        assertSame("The tab host owns the content's styling", background, control.background)
        profiles.putString(Prefs.Key.UI_THEME, "Light")
        host.refreshThemeIfChanged()
        val lightBackground = control.background
        assertNotSame(background, lightBackground)
        host.refreshThemeIfChanged()
        assertSame("An unchanged theme must not restyle cached content", lightBackground, control.background)
    }

    @Test fun previewAssetsCoverEveryDashboardThemeAndStyle() = withSettings { activity, _, _, _ ->
        for (theme in com.ruben.launcherruby.core.theme.ThemeManager.themeNames) {
            for (dashboard in listOf("classic", "card", "performance")) for (style in listOf("standard", "enhanced", "minimal")) {
                val selection = PreviewSpec(theme, dashboard, style)
                val bitmap = activity.assets.open(selection.assetPath).use { android.graphics.BitmapFactory.decodeStream(it) }
                assertNotNull(selection.assetPath, bitmap)
                try { assertEquals(640, bitmap!!.width); assertEquals(360, bitmap.height) }
                finally { bitmap?.recycle() }
            }
        }
    }

    @Test fun previewStylesAndLightDarkThemesHaveDifferentPixels() = withSettings { activity, _, _, _ ->
        fun decode(spec: PreviewSpec) = activity.assets.open(spec.assetPath).use {
            checkNotNull(android.graphics.BitmapFactory.decodeStream(it))
        }
        for (dashboard in listOf("classic", "card", "performance")) {
            for (theme in com.ruben.launcherruby.core.theme.ThemeManager.themeNames) {
                val standard = decode(PreviewSpec(theme, dashboard, "standard"))
                val enhanced = decode(PreviewSpec(theme, dashboard, "enhanced"))
                val minimal = decode(PreviewSpec(theme, dashboard, "minimal"))
                try {
                    assertFalse("$dashboard/$theme standard vs enhanced", standard.sameAs(enhanced))
                    assertFalse("$dashboard/$theme standard vs minimal", standard.sameAs(minimal))
                    assertFalse("$dashboard/$theme enhanced vs minimal", enhanced.sameAs(minimal))
                } finally {
                    standard.recycle(); enhanced.recycle(); minimal.recycle()
                }
            }
            for (style in listOf("standard", "enhanced", "minimal")) {
                val dark = decode(PreviewSpec("Dark", dashboard, style))
                val light = decode(PreviewSpec("Light", dashboard, style))
                try { assertFalse("$dashboard/$style must reflect Light and Dark", dark.sameAs(light)) }
                finally { dark.recycle(); light.recycle() }
            }
        }
    }

    private fun withSettings(test: (MapSettingsTestActivity, ProfilePrefsManager, SettingsUiStyler, SettingsTabHostController) -> Unit) {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val prefix = "settings_entry_${System.nanoTime()}_"
                val context = object : ContextWrapper(activity) {
                    override fun getApplicationContext(): Context = this
                    override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
                }
                val profiles = ProfilePrefsManager(context)
                val styler = SettingsUiStyler(activity, profiles)
                val host = SettingsTabHostController(activity, profiles, styler)
                try { test(activity, profiles, styler, host) } finally {
                    host.clear()
                    for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) activity.deleteSharedPreferences(prefix + name)
                }
            }
        }
    }
}
