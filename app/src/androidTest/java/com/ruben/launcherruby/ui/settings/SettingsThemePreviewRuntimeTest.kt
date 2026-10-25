package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.net.Uri
import android.view.View
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.TabAppearanceDashboardEffectsBinding
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import com.ruben.launcherruby.databinding.TabAppearanceThemeChoicesBinding
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsThemePreviewRuntimeTest {
    @Test fun themeSamplesKeepTheirOwnColorsAndReadableSelectionAcrossHostThemes() = withFixture { scenario, f ->
        scenario.onActivity { activity ->
            for (hostTheme in listOf("Light", "Dark")) {
                f.prefs.putString(Prefs.Key.UI_THEME, hostTheme)
                val page = TabAppearanceThemeChoicesBinding.inflate(activity.layoutInflater)
                f.controller.bindThemeChoices(page)
                f.mount(page.root)
                val chips = (0 until page.themeContainer.childCount).map { page.themeContainer.getChildAt(it) as TextView }
                assertEquals(9, chips.size)
                fun colors(chip: TextView): List<Int> {
                    val colors = (chip.background as android.graphics.drawable.GradientDrawable).colors
                    assertNotNull("${chip.tag} must preview its own palette", colors)
                    return colors!!.toList()
                }
                val original = chips.associate { it.tag to colors(it) }
                chips.forEach { chip ->
                    val colors = colors(chip)
                    for (sample in 0..16) {
                        val background = androidx.core.graphics.ColorUtils.blendARGB(colors.first(), colors.last(), sample / 16f)
                        assertTrue("Low contrast: ${chip.tag}",
                            androidx.core.graphics.ColorUtils.calculateContrast(chip.currentTextColor, background) >= 4.5)
                    }
                    assertTrue(chip.minHeight >= f.styler.dp(64))
                }
                chips.first { it.tag == "Sky Glass" }.performClick()
                chips.forEach { chip ->
                    assertEquals(original[chip.tag], colors(chip))
                    assertEquals(chip.tag == "Sky Glass", chip.isSelected)
                    assertEquals(chip.isSelected, chip.paint.isFakeBoldText)
                    assertEquals(if (chip.isSelected) 255 else 0, chip.compoundDrawablesRelative[2].alpha)
                }
                assertEquals("Sky Glass", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            }
        }
    }

    @Test fun completeNavigationPreservesGraphicsAndFunctionsAndBoldHeadings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = android.content.Intent(context, com.ruben.launcherruby.ui.activities.SettingsActivity::class.java)
            .putExtra("settings_section", "appearance").putExtra("settings_tab", "home")
        ActivityScenario.launch<com.ruben.launcherruby.ui.activities.SettingsActivity>(intent).use { scenario ->
            lateinit var activity: com.ruben.launcherruby.ui.activities.SettingsActivity
            scenario.onActivity {
                activity = it
                for (id in listOf(R.id.tabAppearanceHome, R.id.tabAppearanceTheme, R.id.tabAppearanceDisplay,
                    R.id.tabAppearanceBackgrounds, R.id.tabAppearanceMusic, R.id.tabAppearanceEffects, R.id.tabAppearanceLighting))
                    assertTrue(it.findViewById<View>(id).isShown)
                assertTrue(it.findViewById<TextView>(R.id.dashboardSettingsTitle).typeface.isBold)
                assertTrue(it.findViewById<TextView>(R.id.tabAppearanceHome).paint.isFakeBoldText)
            }
            // Section and sidebar entry animations run for 300 ms.
            Thread.sleep(400)
            saveScreen(activity.findViewById(android.R.id.content), activity, "settings-complete-graphics")
            scenario.onActivity {
                it.findViewById<View>(R.id.btnMenuFunctions).performClick()
                for (id in listOf(R.id.tabFunctionsMusic, R.id.tabFunctionsApps, R.id.tabFunctionsAutomation,
                    R.id.tabFunctionsDriving, R.id.tabFunctionsLocation)) assertTrue(it.findViewById<View>(id).isShown)
                assertTrue(it.findViewById<TextView>(R.id.tabFunctionsApps).paint.isFakeBoldText)
            }
            Thread.sleep(400)
            saveScreen(activity.findViewById(android.R.id.content), activity, "settings-complete-functions")
            for ((theme, name) in listOf("Sky Glass" to "sky", "Sport Red" to "red")) {
                scenario.onActivity {
                    if (theme == "Sky Glass") {
                        it.findViewById<View>(R.id.btnMenuAppearance).performClick()
                        it.findViewById<View>(R.id.tabAppearanceTheme).performClick()
                    }
                    val choices = it.findViewById<android.widget.LinearLayout>(R.id.themeContainer)
                    val sample = choices.findViewWithTag<TextView>(theme)
                    sample.performClick()
                    assertTrue(sample.isSelected)
                    val scroll = it.findViewById<android.widget.HorizontalScrollView>(R.id.themeChoicesScroll)
                    scroll.smoothScrollTo((sample.left - scroll.width / 2 + sample.width / 2).coerceAtLeast(0), 0)
                }
                Thread.sleep(400)
                saveScreen(activity.findViewById(android.R.id.content), activity, "settings-theme-samples-$name")
            }
        }
    }

    @Test fun dashboardTilesExposeOneSelectionAndKeepItAcrossThemeRefresh() = withFixture { scenario, f ->
        lateinit var page: TabFeaturesDashboardBinding
        fun assertTileTextContrast() {
            for (card in listOf(page.cardClassicDashboard, page.cardCardDashboard, page.cardPerformanceDashboard)) {
                fun check(view: View) {
                    if (view is TextView && view.text.isNotBlank()) {
                        assertTrue("Low contrast: ${view.text}", androidx.core.graphics.ColorUtils.calculateContrast(
                            view.currentTextColor, card.cardBackgroundColor.defaultColor) >= 4.5)
                    }
                    if (view is android.view.ViewGroup) for (index in 0 until view.childCount) check(view.getChildAt(index))
                }
                check(card)
            }
        }
        scenario.onActivity {
            f.prefs.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
            page = TabFeaturesDashboardBinding.inflate(it.layoutInflater)
            f.controller.bindDashboard(page)
            f.mount(page.root)
            assertTrue("The whole dashboard tile must expose selection", page.cardClassicDashboard.isSelected)
            assertTrue(page.cardClassicDashboard.createAccessibilityNodeInfo().isCheckable)
            assertTrue(page.cardClassicDashboard.createAccessibilityNodeInfo().isChecked)
            page.cardCardDashboard.performClick()
            assertFalse(page.cardClassicDashboard.isSelected)
            assertTrue(page.cardCardDashboard.isSelected)
            assertEquals("card", f.prefs.getString(Prefs.Key.DASHBOARD_TIPO, ""))
            assertEquals(View.INVISIBLE, page.dotClassic.visibility)
            assertEquals(View.VISIBLE, page.dotCard.visibility)
            assertTileTextContrast()
        }
        await(scenario) { page.imgCardDashboardPreview.drawable != null }
        saveScreen(f, "settings-dashboard-dark")
        scenario.onActivity {
            f.choose("Light")
            f.mount(page.root)
            assertTrue(page.cardCardDashboard.isSelected)
            assertTrue(page.cardCardDashboard.createAccessibilityNodeInfo().isChecked)
            assertFalse(page.cardPerformanceDashboard.isSelected)
            assertTileTextContrast()
        }
        await(scenario) { page.imgCardDashboardPreview.drawable != null }
        saveScreen(f, "settings-dashboard-light")
    }

    private class Fixture(val activity: MapSettingsTestActivity) {
        val prefix = "theme_preview_${System.nanoTime()}_"
        val context = object : ContextWrapper(activity) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
        }
        val prefs = ProfilePrefsManager(context)
        val styler = SettingsUiStyler(activity, prefs)
        val shell = ActivitySettingsBinding.inflate(activity.layoutInflater)
        val host = shell.contenidoSettings
        val background = shell.animatedBackground
        var themeApplications = 0
        val picker = object : ActivityResultLauncher<Array<String>>() {
            override fun launch(input: Array<String>, options: ActivityOptionsCompat?) = Unit
            override fun unregister() = Unit
            override fun getContract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()
        }
        val controller = SettingsThemeController(activity, prefs, styler, background,
            {
                themeApplications++
                styler.applySettingsChrome(background, shell.sidebarContainer, shell.sidebar,
                    shell.sidebarSelectionPill, shell.btnVolverSettings)
                styler.applyLightThemeContrast(host)
            }, { _, _ -> }, picker)

        init {
            prefs.putString(Prefs.Key.UI_THEME, "Dark")
            prefs.putString(Prefs.Key.MOTION_MODE, "off")
            activity.setContentView(shell.root)
            activity.window.decorView.systemUiVisibility = 5894
            ThemeManager.applyTheme("Dark", background)
            styler.applySettingsChrome(background, shell.sidebarContainer, shell.sidebar,
                shell.sidebarSelectionPill, shell.btnVolverSettings)
        }

        fun mount(view: View) {
            host.removeAllViews()
            styler.applyCommonTabStyle(view)
            host.addView(view)
            styler.applyLightThemeContrast(view)
        }

        fun choose(theme: String) {
            val choices = TabAppearanceThemeChoicesBinding.inflate(activity.layoutInflater)
            controller.bindThemeChoices(choices)
            choices.themeContainer.findViewWithTag<TextView>(theme).performClick()
        }

        fun cleanup() {
            host.removeAllViews()
            for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) {
                activity.deleteSharedPreferences(prefix + name)
            }
        }
    }

    @Test fun themeSwitchesRestyleRealTextInBothDirectionsWithoutRecreation() = withFixture { scenario, fixture ->
        val original = fixture.activity
        scenario.onActivity {
            val page = TabDisplayDarkmodeBinding.inflate(it.layoutInflater)
            fixture.controller.bindDarkMode(page)
            fixture.mount(page.root)
            page.btnLight.performClick()
            assertEquals("Light", fixture.prefs.getString(Prefs.Key.UI_THEME, ""))
            assertEquals(SettingsPalettePolicy.forTheme("Light")!!.textPrimary, page.txtAppearanceSectionTitle.currentTextColor)
            assertTrue(page.btnLight.isSelected)
            page.btnDark.performClick()
            assertEquals("Dark", fixture.prefs.getString(Prefs.Key.UI_THEME, ""))
            assertEquals(android.graphics.Color.WHITE, page.txtAppearanceSectionTitle.currentTextColor)
            assertTrue(page.btnDark.isSelected)
            fixture.choose("Sky Glass")
            assertEquals("Sky Glass", fixture.prefs.getString(Prefs.Key.UI_THEME, ""))
            assertEquals(3, fixture.themeApplications)
        }
        scenario.onActivity { assertSame("Changing a theme must retain Settings' instance", original, it) }
    }

    @Test fun autoUsesVehicleScheduleAndExplicitThemeExitsAuto() = withFixture { scenario, f ->
        scenario.onActivity {
            val mode = TabDisplayDarkmodeBinding.inflate(it.layoutInflater)
            f.controller.bindDarkMode(mode)
            f.prefs.putInt(Prefs.Key.NOCHE_HORA_INI, 0)
            f.prefs.putInt(Prefs.Key.NOCHE_HORA_FIN, 0)
            mode.btnAuto.performClick()
            assertEquals("auto", f.prefs.getNullableString(Prefs.Key.MODO_OSCURO))
            assertEquals("Dark", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            assertTrue(mode.btnAuto.isSelected)
            f.prefs.putInt(Prefs.Key.NOCHE_HORA_INI, 21)
            f.prefs.putInt(Prefs.Key.NOCHE_HORA_FIN, 7)
            assertTrue(ThemeManager.syncAutomaticTheme(f.prefs, 12))
            assertEquals("Light", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            assertFalse(ThemeManager.syncAutomaticTheme(f.prefs, 20))
            assertTrue(ThemeManager.syncAutomaticTheme(f.prefs, 21))
            assertEquals("Dark", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            f.choose("Emerald Night")
            assertFalse(ThemeManager.syncAutomaticTheme(f.prefs, 12))
            assertEquals("Emerald Night", f.prefs.getString(Prefs.Key.UI_THEME, ""))
        }
    }

    @Test fun previewMatchesDashboardThemeAndStyleAndDropsBitmapsOnDetach() = withFixture { scenario, f ->
        lateinit var page: TabAppearanceDashboardEffectsBinding
        scenario.onActivity {
            f.prefs.putString(Prefs.Key.DASHBOARD_TIPO, "card")
            page = TabAppearanceDashboardEffectsBinding.inflate(it.layoutInflater)
            f.controller.bindDashboardEffects(page)
            f.mount(page.root)
        }
        await(scenario) { page.imgDashboardStylePreview.drawable != null }
        saveScreen(f, "preview-card-dark-normal")
        scenario.onActivity {
            assertTrue(page.imgDashboardStylePreview.contentDescription.toString().contains("card · Dark · Normal"))
            page.btnGraphicsQualityEnhanced.performClick()
        }
        await(scenario) { page.imgDashboardStylePreview.contentDescription.toString().contains("Estilizado") }
        saveScreen(f, "preview-card-dark-styled")
        scenario.onActivity {
            f.choose("Light")
            page.btnGraphicsQualityStandard.performClick()
            page.btnGraphicsQualityEnhanced.performClick()
            page.btnGraphicsQualityStandard.performClick()
        }
        await(scenario) { page.imgDashboardStylePreview.contentDescription.toString().contains("card · Light · Normal") }
        saveScreen(f, "preview-card-light-normal")
        scenario.onActivity {
            assertTrue("Motion OFF must not retain a transition", page.imgDashboardStylePreview.drawable is BitmapDrawable)
            assertEquals(640, (page.imgDashboardStylePreview.drawable as BitmapDrawable).bitmap.width)
            f.host.removeAllViews()
        }
        await(scenario) { page.imgDashboardStylePreview.drawable == null }
        scenario.onActivity { f.mount(page.root) }
        await(scenario) { page.imgDashboardStylePreview.drawable != null }
        scenario.moveToState(Lifecycle.State.CREATED)
        await(scenario) { page.imgDashboardStylePreview.drawable == null }
        scenario.moveToState(Lifecycle.State.RESUMED)
        await(scenario) { page.imgDashboardStylePreview.drawable != null }
    }

    @Test fun threeThumbnailsUseSmallDecodesAndRefreshAfterThemeChanges() = withFixture { scenario, f ->
        lateinit var page: TabFeaturesDashboardBinding
        scenario.onActivity {
            page = TabFeaturesDashboardBinding.inflate(it.layoutInflater)
            f.controller.bindDashboard(page)
            f.mount(page.root)
        }
        await(scenario) { page.imgPerformanceDashboardPreview.drawable != null }
        scenario.onActivity { f.choose("Cyber Purple") }
        await(scenario) { page.imgPerformanceDashboardPreview.contentDescription.toString().contains("Cyber Purple") }
        saveScreen(f, "preview-selector-cyber-purple")
        scenario.onActivity {
            for ((view, dashboard) in mapOf(page.imgClassicDashboardPreview to "classic",
                page.imgCardDashboardPreview to "card", page.imgPerformanceDashboardPreview to "performance")) {
                assertEquals(320, (view.drawable as BitmapDrawable).bitmap.width)
                assertTrue(view.contentDescription.toString().startsWith(dashboard))
            }
            page.cardPerformanceDashboard.performClick()
            assertEquals("performance", f.prefs.getString(Prefs.Key.DASHBOARD_TIPO, ""))
            assertEquals(View.VISIBLE, page.dotPerformance.visibility)
        }
    }

    @Test fun explicitThemesRemainIndependentBetweenProfiles() = withFixture { scenario, f ->
        scenario.onActivity {
            for ((profile, theme) in listOf("PAPA" to "Light", "RUBEN" to "Sky Glass")) {
                f.prefs.setActiveProfile(profile)
                f.choose(theme)
            }
            f.prefs.setActiveProfile("PAPA")
            assertEquals("Light", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            f.prefs.setActiveProfile("RUBEN")
            assertEquals("Sky Glass", f.prefs.getString(Prefs.Key.UI_THEME, ""))
        }
    }

    @Test fun enabledPreviewFadeHasTwoLayersAndLastSelectionWins() = withFixture { scenario, f ->
        lateinit var page: TabAppearanceDashboardEffectsBinding
        scenario.onActivity {
            f.prefs.putString(Prefs.Key.MOTION_MODE, "low")
            page = TabAppearanceDashboardEffectsBinding.inflate(it.layoutInflater)
            f.controller.bindDashboardEffects(page)
            f.mount(page.root)
        }
        await(scenario) { page.imgDashboardStylePreview.drawable != null }
        scenario.onActivity { page.btnGraphicsQualityEnhanced.performClick() }
        await(scenario) { page.imgDashboardStylePreview.contentDescription.toString().contains("Estilizado") }
        scenario.onActivity {
            assertEquals(300, THEME_FADE_DURATION_MS)
            (page.imgDashboardStylePreview.drawable as? TransitionDrawable)?.let {
                assertEquals(2, it.numberOfLayers)
            }
            f.choose("Light")
            f.choose("Sky Glass")
            f.choose("Rose Dusk")
        }
        await(scenario) { page.imgDashboardStylePreview.contentDescription.toString().contains("Rose Dusk") }
        scenario.onActivity {
            val transition = page.imgDashboardStylePreview.drawable as? TransitionDrawable
            if (transition != null) {
                assertTrue("Rapid changes must not build nested transition chains", transition.getDrawable(0) is BitmapDrawable)
                assertTrue(transition.getDrawable(1) is BitmapDrawable)
            }
        }
        scenario.moveToState(Lifecycle.State.CREATED)
        await(scenario) { page.imgDashboardStylePreview.drawable == null }
        scenario.moveToState(Lifecycle.State.RESUMED)
        await(scenario) { page.imgDashboardStylePreview.drawable != null }
    }

    @Test fun explicitThemeOverridesLegacyGlobalAutoFallback() = withFixture { scenario, f ->
        scenario.onActivity {
            f.context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                .putString(Prefs.Key.MODO_OSCURO, "auto").commit()
            f.choose("Cyber Purple")
            assertFalse(ThemeManager.syncAutomaticTheme(f.prefs, 12))
            assertEquals("Cyber Purple", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            assertEquals("Legacy defaults must remain available to other profiles", "auto",
                f.context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).getString(Prefs.Key.MODO_OSCURO, null))
        }
    }

    @Test fun autoAndManualThemeModesAreIndependentBetweenProfiles() = withFixture { scenario, f ->
        scenario.onActivity {
            f.prefs.putInt(Prefs.Key.NOCHE_HORA_INI, 0)
            f.prefs.putInt(Prefs.Key.NOCHE_HORA_FIN, 0)
            f.prefs.setActiveProfile("PAPA")
            val mode = TabDisplayDarkmodeBinding.inflate(it.layoutInflater)
            f.controller.bindDarkMode(mode)
            mode.btnAuto.performClick()
            f.prefs.setActiveProfile("RUBEN")
            f.choose("Sky Glass")
            f.prefs.setActiveProfile("PAPA")
            assertEquals("The other profile must not disable Auto", "auto", f.prefs.getNullableString(Prefs.Key.MODO_OSCURO))
            f.prefs.putString(Prefs.Key.UI_THEME, "Light")
            assertTrue(ThemeManager.syncAutomaticTheme(f.prefs))
            assertEquals("Dark", f.prefs.getString(Prefs.Key.UI_THEME, ""))
            f.prefs.setActiveProfile("RUBEN")
            assertFalse(ThemeManager.syncAutomaticTheme(f.prefs))
            assertEquals("Sky Glass", f.prefs.getString(Prefs.Key.UI_THEME, ""))
        }
    }

    private fun saveScreen(fixture: Fixture, name: String) {
        saveScreen(fixture.shell.root, fixture.activity, name)
    }

    private fun saveScreen(root: View, activity: android.app.Activity, name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val drawn = CountDownLatch(1)
        instrumentation.runOnMainSync {
            root.postOnAnimation {
                root.postOnAnimation { drawn.countDown() }
            }
        }
        assertTrue("Settings must draw before its screenshot", drawn.await(3, TimeUnit.SECONDS))
        val bitmap = android.graphics.Bitmap.createBitmap(root.width,
            root.height, android.graphics.Bitmap.Config.ARGB_8888)
        instrumentation.runOnMainSync { root.draw(android.graphics.Canvas(bitmap)) }
        try {
            File(activity.getExternalFilesDir(null), "$name.png").outputStream().use {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
    }

    @Test fun oldLoadCompletionCannotClearReattachedPreview() = verifyReattachedPreview(false)

    @Test fun oldLoadFailureCannotClearReattachedPreview() = verifyReattachedPreview(true)

    private fun verifyReattachedPreview(failRead: Boolean) = withFixture { scenario, f ->
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        lateinit var page: TabAppearanceDashboardEffectsBinding
        lateinit var oldRequest: Job
        try {
            scenario.onActivity {
                f.activity.onBackgroundAssetsAccess = {
                    if (reads.incrementAndGet() == 1) {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        if (failRead) throw java.io.IOException("Cancelled asset read failed")
                    }
                }
                page = TabAppearanceDashboardEffectsBinding.inflate(it.layoutInflater)
                f.controller.bindDashboardEffects(page)
                val children = it.lifecycleScope.coroutineContext[Job]!!.children.toSet()
                f.mount(page.root)
                oldRequest = it.lifecycleScope.coroutineContext[Job]!!.children.first { child -> child !in children }
            }
            assertTrue("The first decode must be in flight", started.await(3, TimeUnit.SECONDS))
            scenario.onActivity {
                f.host.removeAllViews()
                f.prefs.putString(Prefs.Key.UI_THEME, "Light")
                f.mount(page.root)
            }
            await(scenario) { page.imgDashboardStylePreview.drawable != null &&
                page.imgDashboardStylePreview.contentDescription.toString().contains("Light") }
            release.countDown()
            runBlocking { withTimeout(5000) { oldRequest.join() } }
            scenario.onActivity {
                assertNotNull("An old request must not clear its replacement's image", page.imgDashboardStylePreview.drawable)
                assertTrue(page.imgDashboardStylePreview.contentDescription.toString().contains("Light"))
            }
        } finally {
            release.countDown()
            scenario.onActivity { f.activity.onBackgroundAssetsAccess = null }
        }
    }

    private fun await(scenario: ActivityScenario<MapSettingsTestActivity>, condition: () -> Boolean) = runBlocking {
        withTimeout(5000) {
            while (true) {
                var satisfied = false
                scenario.onActivity { satisfied = condition() }
                if (satisfied) break
                delay(10)
            }
        }
    }

    private fun withFixture(test: (ActivityScenario<MapSettingsTestActivity>, Fixture) -> Unit) {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var fixture: Fixture
            scenario.onActivity { fixture = Fixture(it) }
            try { test(scenario, fixture) } finally { scenario.onActivity { fixture.cleanup() } }
        }
    }
}
