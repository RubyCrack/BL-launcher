package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.settings.SettingsGpsController
import com.ruben.launcherruby.ui.settings.SettingsUiStyler
import java.util.UUID
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCardMapSurfaceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MapSettingsTestActivity
    private lateinit var context: Context
    private lateinit var profile: ProfilePrefsManager
    private val files = mutableSetOf<String>()
    private val prefix = "card_map_test_${UUID.randomUUID()}_"

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            MapSettingsTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MapSettingsTestActivity
        context = object : ContextWrapper(activity.applicationContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val isolated = prefix + name
                files += isolated
                return super.getSharedPreferences(isolated, mode)
            }
        }
        context.getSharedPreferences(Prefs.FILE, 0).edit().putString(Prefs.Key.PERFIL_ACTIVO, "RUBEN").commit()
        profile = ProfilePrefsManager(context)
    }

    @After fun closeHost() {
        instrumentation.runOnMainSync { activity.finish() }
        files.forEach { instrumentation.targetContext.deleteSharedPreferences(it) }
    }

    @Test fun cardWithoutMapKeepsPanelControlsWidgetsAndGeometryWithoutInflatingSdk() {
        instrumentation.runOnMainSync {
            val binding = ActivityHomeCardBinding.inflate(activity.layoutInflater)
            val views = HomeViews()
            var volumeActions = 0
            val controller = HomeCardDashboardController(binding, views,
                onWeatherRefresh = {}, onMapZoomIn = {}, onMapZoomOut = {},
                onMapVolume = { volumeActions++ }, onMapCenter = {})
            controller.bindShell()
            controller.setMapSurfaceEnabled(false)
            activity.setContentView(binding.root)
            binding.root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            binding.root.layout(0, 0, 1280, 720)
            assertFalse(controller.inflateMapContent())
            assertNull(binding.root.findViewById<View>(R.id.mapView))
            assertSame(binding.stubMapView, binding.root.findViewById(R.id.stubMapView))
            assertEquals(View.VISIBLE, binding.cardMapDisabledMessage.visibility)
            assertTrue(binding.mapContainer.width > 0)
            assertSame(binding.iconGps, views.iconGps)
            assertSame(binding.iconBluetooth, views.iconBluetooth)
            assertSame(binding.navInfoCard, views.navInfoCard)
            assertSame(binding.safeRouteViewCard, views.safeRouteViewCard)
            assertSame(binding.musicWidget, views.musicWidget)
            assertSame(binding.btnVolume, views.btnVolume)
            assertFalse(binding.btnZoomInCard.isEnabled || binding.btnZoomOutCard.isEnabled || binding.btnCompass.isEnabled)
            assertTrue(binding.btnVolume.isEnabled)
            binding.btnVolume.performClick()
            assertEquals(1, volumeActions)
            val dimensions = binding.mapContainer.width to binding.mapContainer.height
            controller.setMapSurfaceEnabled(true)
            assertEquals(View.GONE, binding.cardMapDisabledMessage.visibility)
            assertTrue(binding.btnZoomInCard.isEnabled && binding.btnCompass.isEnabled)
            assertEquals(dimensions, binding.mapContainer.width to binding.mapContainer.height)
            assertNull(binding.root.findViewById<View>(R.id.mapView))
        }
    }

    @Test fun settingsToggleIsPerProfileIndependentOfGpsAndRecordedInDiagnostics() {
        for (theme in listOf("Dark", "Light")) {
            instrumentation.runOnMainSync {
                profile.setActiveProfile("RUBEN")
                profile.putBoolean(Prefs.Key.CARD_MAP_ENABLED, true)
                profile.putBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, false)
                profile.putBoolean(Prefs.Key.GPS_ACTIVADO, false)
                profile.putBoolean(Prefs.Key.RADAR_ON, true)
                profile.putString(Prefs.Key.DASHBOARD_TIPO, "card")
                profile.putString(Prefs.Key.UI_THEME, theme)
                val binding = TabDisplayGpsBinding.inflate(activity.layoutInflater)
                SettingsGpsController(activity, profile) { _, _ -> }.bind(binding)
                SettingsUiStyler(activity, profile).apply {
                    applyCommonTabStyle(binding.root)
                    applyLightThemeContrast(binding.root)
                }
                activity.setContentView(binding.root)
                assertTrue(binding.switchCardMap.isChecked && binding.switchCardMap.isEnabled)
                assertFalse(binding.switchDynamicZoom.isChecked)
                assertFalse(binding.switchDynamicZoom.isEnabled)
                binding.switchGpsMaster.isChecked = true
                assertTrue(binding.switchDynamicZoom.isEnabled)
                binding.switchDynamicZoom.performClick()
                assertTrue(profile.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, false))
                binding.switchGpsMaster.isChecked = false
                binding.switchCardMap.performClick()
                assertFalse(profile.getBoolean(Prefs.Key.CARD_MAP_ENABLED, true))
                assertFalse(profile.getBoolean(Prefs.Key.GPS_ACTIVADO, true))
                assertTrue(profile.getBoolean(Prefs.Key.RADAR_ON, false))
                val snapshot = DiagnosticGraphicsContext.capture(context)
                assertTrue(snapshot.configured.contains("mapDynamicZoom=true"))
                assertTrue(snapshot.configured.contains("cardMapEnabled=false"))
                assertTrue(snapshot.configured.contains("mapSurfaceEnabled=false"))
                profile.setActiveProfile("PAPA")
                assertFalse(profile.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM))
                assertTrue(profile.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED))
                profile.setActiveProfile("RUBEN")
                assertFalse(profile.getBoolean(Prefs.Key.CARD_MAP_ENABLED, true))
            }
            instrumentation.waitForIdleSync()
            // Wait for the new content's buffer, not the previous Card/launch transition.
            android.os.SystemClock.sleep(350)
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { assertTrue(activity.hasWindowFocus()) }
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                File(instrumentation.targetContext.filesDir, "card_map_settings_$theme.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
        }
    }
}
