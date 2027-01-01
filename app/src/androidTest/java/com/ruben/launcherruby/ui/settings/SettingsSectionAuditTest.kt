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
import com.ruben.launcherruby.databinding.TabUserProfileBinding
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
    @Test fun canonicalPagesKeepHierarchyAndSafeControlsInBothThemesAtLargeText() = withIsolatedProfiles { activity, profiles ->
        val pages = mapOf(
            R.layout.tab_general_about to listOf(R.id.rowAppErrors, R.id.rowLegalNotice, R.id.rowLegalDocuments),
            R.layout.tab_general_update to listOf(R.id.btnCheckUpdate, R.id.btnUpdateStableChannel,
                R.id.btnUpdateBetaChannel, R.id.btnUpdateAction),
            R.layout.tab_general_permisos to listOf(R.id.btnUsageAccess, R.id.btnUbicacion, R.id.btnAudio,
                R.id.btnNotificaciones, R.id.btnImagenes, R.id.btnBluetooth, R.id.btnBattery, R.id.btnOverlay,
                R.id.btnGrantAllPermissions, R.id.btnOpenNativeSettings),
            R.layout.tab_general_radio to emptyList(),
            R.layout.tab_general_exit to listOf(R.id.rowMemoryInactivity, R.id.btnAndroidSettings,
                R.id.btnExit, R.id.btnReboot, R.id.btnReset),
            R.layout.tab_advanced_status to listOf(R.id.btnShowDiagnosticAlerts),
            R.layout.tab_advanced_telemetry to listOf(R.id.btnOpenObd, R.id.btnTelemetryAuto,
                R.id.btnTelemetryAutoAi, R.id.btnTelemetryIcar),
            R.layout.tab_advanced_logs to listOf(R.id.switchAutoStartCanLog, R.id.btnStartCanLog, R.id.btnStopCanLog,
                R.id.btnStartCombinedLog, R.id.btnChooseCanLogFolder, R.id.btnDefaultCanLogFolder, R.id.btnCaptureOemLogcat),
            R.layout.tab_advanced_diagnostics to listOf(R.id.btnTestMap, R.id.btnApplyRadioMode,
                R.id.btnExportDiagnostics, R.id.btnPreviewPhoneCard),
            R.layout.tab_advanced_android_tweaks to listOf(R.id.btnOpenAndroidSettings, R.id.btnPreviousTweak,
                R.id.btnUnavailableTweak, R.id.btnCompleteTweak, R.id.btnRestartTweaks, R.id.btnShowRestoreTweaks),
            R.layout.tab_appearance_theme_choices to listOf(R.id.btnGlobalDynamicOff, R.id.btnGlobalDynamicOn),
            R.layout.tab_connections_wifi to listOf(R.id.btnWifiOff, R.id.btnWifiOn),
            R.layout.tab_connections_obd to listOf(R.id.switchObdEnabled, R.id.btnObdClassic, R.id.btnObdBle, R.id.btnObdSearch,
                R.id.btnObdDisconnect, R.id.btnObdBluetoothSettings, R.id.btnObdExport),
            R.layout.tab_user_profile to listOf(R.id.btnSwitchProfile, R.id.btnChooseProfile, R.id.btnManageProfiles)
        )
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val density = context.resources.displayMetrics.density
            for ((layout, ids) in pages) {
                val host = SettingsTabHostController(context, profiles, SettingsUiStyler(context, profiles))
                val container = FrameLayout(context)
                lateinit var page: ViewGroup
                host.show(container, layout.toString(), layout, init = { view ->
                    page = view as ViewGroup
                    ids.forEach { page.findViewById<View>(it).visibility = View.VISIBLE }
                    page.findViewById<TextView>(R.id.btnSwitchProfile)?.text = context.getString(R.string.user_switch_profile, "PERFIL 2")
                    page.findViewById<TextView>(R.id.btnUpdateAction)?.setText(R.string.settings_update_download)
                    page.findViewById<TextView>(R.id.btnOpenAndroidSettings)?.setText(R.string.settings_android_tweaks_open_developer_options)
                    page.findViewById<View>(R.id.txtNoRadioSettings)?.visibility = View.VISIBLE
                })
                val root = container.getChildAt(0) as ViewGroup
                root.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                val content = if (page is android.widget.ScrollView) page.getChildAt(0) as ViewGroup else page
                val title = content.getChildAt(0) as TextView
                val help = content.getChildAt(1) as TextView
                assertTrue(title.text.isNotBlank() && help.text.isNotBlank())
                assertTrue(title.textSize > help.textSize)
                val surface = SettingsPalettePolicy.forTheme(theme)?.backgroundPrimary ?: Color.BLACK
                for (header in listOf(title, help)) {
                    assertFalse(header.includeFontPadding)
                    assertTrue("Unreadable Settings header in $theme",
                        androidx.core.graphics.ColorUtils.calculateContrast(header.currentTextColor, surface) >= 4.5)
                }
                for (id in ids) {
                    val control = root.findViewById<View>(id)
                    val minimumHeight = when (layout) {
                        R.layout.tab_user_profile, R.layout.tab_connections_obd -> 64
                        R.layout.tab_appearance_theme_choices, R.layout.tab_connections_wifi -> 56
                        else -> 48
                    }
                    assertTrue("Control too short: $id", control.height >= (minimumHeight * density).toInt())
                    if (control is TextView) assertFalse(control.includeFontPadding)
                    assertTrue("Control too narrow: $id", control.width >= (48 * density).toInt())
                }
                fun check(view: View) {
                    if (view.visibility != View.VISIBLE) return
                    if (view is TextView && view.text.isNotBlank()) {
                        val text = view.layout
                        assertNotNull(text)
                        assertTrue("Clipped Settings text: ${view.text}",
                            text.getLineBottom(text.lineCount - 1) <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
                        for (line in 0 until text.lineCount) {
                            assertEquals(0, text.getEllipsisCount(line))
                            assertTrue("Settings text too wide: ${view.text}", text.getLineMax(line) <= text.width + 1)
                        }
                    }
                    if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
                }
                check(root)
                host.clear()
            }
        }
    }

    @Test fun wifiRowsKeepSafeHeightAndTypographyAtLargeText() = withIsolatedProfiles { activity, _ ->
        for (scale in listOf(1f, 1.3f)) {
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val density = context.resources.displayMetrics.density
            val row = LayoutInflater.from(context).inflate(R.layout.item_wifi_red, null) as ViewGroup
            row.findViewById<TextView>(R.id.txtWifiEstado).visibility = View.VISIBLE
            row.measure(View.MeasureSpec.makeMeasureSpec((492 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            assertTrue(row.measuredHeight >= (56 * density).toInt())
            for (id in listOf(R.id.txtWifiNombre, R.id.txtWifiEstado)) {
                assertFalse(row.findViewById<TextView>(id).includeFontPadding)
            }
        }
    }

    @Test fun musicWebActionKeepsReadableContrastInBothThemes() = withIsolatedProfiles { activity, profiles ->
        for (theme in listOf("Light", "Dark")) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val root = LayoutInflater.from(activity).inflate(R.layout.tab_functions_music_playback, null)
            val styler = SettingsUiStyler(activity, profiles)
            styler.applyCommonTabStyle(root)
            styler.applyLightThemeContrast(root)
            val button = root.findViewById<TextView>(R.id.btnTrueShuffleWeb)
            val sample = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(sample)
                canvas.drawColor(Color.BLACK)
                for (background in listOf((button.parent as View).background, button.background)) {
                    background?.setBounds(0, 0, 64, 64)
                    background?.draw(canvas)
                }
                val surface = sample.getPixel(32, 32)
                val foreground = androidx.core.graphics.ColorUtils.compositeColors(button.currentTextColor, surface)
                assertTrue("Unreadable web action in $theme",
                    androidx.core.graphics.ColorUtils.calculateContrast(foreground, surface) >= 4.5)
            } finally { sample.recycle() }
        }
    }

    @Test fun musicUnitsAndLocationFitLargeTextAndSafeTargets() = withIsolatedProfiles { activity, profiles ->
        val pages = mapOf(
            R.layout.tab_functions_music_playback to listOf(R.id.btnResumeOff, R.id.btnResumeOn,
                R.id.btnTrueShuffleWeb, R.id.btnSpotifyConnect, R.id.btnSpotifyProbe, R.id.btnSpotifyDisconnect),
            R.layout.tab_display_unit to listOf(R.id.btn12h, R.id.btn24h, R.id.btnKm, R.id.btnMile,
                R.id.btnCelsius, R.id.btnFahrenheit),
            R.layout.tab_display_gps to listOf(R.id.btnMapStyleAuto, R.id.btnMapStyleLight, R.id.btnMapStyleDark,
                R.id.btnMapStyleTheme, R.id.btnMapStyleRacing, R.id.btnObtenerActuales, R.id.btnGuardarCoordenadas,
                R.id.etLatDefault, R.id.etLonDefault)
        )
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val styler = SettingsUiStyler(context, profiles)
            for ((layout, ids) in pages) {
                val root = LayoutInflater.from(context).inflate(layout, null) as ViewGroup
                root.findViewById<TextView>(R.id.txtSpotifyStatus)?.text = "Spotify no disponible. Comprueba los permisos de conexión y vuelve a intentarlo."
                root.findViewById<EditText>(R.id.etLatDefault)?.setText("-90.000000")
                root.findViewById<EditText>(R.id.etLonDefault)?.setText("180.000000")
                styler.applyCommonTabStyle(root)
                styler.applyLightThemeContrast(root)
                val density = context.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                for (id in ids) {
                    val control = root.findViewById<View>(id)
                    assertTrue("Control too short: $id", control.height >= (64 * density).toInt())
                    assertTrue("Control too narrow: $id", control.width >= (48 * density).toInt())
                }
                fun check(view: View) {
                    if (view.visibility == View.GONE) return
                    if (view is TextView && view.text.isNotEmpty()) {
                        val bounds = android.graphics.Rect()
                        view.getDrawingRect(bounds)
                        root.offsetDescendantRectToMyCoords(view, bounds)
                        assertTrue("${view.text}: outside viewport", bounds.left >= 0 && bounds.right <= root.width)
                        val text = view.layout
                        assertNotNull(text)
                        for (line in 0 until text.lineCount) {
                            assertEquals("${view.text}: ellipsized", 0, text.getEllipsisCount(line))
                            assertTrue("${view.text}: clipped at $scale", text.getLineMax(line) <= text.width + 1)
                        }
                    }
                    if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
                }
                check(root)
            }
        }
    }

    @Test fun appsAndAutomationRetainProfilePreferencesAndThermalConfirmation() = withIsolatedProfiles { activity, profiles ->
        val selector = SettingsAppSelectorController(activity, profiles, activity.lifecycleScope, kotlinx.coroutines.Dispatchers.IO)
        var confirmations = 0
        val styler = SettingsUiStyler(activity, profiles)
        val controller = SettingsFeaturesController(profiles, selector,
            { view, selected -> styler.applySegmentOptionState(view, selected) },
            { accept, _ -> confirmations++; accept() })
        for ((profile, returnMode) in listOf("PAPA" to "never", "RUBEN" to "1m")) {
            profiles.setActiveProfile(profile)
            profiles.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false)
            val apps = com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding.inflate(activity.layoutInflater)
            controller.bindFeaturesGen(apps).cancel()
            apps.btnWidgetOff.performClick()
            assertFalse(profiles.getBoolean(Prefs.Key.SHOW_ANDROID_WIDGET, true))
            val automation = com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding.inflate(activity.layoutInflater)
            controller.bindAutomation(automation).cancel()
            automation.switchAutoLaunchApps.isChecked = true
            assertTrue(profiles.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false))
            if (returnMode == "never") automation.btnReturnNever.performClick() else automation.btnReturn1m.performClick()
            assertEquals(returnMode, profiles.getString(Prefs.Key.AUTO_LAUNCH_RETURN, ""))
            assertTrue(if (returnMode == "never") automation.btnReturnNever.isSelected else automation.btnReturn1m.isSelected)
            automation.switchThermalWatchdog.isChecked = true
            assertTrue(profiles.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, false))
        }
        assertEquals(2, confirmations)
        profiles.setActiveProfile("PAPA")
        assertEquals("never", profiles.getString(Prefs.Key.AUTO_LAUNCH_RETURN, ""))
        profiles.setActiveProfile("RUBEN")
        assertEquals("1m", profiles.getString(Prefs.Key.AUTO_LAUNCH_RETURN, ""))
        selector.dismissDialogs()
    }

    @Test fun appsAndAutomationKeepLongNamesAndSafeControlsAtLargeText() = withIsolatedProfiles { activity, profiles ->
        val pages = mapOf(
            R.layout.tab_features_general to listOf(R.id.btnWidgetOff, R.id.btnWidgetOn,
                R.id.btnSeleccionarNavApp, R.id.btnSeleccionarPhoneApp, R.id.btnSeleccionarSearchApp),
            R.layout.tab_features_automation to listOf(R.id.btnReturnNever, R.id.btnReturn30s,
                R.id.btnReturn1m, R.id.btnSelectAutoLaunch1, R.id.btnSelectAutoLaunch2)
        )
        val names = listOf(R.id.txtNavAppSeleccionada, R.id.txtPhoneAppSeleccionada, R.id.txtSearchAppSeleccionada,
            R.id.txtAutoLaunch1, R.id.txtAutoLaunch2)
        val longName = "Aplicación de navegación y reproducción multimedia con un nombre especialmente largo"
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val styler = SettingsUiStyler(context, profiles)
            for ((layout, controls) in pages) {
                val root = LayoutInflater.from(context).inflate(layout, null) as ViewGroup
                for (id in names) root.findViewById<TextView>(id)?.text = longName
                styler.applyCommonTabStyle(root)
                styler.applyLightThemeContrast(root)
                val density = context.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                for (id in controls) {
                    val control = root.findViewById<View>(id)
                    assertTrue("Control too short: $id", control.height >= (64 * density).toInt())
                    assertTrue("Control too narrow: $id", control.width >= (48 * density).toInt())
                }
                fun check(view: View) {
                    if (view is TextView) {
                        val bounds = android.graphics.Rect()
                        view.getDrawingRect(bounds)
                        root.offsetDescendantRectToMyCoords(view, bounds)
                        assertTrue("${view.text}: outside viewport", bounds.left >= 0 && bounds.right <= root.width)
                        val text = view.layout
                        assertNotNull(text)
                        for (line in 0 until text.lineCount) {
                            assertEquals("${view.text}: ellipsized at $scale", 0, text.getEllipsisCount(line))
                            assertTrue("${view.text}: clipped at $scale", text.getLineMax(line) <= text.width + 1)
                        }
                        if (view.id in names) assertEquals(longName.length, text.getLineEnd(text.lineCount - 1))
                    }
                    if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
                }
                check(root)
            }
        }
    }

    @Test fun ledPresetsExposeSafeTargetsAndStoredRgbWithoutHardwareWrites() = withIsolatedProfiles { activity, profiles ->
        profiles.putInt(Prefs.Key.LED_STATIC_COLOR, Color.rgb(32, 64, 128))
        val page = com.ruben.launcherruby.databinding.TabDisplayLedBinding.inflate(activity.layoutInflater)
        SettingsLedController(activity, profiles) { view, selected -> view?.isSelected = selected }.bind(page)
        assertEquals("32", page.txtLedR.text.toString())
        assertEquals("64", page.txtLedG.text.toString())
        assertEquals("128", page.txtLedB.text.toString())
        assertEquals("#204080", page.txtLedColorHex.text.toString())
        val density = activity.resources.displayMetrics.density
        assertEquals(7, page.layoutLedPresets.childCount)
        for (i in 0 until page.layoutLedPresets.childCount) {
            val preset = page.layoutLedPresets.getChildAt(i)
            assertTrue(preset.isClickable && preset.isFocusable)
            assertTrue(preset.layoutParams.width >= (48 * density).toInt())
            assertTrue(preset.layoutParams.height >= (48 * density).toInt())
            assertFalse(preset.contentDescription.isNullOrBlank())
        }
        page.btnLedStatic.performClick()
        assertEquals(View.VISIBLE, page.layoutLedStaticControls.visibility)
        assertEquals(activity.getString(R.string.settings_led_static_description), page.txtLedModeDesc.text.toString())
        page.btnLedDynamic.performClick()
        assertEquals(View.GONE, page.layoutLedStaticControls.visibility)
        assertEquals(activity.getString(R.string.settings_led_dynamic_description), page.txtLedModeDesc.text.toString())
    }

    @Test fun remainingGraphicsControlsFitLargeTextAndSafeTargets() = withIsolatedProfiles { activity, profiles ->
        val pages = mapOf(
            R.layout.tab_features_music to listOf(R.id.btnBgOff, R.id.btnBgTheme, R.id.btnBgMusic,
                R.id.btnMusicBackgroundPalette, R.id.btnMusicBackgroundGradient, R.id.btnMusicBackgroundArtwork,
                R.id.btnMusicCanvasOff, R.id.btnMusicCanvasOn, R.id.btnCanvasSoft, R.id.btnCanvasMedium, R.id.btnCanvasHigh,
                R.id.btnVinylOff, R.id.btnVinylOn, R.id.btnMusicWidgetOff, R.id.btnMusicWidgetOn,
                R.id.btnWaveOff, R.id.btnWaveSimulated, R.id.btnWaveReactive,
                R.id.btnProgressLine, R.id.btnProgressBlock, R.id.btnProgressRing),
            R.layout.tab_appearance_motion to listOf(R.id.btnMotionOff, R.id.btnMotionLow,
                R.id.btnMotionMedium, R.id.btnMotionHigh, R.id.btnMotionCustom),
            R.layout.tab_appearance_dashboard_effects to listOf(R.id.btnGraphicsQualityStandard, R.id.btnGraphicsQualityEnhanced),
            R.layout.tab_display_led to listOf(R.id.btnLedDynamic, R.id.btnLedStatic)
        )
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val styler = SettingsUiStyler(context, profiles)
            for ((layout, ids) in pages) {
                val root = LayoutInflater.from(context).inflate(layout, null) as ViewGroup
                if (layout == R.layout.tab_display_led) {
                    SettingsLedController(activity, profiles) { view, selected -> view?.isSelected = selected }
                        .bind(com.ruben.launcherruby.databinding.TabDisplayLedBinding.bind(root))
                }
                root.findViewById<View>(R.id.layoutMotionCustom)?.visibility = View.VISIBLE
                root.findViewById<View>(R.id.layoutLedStaticControls)?.visibility = View.VISIBLE
                styler.applyCommonTabStyle(root)
                styler.applyLightThemeContrast(root)
                val density = context.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                fun check(view: View) {
                    if (view.visibility == View.GONE) return
                    if (view.isClickable) {
                        val bounds = android.graphics.Rect()
                        view.getDrawingRect(bounds)
                        root.offsetDescendantRectToMyCoords(view, bounds)
                        assertTrue("Control outside viewport at $scale: ${view.contentDescription}",
                            bounds.left >= 0 && bounds.right <= root.width)
                    }
                    if (view is TextView && view.text.isNotEmpty()) {
                        val bounds = android.graphics.Rect()
                        view.getDrawingRect(bounds)
                        root.offsetDescendantRectToMyCoords(view, bounds)
                        assertTrue("${view.text}: outside viewport at $scale", bounds.left >= 0 && bounds.right <= root.width)
                        val text = view.layout
                        assertNotNull("${view.text}: missing layout", text)
                        for (line in 0 until text.lineCount) {
                            assertEquals("${view.text}: ellipsized", 0, text.getEllipsisCount(line))
                            assertTrue("${view.text}: clipped at $scale", text.getLineMax(line) <= text.width + 1)
                        }
                    }
                    if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
                }
                check(root)
                for (id in ids) {
                    val button = root.findViewById<TextView>(id)
                    assertTrue("${button.text}: target too short", button.height >= (64 * density).toInt())
                    assertTrue("${button.text}: target too narrow", button.width >= (48 * density).toInt())
                }
            }
        }
    }

    @Test fun wallpaperChoicesFitLargeTextWithoutHorizontalScrolling() = withIsolatedProfiles { activity, profiles ->
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val root = LayoutInflater.from(context).inflate(R.layout.tab_features_wallpaper, null) as ViewGroup
            val styler = SettingsUiStyler(context, profiles)
            styler.applyCommonTabStyle(root)
            styler.applyLightThemeContrast(root)
            val density = context.resources.displayMetrics.density
            root.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            fun check(view: View) {
                assertFalse("Wallpaper choices must fit the content width", view is android.widget.HorizontalScrollView)
                if (view is TextView) {
                    val bounds = android.graphics.Rect()
                    view.getDrawingRect(bounds)
                    root.offsetDescendantRectToMyCoords(view, bounds)
                    assertTrue("${view.text}: outside viewport", bounds.left >= 0 && bounds.right <= root.width)
                    val text = view.layout
                    assertNotNull(text)
                    for (line in 0 until text.lineCount) {
                        assertEquals("${view.text}: ellipsized at $scale", 0, text.getEllipsisCount(line))
                        assertTrue("${view.text}: clipped at $scale", text.getLineMax(line) <= text.width + 1)
                    }
                }
                if (view is com.google.android.material.card.MaterialCardView) {
                    assertTrue(view.isClickable && view.isFocusable && view.isCheckable)
                    assertTrue(view.height >= (64 * density).toInt())
                }
                if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
            }
            check(root)
        }
    }

    @Test fun displayChoicesFitNarrowRadioWidthsWithLargeText() = withIsolatedProfiles { activity, profiles ->
        val pages = mapOf(
            R.layout.tab_display_darkmode to listOf(R.id.btnLight, R.id.btnDark, R.id.btnAuto),
            R.layout.tab_display_brightness to listOf(R.id.btnBrilloManual, R.id.btnBrilloAuto),
            R.layout.tab_display_noche to listOf(R.id.btnNocheAuto, R.id.btnNocheGps, R.id.btnNocheOn, R.id.btnNocheOff),
            R.layout.tab_display_screen to listOf(R.id.btnScreenOff, R.id.btnScreenOn)
        )
        for (theme in listOf("Light", "Dark")) for (scale in listOf(1f, 1.3f)) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
            val context = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
            val styler = SettingsUiStyler(context, profiles)
            for ((layout, ids) in pages) {
                val root = LayoutInflater.from(context).inflate(layout, null)
                styler.applyCommonTabStyle(root)
                styler.applyLightThemeContrast(root)
                val density = context.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                for (id in ids) {
                    val button = root.findViewById<TextView>(id)
                    val bounds = android.graphics.Rect()
                    button.getDrawingRect(bounds)
                    (root as ViewGroup).offsetDescendantRectToMyCoords(button, bounds)
                    assertTrue("${button.text}: target too short", button.height >= (64 * density).toInt())
                    assertTrue("${button.text}: target too narrow", button.width >= (48 * density).toInt())
                    assertTrue("${button.text}: outside viewport at $scale", bounds.left >= 0 && bounds.right <= root.width)
                    assertTrue("${button.text}: text clipped at $scale",
                        button.paint.measureText(button.text.toString()) <= button.width - button.compoundPaddingLeft - button.compoundPaddingRight)
                }
            }
        }
    }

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

    @Test fun profilePreviewSamplesForTheCropWithoutKeepingAFullSizePhoto() {
        val source = Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888)
        val file = File.createTempFile("settings_avatar_", ".png",
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            source.recycle()
            ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
                val work = java.util.concurrent.LinkedBlockingQueue<Runnable>()
                val dispatcher = object : CoroutineDispatcher() {
                    override fun dispatch(context: CoroutineContext, block: Runnable) { work.add(block) }
                }
                lateinit var avatar: ImageView
                scenario.onActivity { activity ->
                    val binding = TabUserProfileBinding.inflate(activity.layoutInflater)
                    avatar = binding.imgUserPhoto
                    val controller = SettingsImageController(activity, ProfilePrefsManager(activity),
                        activity.lifecycleScope, dispatcher, { activity.isDestroyed }, {},
                        artworkDispatcher = dispatcher)
                    controller.loadImageAsync(file.path, avatar)
                    activity.setContentView(binding.root)
                    controller.clear()
                    controller.loadImageAsync(file.path, avatar)
                }
                checkNotNull(work.poll(5, java.util.concurrent.TimeUnit.SECONDS)).run()
                scenario.onActivity {
                    assertTrue(work.isEmpty())
                    val photo = (avatar.drawable as BitmapDrawable).bitmap
                    assertTrue(photo.height in avatar.height until avatar.height * 2)
                    assertEquals(photo.height * 2, photo.width)
                }
            }
        } finally {
            if (!source.isRecycled) source.recycle()
            file.delete()
        }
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
            val host = SettingsTabHostController(context, profiles, SettingsUiStyler(context, profiles))
            val container = FrameLayout(context)
            for (layout in layouts) {
                host.show(container, layout.toString(), layout, init = {})
                val root = container.getChildAt(0)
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
