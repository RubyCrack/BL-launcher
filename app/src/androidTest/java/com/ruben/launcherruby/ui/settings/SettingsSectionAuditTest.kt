package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.updater.OtaUpdater
import com.ruben.launcherruby.core.updater.OtaState
import com.ruben.launcherruby.databinding.TabDisplayBrightnessBinding
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeBinding
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class SettingsSectionAuditTest {
    @Test fun inlineSwitchLabelsUseTheActiveTheme() = withIsolatedProfiles { activity, profiles ->
        for (theme in listOf("Light", "Dark")) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val binding = com.ruben.launcherruby.databinding.TabAdvancedLogsBinding.inflate(activity.layoutInflater)
            val styler = SettingsUiStyler(activity, profiles)
            styler.applyCommonTabStyle(binding.root)
            styler.applyLightThemeContrast(binding.root)
            assertEquals("Inline switch label in $theme", SettingsPalettePolicy.forTheme(theme)?.textPrimary ?: Color.WHITE,
                binding.switchAutoStartCanLog.currentTextColor)
        }
    }

    private fun withIsolatedProfiles(test: (MapSettingsTestActivity, ProfilePrefsManager) -> Unit) {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val prefix = "settings_audit_${System.nanoTime()}_"
                val isolated = object : ContextWrapper(activity) {
                    override fun getApplicationContext(): Context = this
                    override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
                }
                val profiles = ProfilePrefsManager(isolated)
                try { test(activity, profiles) } finally {
                    for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) activity.deleteSharedPreferences(prefix + name)
                }
            }
        }
    }

    @Test fun disabledGpsKeepsFallbackCoordinatesEditableButDisablesDynamicZoom() = withIsolatedProfiles { activity, profiles ->
        profiles.putBoolean(Prefs.Key.GPS_ACTIVADO, false)
        val binding = TabDisplayGpsBinding.inflate(activity.layoutInflater)
        SettingsGpsController(activity, profiles, { _, _ -> }).bind(binding)
        assertTrue(binding.tarjetaCoordenadas.isEnabled)
        fun editable(view: View): Boolean = if (view is EditText) view.isEnabled else (view as? ViewGroup)?.let { group -> (0 until group.childCount).any { editable(group.getChildAt(it)) } } ?: false
        assertTrue("Coordinates remain editable without GPS", editable(binding.tarjetaCoordenadas))
        assertFalse(binding.switchDynamicZoom.isEnabled)
        binding.switchGpsMaster.isChecked = true
        assertTrue(binding.switchDynamicZoom.isEnabled)
    }

    @Test fun automaticBrightnessClearsManualOverrideWithoutApplyingAStaleSeekValue() = withIsolatedProfiles { activity, profiles ->
        val applied = mutableListOf<Float>()
        val controller = SettingsBrightnessController(profiles, { _, _ -> }, applied::add)
        val binding = TabDisplayBrightnessBinding.inflate(activity.layoutInflater)
        profiles.putString(Prefs.Key.BRILLO_MODO, "manual")
        profiles.putInt(Prefs.Key.BRILLO_VALOR, 70)
        controller.bind(binding)
        assertEquals(.7f, applied.last(), .001f)
        profiles.putString(Prefs.Key.BRILLO_MODO, "auto")
        profiles.putInt(Prefs.Key.BRILLO_VALOR, 35)
        applied.clear()
        controller.bind(binding)
        assertEquals(listOf(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE), applied)
        applied.clear()
        controller.applyStoredBrightness()
        assertEquals(listOf(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE), applied)
    }

    @Test fun radioPresetInvalidatesCachedControlsAfterAllPreferencesAreWritten() = withIsolatedProfiles { activity, profiles ->
        profiles.putBoolean(Prefs.Key.NEON_GLOW_ON, true)
        val host = SettingsTabHostController(activity, profiles, SettingsUiStyler(activity, profiles))
        val container = FrameLayout(activity)
        val rendered = mutableListOf<Boolean>()
        fun showEffects() = host.show(container, "effects", R.layout.tab_appearance_dashboard_effects, init = {
            rendered.add(profiles.getBoolean(Prefs.Key.NEON_GLOW_ON, true))
        })
        showEffects()
        host.show(container, "diagnostics", R.layout.tab_advanced_diagnostics, init = {})
        val binding = TabAdvancedDiagnosticsBinding.inflate(activity.layoutInflater)
        var invalidations = 0
        val actions = SettingsHealthActionsController(activity, profiles) {
            assertTrue(profiles.getBoolean(Prefs.Key.RADIO_REAL_MODE, false))
            assertFalse(profiles.getBoolean(Prefs.Key.NEON_GLOW_ON, true))
            assertFalse(profiles.getBoolean(Prefs.Key.METAL_GLOW_ON, true))
            assertFalse(profiles.getBoolean(Prefs.Key.THERMAL_GLOW_ON, true))
            host.invalidate("effects")
            invalidations++
        }
        try {
            actions.bindRadioMode(binding)
            binding.btnApplyRadioMode.performClick()
            showEffects()
            assertEquals(1, invalidations)
            assertEquals(listOf(true, false), rendered)
        } finally { actions.dismissDialogs(); host.clear() }
    }

    @Test fun retainedAppearanceParentRestoresItsEvictedSelectedChildOnEveryShow() = withIsolatedProfiles { activity, profiles ->
        val host = SettingsTabHostController(activity, profiles, SettingsUiStyler(activity, profiles), cacheCapacity = 6)
        val container = FrameLayout(activity)
        var selectedChildShows = 0
        fun showTheme() = host.show(
            container, "appearance_theme", R.layout.tab_appearance_theme,
            onShow = { parent ->
                val nested = TabAppearanceThemeBinding.bind(parent).themeContent
                host.show(nested, "appearance_theme_choices", R.layout.tab_appearance_theme_choices,
                    onShow = { selectedChildShows++; null }, init = {})
                null
            },
            init = {}
        )
        showTheme()
        // Real inflated Views exercise parent/child hosts while independent entries consume the LRU.
        listOf("theme_dash", "disp_bright", "appearance_display", "appearance_effects_motion", "appearance_effects")
            .forEach { key -> host.show(container, key, R.layout.tab_features_dashboard, init = {}) }
        showTheme()
        host.show(container, "theme_wall", R.layout.tab_features_wallpaper, init = {})
        showTheme()
        assertEquals(3, selectedChildShows)
        host.clear()
    }

    @Test fun anOlderImageFinishingLastCannotReplaceTheNewestPreviewOrItsStyleTag() {
        val tasks = mutableListOf<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { synchronized(tasks) { tasks.add(block) } }
        }
        val files = mutableListOf<File>()
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var image: ImageView
            try {
                withIsolatedImageFiles(scenario, files) { activity, red, blue ->
                    image = ImageView(activity).apply { tag = "settings_keep_light_text" }
                    activity.setContentView(image)
                    val controller = SettingsImageController(activity, ProfilePrefsManager(activity),
                        activity.lifecycleScope, dispatcher, { activity.isDestroyed }, {},
                        artworkDispatcher = dispatcher)
                    controller.loadImageAsync(red.absolutePath, image)
                    controller.loadImageAsync(blue.absolutePath, image)
                }
                assertEquals(2, synchronized(tasks) { tasks.size })
                val newest = synchronized(tasks) { tasks.removeAt(1) }
                Thread { newest.run() }.apply { start(); join(5_000); assertFalse(isAlive) }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                val oldest = synchronized(tasks) { tasks.removeAt(0) }
                Thread { oldest.run() }.apply { start(); join(5_000); assertFalse(isAlive) }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity {
                    assertEquals(Color.BLUE, (image.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
                    assertEquals("settings_keep_light_text", image.tag)
                }
            } finally { files.forEach { it.delete() } }
        }
    }

    private fun withIsolatedImageFiles(
        scenario: ActivityScenario<MapSettingsTestActivity>, files: MutableList<File>,
        test: (MapSettingsTestActivity, File, File) -> Unit
    ) {
        scenario.onActivity { activity ->
            fun imageFile(color: Int): File {
                val file = File.createTempFile("settings_preview_", ".png", activity.cacheDir)
                files.add(file)
                val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                finally { bitmap.recycle() }
                return file
            }
            test(activity, imageFile(Color.RED), imageFile(Color.BLUE))
        }
    }

    @Test fun updateUiPausesWhileStoppedAndResumesWithTheLatestState() {
        @Suppress("UNCHECKED_CAST")
        val state = OtaUpdater.javaClass.getDeclaredField("mutableState").apply { isAccessible = true }
            .get(OtaUpdater) as MutableStateFlow<OtaState>
        val original = state.value
        var job: Job? = null
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var binding: TabGeneralUpdateBinding
            lateinit var controller: SettingsGeneralController
            val guardHolder = arrayOfNulls<DrivingActionGuard>(1)
            try {
                scenario.onActivity { activity ->
                    binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
                    val guard = DrivingActionGuard(activity).also { guardHolder[0] = it }
                    controller = SettingsGeneralController(activity, {}, {}, {}, "test", guard,
                        SettingsUiStyler(activity, ProfilePrefsManager(activity)))
                    job = controller.observeUpdate(binding)
                }
                fun awaitMessage(message: String) {
                    repeat(100) {
                        var matches = false
                        scenario.onActivity { matches = binding.txtUpdateStatus.text.toString() == message }
                        if (matches) return
                        Thread.sleep(20)
                    }
                    fail("Update UI did not render $message")
                }
                // Wait for the initial local restore before supplying synthetic states.
                awaitMessage(state.value.message)
                state.value = state.value.copy(message = "audit visible")
                awaitMessage("audit visible")
                scenario.moveToState(Lifecycle.State.CREATED)
                state.value = state.value.copy(message = "audit stopped")
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { assertEquals("audit visible", binding.txtUpdateStatus.text.toString()) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                awaitMessage("audit stopped")
            } finally {
                job?.cancel()
                scenario.onActivity { controller.dismissDialogs(); guardHolder[0]?.close() }
                state.value = original
            }
        }
    }

    @Test fun everySettingsLayoutFitsNormalAndLargeTextInLightAndDark() = withIsolatedProfiles { activity, profiles ->
        val clipped = linkedSetOf<String>()
        val layouts = listOf(R.layout.section_appearance, R.layout.section_functions, R.layout.section_connections,
            R.layout.section_system, R.layout.section_advanced, R.layout.tab_user_profile,
            R.layout.tab_features_dashboard, R.layout.tab_appearance_theme_choices, R.layout.tab_appearance_dashboard_effects,
            R.layout.tab_features_wallpaper, R.layout.tab_features_music,
            R.layout.tab_functions_music_playback, R.layout.tab_features_general, R.layout.tab_features_automation,
            R.layout.tab_display_unit, R.layout.tab_display_gps, R.layout.tab_display_brightness,
            R.layout.tab_display_darkmode, R.layout.tab_display_screen, R.layout.tab_appearance_motion, R.layout.tab_display_noche, R.layout.tab_display_led,
            R.layout.tab_connections_wifi, R.layout.tab_general_radio, R.layout.tab_general_about,
            R.layout.tab_general_update, R.layout.tab_general_exit, R.layout.tab_general_permisos,
            R.layout.tab_advanced_status, R.layout.tab_advanced_telemetry, R.layout.tab_advanced_logs,
            R.layout.tab_advanced_diagnostics, R.layout.tab_advanced_android_tweaks,
            R.layout.tab_appearance_display, R.layout.tab_appearance_theme, R.layout.tab_appearance_effects)
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) for (width in listOf(540, 1000)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val styler = SettingsUiStyler(context, profiles)
            val host = SettingsTabHostController(activity, profiles, styler)
            val wrap = host.javaClass.getDeclaredMethod("createHost", View::class.java).apply { isAccessible = true }
            for (layout in layouts) {
                val content = LayoutInflater.from(context).inflate(layout, null)
                styler.applyCommonTabStyle(content)
                // Use the production scroll wrapper rather than constraining wrap-content
                // forms to the viewport height and creating artificial clipping.
                val root = wrap.invoke(host, content) as View
                styler.applyLightThemeContrast(root)
                val density = root.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((width * density).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                fun check(view: View) {
                    if (view.visibility != View.VISIBLE) return
                    if (view is TextView && view.text.isNotBlank() && view.width == 0) {
                        clipped.add("${activity.resources.getResourceEntryName(layout)} / ${view.text.take(35)} / $theme / $scale / $width: zero width")
                    }
                    if (view is TextView && view !is EditText && view.text.isNotBlank() && view.height > 0 && view.layout != null && view.ellipsize == null && view.maxLines == Int.MAX_VALUE) {
                        val bottom = view.layout.getLineBottom(view.layout.lineCount - 1)
                        val available = view.height - view.compoundPaddingTop - view.compoundPaddingBottom
                        if (bottom > available) clipped.add("${activity.resources.getResourceEntryName(layout)} / ${view.text.take(35)} / $theme / $scale / $width: $bottom > $available")
                    }
                    if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
                }
                check(root)
                if (layout == R.layout.tab_features_automation && scale == 1.3f && width == 540) {
                    val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                    try {
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(if (theme == "Light") Color.WHITE else Color.BLACK)
                        root.draw(canvas)
                        File(activity.cacheDir, "settings_automation_$theme.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                    } finally { bitmap.recycle() }
                }
            }
            host.clear()
        }
        assertTrue("Clipped Settings text:\n${clipped.joinToString("\n")}", clipped.isEmpty())
    }

    @Test fun allSectionsAndTabsCanBeOpenedWithoutInvokingTheirActions() {
        val routes = mapOf("Appearance" to listOf("home", "theme", "display", "backgrounds", "music", "effects", "lighting"),
            "Functions" to listOf("music", "apps", "automation", "driving", "location"),
            "Connections" to listOf("wifi", "radio"), "System" to listOf("permissions", "update", "about", "actions"),
            "Advanced" to listOf("status", "telemetry", "logs", "diagnostics", "tweaks"))
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                for ((section, tabs) in routes) for (tab in tabs) {
                    val args = if (section == "Appearance") arrayOf(String::class.java, String::class.java) else arrayOf(String::class.java)
                    val method = activity.javaClass.getDeclaredMethod("mostrarSeccion$section", *args).apply { isAccessible = true }
                    if (section == "Appearance") method.invoke(activity, tab, null) else method.invoke(activity, tab)
                }
                activity.javaClass.getDeclaredMethod("mostrarSeccionUser").apply { isAccessible = true }.invoke(activity)
            }
        }
    }
}
