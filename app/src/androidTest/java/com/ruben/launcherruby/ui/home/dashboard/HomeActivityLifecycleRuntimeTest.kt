package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.location.Location
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.Stage
import com.google.android.gms.maps.MapView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.testing.MotionTestActivity
import com.ruben.launcherruby.ui.activities.AppsActivity
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.home.startup.HomeStagedStartupController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HomeActivityLifecycleRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private enum class Destination { SETTINGS, APPS, NEW_TASK }

    @Test fun classicSurvivesRealRecreationAndClosesEveryOwner() = exercise("classic", R.id.classicMainSurface)
    @Test fun classicKeepsPresentingUntilAppDrawerDraws() =
        exercise("classic", R.id.classicMainSurface, destination = Destination.APPS)
    @Test fun classicKeepsPresentingWhenAnAppOpensFromApplicationContext() =
        exercise("classic", R.id.classicMainSurface, destination = Destination.NEW_TASK)
    @Test fun cardSurvivesRealRecreationAndClosesEveryOwner() = exercise("card", R.id.mapContainer)
    @Test fun performanceSurvivesRealRecreationAndClosesEveryOwner() = exercise("performance", R.id.tachoViewPerformance)
    @Test fun cardCanRecreateAsClassic() = exercise("card", R.id.mapContainer, "classic", R.id.classicMainSurface)
    @Test fun classicCanRecreateAsCard() = exercise("classic", R.id.classicMainSurface, "card", R.id.mapContainer)
    @Test fun cardCanRecreateAsPerformance() = exercise("card", R.id.mapContainer, "performance", R.id.tachoViewPerformance)
    @Test fun classicCanRecreateAsPerformance() = exercise("classic", R.id.classicMainSurface, "performance", R.id.tachoViewPerformance)
    @Test fun performanceCanRecreateAsCard() = exercise("performance", R.id.tachoViewPerformance, "card", R.id.mapContainer)
    @Test fun performanceCanRecreateAsClassic() = exercise("performance", R.id.tachoViewPerformance, "classic", R.id.classicMainSurface)
    @Test fun cardDoesNotPassMapStateToPerformance() = exercise("card", R.id.mapContainer, "performance", R.id.tachoViewPerformance, true)
    @Test fun cardResumesAsPerformanceAfterSettings() = exercise("card", R.id.mapContainer, "performance", R.id.tachoViewPerformance, destination = Destination.SETTINGS)
    @Test fun classicResumesAsPerformanceAfterSettings() = exercise("classic", R.id.classicMainSurface, "performance", R.id.tachoViewPerformance, destination = Destination.SETTINGS)
    @Test fun classicSwitchesToCardInPlaceAfterSettings() = exercise("classic", R.id.classicMainSurface, "card", R.id.mapContainer, destination = Destination.SETTINGS)
    @Test fun cardSwitchesToClassicInPlaceAfterSettings() = exercise("card", R.id.mapContainer, "classic", R.id.classicMainSurface, destination = Destination.SETTINGS)
    @Test fun performanceSwitchesToCardInPlaceAfterSettings() = exercise("performance", R.id.tachoViewPerformance, "card", R.id.mapContainer, destination = Destination.SETTINGS)
    @Test fun performanceSwitchesToClassicInPlaceAfterSettings() = exercise("performance", R.id.tachoViewPerformance, "classic", R.id.classicMainSurface, destination = Destination.SETTINGS)
    @Test fun failedPresentationRetirementFallsBackToRecreationWithoutUsingDetachedViews() =
        exercise("classic", R.id.classicMainSurface, "performance", R.id.tachoViewPerformance,
            destination = Destination.SETTINGS, failReplacement = true)
    @Test fun cardKeepsCompatibleMapState() = exercise("card", R.id.mapContainer, cardMapEnabled = true)
    @Test fun cardDoesNotPassMapStateToClassic() = exercise("card", R.id.mapContainer, "classic", R.id.classicMainSurface, true)
    @Test fun cardDoesNotReceiveClassicState() = exercise("classic", R.id.classicMainSurface, "card", R.id.mapContainer, true)

    @Test fun homeReusesCompatibleMapsAcrossProfileAndDashboardChanges() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, android.Manifest.permission.ACCESS_FINE_LOCATION
        )
        val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val papa = context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
        val ruben = context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
        val snapshots = listOf(global, papa, ruben).associateWith { it.all }
        try {
            assertTrue(global.edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA")
                .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
                .putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true)
                .putBoolean(Prefs.Key.GPS_ACTIVADO, true)
                .putBoolean("startup_permissions_prompted_v1", true)
                .putBoolean("startup_follow_up_allowed_v1", false).commit())
            for (profile in listOf(papa, ruben)) {
                assertTrue(profile.edit().putString(Prefs.Key.DASHBOARD_TIPO, "card")
                    .putBoolean(Prefs.Key.CARD_MAP_ENABLED, true)
                    .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false)
                    .putString(Prefs.Key.UNIDAD_VEL, if (profile === papa) "km" else "mi").commit())
            }
            ActivityScenario.launch<HomeActivity>(Intent(context, HomeActivity::class.java)
                .setAction("com.ruben.launcherruby.test.HOME_LIFECYCLE")).use { scenario ->
                awaitEssentials(scenario, requireSettled = true)
                fun awaitMap(loaded: Boolean = false): View {
                    val deadline = SystemClock.elapsedRealtime() + 15000
                    while (SystemClock.elapsedRealtime() < deadline) {
                        var map: View? = null
                        scenario.onActivity {
                            if (it.mapManager != null && (!loaded || MapDiagnostics.snapshot(null).lastMapLoadedAgeMs != null)) {
                                map = it.findViewById(R.id.mapView)
                            }
                        }
                        map?.let { return it }
                        SystemClock.sleep(50)
                    }
                    error("Card map was not initialized")
                }
                lateinit var original: HomeActivity
                val map = awaitMap()
                scenario.onActivity { original = it }
                fun switchTo(profile: String, dashboard: String) {
                    scenario.onActivity { it.profileSwitchController.toggleProfile() }
                    val deadline = SystemClock.elapsedRealtime() + 5000
                    while (SystemClock.elapsedRealtime() < deadline) {
                        var applied = false
                        scenario.onActivity {
                            assertSame(original, it)
                            applied = it.profilePrefs.activeProfile == profile &&
                                it.prefsCache.velocidadEsKm == (profile == "PAPA") &&
                                it.dashboardCoordinator.dashboardActual == dashboard
                        }
                        if (applied) return
                        SystemClock.sleep(25)
                    }
                    fail("Profile $profile was not applied to $dashboard")
                }
                repeat(2) {
                    switchTo(if (it % 2 == 0) "RUBEN" else "PAPA", "card")
                    scenario.onActivity { assertSame(map, it.findViewById<View>(R.id.mapView)) }
                }
                assertTrue(ruben.edit().putString(Prefs.Key.DASHBOARD_TIPO, "classic").commit())
                switchTo("RUBEN", "classic")
                scenario.onActivity {
                    assertFalse(map.isAttachedToWindow)
                    assertNull(it.mapManager)
                }
                switchTo("PAPA", "card")
                val cardMap = awaitMap(loaded = true)
                assertNotSame(map, cardMap)
                val cardManager = requireNotNull(MapManager.getInstancia())
                fun switchDashboard(dashboard: String, expectedView: Int, enabled: Boolean = true) {
                    scenario.moveToState(Lifecycle.State.CREATED)
                    assertTrue(papa.edit().putString(Prefs.Key.DASHBOARD_TIPO, dashboard)
                        .putBoolean(Prefs.Key.CARD_MAP_ENABLED, enabled).commit())
                    scenario.moveToState(Lifecycle.State.RESUMED)
                    awaitDashboard(scenario, expectedView)
                    scenario.onActivity { assertSame(original, it) }
                }
                val camera = requireNotNull(field(cardManager, "cameraController"))
                val markerMotion = requireNotNull(field(camera, "markerMotionController"))
                scenario.onActivity {
                    it.mapPresentationController.updateRealPosition(Location("gps").apply {
                        latitude = 40.4168
                        longitude = -3.7038
                        accuracy = 8f
                        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    })
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { assertNotNull("The fresh fix must produce a car marker", field(markerMotion, "marker")) }

                switchDashboard("classic", R.id.classicMainSurface)
                scenario.onActivity {
                    assertNull(cardMap.parent)
                    assertNull(it.mapManager)
                }
                assertSame(cardManager, MapManager.getInstancia())
                switchDashboard("performance", R.id.tachoViewPerformance)
                switchDashboard("card", R.id.mapContainer)
                assertSame(cardMap, awaitMap())
                val rendered = CountDownLatch(1)
                scenario.onActivity {
                    assertSame(cardManager, it.mapManager)
                    (cardMap as MapView).getMapAsync { googleMap ->
                        googleMap.snapshot { bitmap ->
                            if (bitmap != null) {
                                bitmap.recycle()
                                rendered.countDown()
                            }
                        }
                    }
                }
                assertTrue("The retained map must render after reattachment", rendered.await(5, TimeUnit.SECONDS))
                scenario.onActivity {
                    assertNotNull("Returning before expiry must retain the car marker", field(markerMotion, "marker"))
                    it.mapPresentationController.expirePosition()
                    assertNull("An expired fix must remove the car marker", field(markerMotion, "marker"))
                }

                switchDashboard("classic", R.id.classicMainSurface)
                scenario.onActivity { it.onLowMemory() }
                assertNull(MapManager.getInstancia())
                switchDashboard("card", R.id.mapContainer)
                val newMap = awaitMap(loaded = true)
                assertNotSame(cardMap, newMap)
                switchDashboard("card", R.id.mapContainer, enabled = false)
                scenario.onActivity {
                    assertNull(newMap.parent)
                    assertNull(it.mapManager)
                }
                assertNull(MapManager.getInstancia())
            }
        } finally {
            snapshots.forEach { (prefs, before) -> restore(prefs, before) }
        }
    }

    private fun exercise(layout: String, expectedView: Int, nextLayout: String = layout, nextView: Int = expectedView,
                         cardMapEnabled: Boolean = false, destination: Destination? = null,
                         failReplacement: Boolean = false) {
        val resumeAfterSettings = destination == Destination.SETTINGS
        val replacesInPlace = resumeAfterSettings && !failReplacement
        val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profile = context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
        val globalBefore = global.all
        val profileBefore = profile.all
        val mapStates = mutableListOf<Bundle?>()
        var fullScreenSection: Activity? = null
        var home: HomeActivity? = null
        var homeActiveAtSectionDraw: Boolean? = null
        val callback = ActivityLifecycleCallback { activity, stage ->
            val isDestination = when (destination) {
                Destination.SETTINGS -> activity is SettingsActivity
                Destination.APPS -> activity is AppsActivity
                Destination.NEW_TASK -> activity is MotionTestActivity
                null -> false
            }
            if (stage == Stage.RESUMED && isDestination) {
                fullScreenSection = activity
                activity.window.decorView.doOnPreDraw {
                    homeActiveAtSectionDraw = home?.mediaCoordinator?.hostResumed
                }
            }
            if (activity is HomeActivity && stage == Stage.CREATED) {
                home = activity
                mapStates += field(activity.mapPresentationController, "pendingSavedState") as Bundle?
                // Check SDK input before the first frame without starting the external renderer.
                if (cardMapEnabled) activity.mapPresentationController.cancelPendingMapWork()
            }
        }
        instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(callback) }
        var scenario: ActivityScenario<HomeActivity>? = null
        try {
            assertTrue(global.edit().clear()
                .putString(Prefs.Key.PERFIL_ACTIVO, "PAPA")
                .putString(Prefs.Key.PERFIL_POR_DEFECTO, "PAPA")
                .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
                .putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true)
                .putBoolean("startup_permissions_prompted_v1", true)
                .putBoolean("startup_follow_up_allowed_v1", false)
                .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false)
                .commit())
            assertTrue(profile.edit().clear()
                .putString(Prefs.Key.DASHBOARD_TIPO, layout)
                .putBoolean(Prefs.Key.CARD_MAP_ENABLED, cardMapEnabled)
                .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false)
                .commit())
            val launched = ActivityScenario.launch<HomeActivity>(Intent(context, HomeActivity::class.java)
                .setAction("com.ruben.launcherruby.test.HOME_LIFECYCLE"))
            scenario = launched
            if (!cardMapEnabled) awaitEssentials(launched, requireSettled = destination != null)
            lateinit var original: HomeActivity
            lateinit var retainedMusic: MusicManager
            lateinit var originalRoot: View
            lateinit var originalMedia: com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator
            lateinit var originalMap: com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
            launched.onActivity { home ->
                original = home
                retainedMusic = home.viewModel.musicManager
                originalRoot = home.dashboardCoordinator.root
                originalMedia = home.mediaCoordinator
                originalMap = home.mapPresentationController
                assertInflatedAndAttached(home, expectedView)
                assertHierarchyRestorationBoundary(home, layout)
                if (failReplacement) {
                    val presentation = requireNotNull(home.dashboardCoordinator.activeDashboard)
                    val failing = object : HomeDashboardPresentation by presentation {
                        override fun destroy() {
                            presentation.destroy()
                            error("Injected dashboard retirement failure")
                        }
                    }
                    home.dashboardCoordinator.javaClass.getDeclaredField("activeDashboard")
                        .apply { isAccessible = true }.set(home.dashboardCoordinator, failing)
                }
            }
            if (destination != null) {
                launched.onActivity {
                    when (destination) {
                        Destination.SETTINGS -> assertTrue(it.views.btnSettings.performClick())
                        Destination.APPS -> assertTrue(it.views.btnApps.performClick())
                        Destination.NEW_TASK -> it.applicationContext.startActivity(
                            Intent(it, MotionTestActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                        )
                    }
                }
                val deadline = SystemClock.elapsedRealtime() + 10_000L
                var opened = false
                while (!opened && SystemClock.elapsedRealtime() < deadline) {
                    instrumentation.runOnMainSync {
                        opened = fullScreenSection != null &&
                            ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(original) == Stage.STOPPED
                    }
                    if (!opened) SystemClock.sleep(25L)
                }
                assertTrue("The destination did not cover Home", opened)
                assertEquals("Home should present normally until the destination draws", true, homeActiveAtSectionDraw)
                instrumentation.runOnMainSync { assertFalse(original.mediaCoordinator.hostResumed) }
            }
            if (destination != null && !resumeAfterSettings) {
                instrumentation.runOnMainSync {
                    val section = requireNotNull(fullScreenSection)
                    if (section is AppsActivity) {
                        assertTrue(section.findViewById<View>(R.id.btnCerrarApps).performClick())
                    } else {
                        section.finish()
                    }
                }
                awaitEssentials(launched, requireSettled = true)
                launched.onActivity {
                    assertSame(original, it)
                    assertTrue(it.mediaCoordinator.hostResumed)
                }
                return
            }
            assertTrue(profile.edit().putString(Prefs.Key.DASHBOARD_TIPO, nextLayout).commit())
            if (resumeAfterSettings) {
                instrumentation.runOnMainSync { requireNotNull(fullScreenSection).finish() }
                awaitDashboard(launched, nextView)
            } else launched.recreate()
            instrumentation.runOnMainSync {
                if (replacesInPlace) {
                    assertTrue(original.dashboardCoordinator.isAttached)
                    assertNull(originalRoot.parent)
                    assertNull(field(originalMedia, "activity"))
                    assertNull(field(originalMap, "activity"))
                    assertNull(originalMap.manager)
                } else assertDetached(original)
                assertTrue("Recreation released the retained MusicManager", musicScope(retainedMusic).isActive)
            }
            if (!cardMapEnabled) awaitEssentials(launched, requireSettled = resumeAfterSettings)
            lateinit var recreated: HomeActivity
            launched.onActivity { home ->
                recreated = home
                if (replacesInPlace) {
                    assertSame("A settled dashboard switch must retain Home", original, home)
                    assertNotSame(originalRoot, home.dashboardCoordinator.root)
                    assertNotSame(originalMedia, home.mediaCoordinator)
                    assertNotSame(originalMap, home.mapPresentationController)
                    assertFalse(home.dashboardCoordinator.destructionPrepared)
                    assertFalse(home.views.txtClock?.text.isNullOrBlank())
                } else assertNotSame(original, home)
                assertSame("HomeViewModel must retain MusicManager", retainedMusic, home.viewModel.musicManager)
                assertInflatedAndAttached(home, nextView)
                assertEquals(if (replacesInPlace) 1 else 2, mapStates.size)
                assertNull(mapStates.first())
                if (cardMapEnabled && layout == "card" && nextLayout == "card") {
                    assertEquals("card", mapStates.last()?.getString("home.saved_dashboard_type"))
                } else assertNull(mapStates.last())
            }
            launched.close()
            scenario = null
            instrumentation.runOnMainSync {
                assertDetached(recreated)
                assertFalse("Final ViewModel destruction must cancel music work", musicScope(retainedMusic).isActive)
            }
        } finally {
            try {
                instrumentation.runOnMainSync { fullScreenSection?.takeUnless { it.isDestroyed }?.finish() }
                scenario?.close()
            } finally {
                instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback) }
                try { restore(profile, profileBefore) } finally { restore(global, globalBefore) }
            }
        }
    }

    private fun awaitDashboard(scenario: ActivityScenario<HomeActivity>, expectedView: Int) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            scenario.onActivity { ready = it.findViewById<View>(expectedView) != null }
            if (ready) return
            SystemClock.sleep(25L)
        }
        fail("Home did not recreate the selected dashboard on resume")
    }

    private fun assertHierarchyRestorationBoundary(home: HomeActivity, layout: String) {
        val content = home.findViewById<ViewGroup>(android.R.id.content)
        val probe = TextView(home).apply {
            id = View.generateViewId()
            freezesText = true
            text = "saved hierarchy"
        }
        content.addView(probe)
        try {
            val saved = Bundle()
            val save = Activity::class.java.getDeclaredMethod("onSaveInstanceState", Bundle::class.java)
                .apply { isAccessible = true }
            val restore = Activity::class.java.getDeclaredMethod("onRestoreInstanceState", Bundle::class.java)
                .apply { isAccessible = true }
            save.invoke(home, saved)
            assertEquals(layout, saved.getString("home.saved_dashboard_type"))
            probe.text = "current hierarchy"
            restore.invoke(home, saved)
            assertEquals("saved hierarchy", probe.text.toString())
            for (sourceLayout in listOf("classic", "card", "performance", null).filter { it != layout }) {
                saved.putString("home.saved_dashboard_type", sourceLayout)
                probe.text = "current hierarchy"
                restore.invoke(home, saved)
                assertEquals("Restored foreign or unidentified hierarchy: $sourceLayout", "current hierarchy", probe.text.toString())
            }
        } finally {
            content.removeView(probe)
        }
    }

    private fun awaitEssentials(scenario: ActivityScenario<HomeActivity>, requireSettled: Boolean = false) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var completed = false
            scenario.onActivity { home ->
                val stages = home.startupTasks.stages
                // Startup stays complete while another activity still covers Home.
                completed = home.lifecycle.currentState == Lifecycle.State.RESUMED &&
                    (if (requireSettled) stages.isSettled else stages.hasCompletedEssentials)
            }
            if (completed) return
            SystemClock.sleep(25L)
        }
        fail("Home did not resume and complete startup (requireSettled=$requireSettled)")
    }

    private fun assertInflatedAndAttached(home: HomeActivity, expectedView: Int) {
        assertFalse(home.isFinishing)
        assertNotNull("The selected dashboard must actually be inflated", home.findViewById<View>(expectedView))
        assertSame(home, field(home.dashboardCoordinator, "activity"))
        assertSame(home, field(home.mediaCoordinator, "activity"))
        assertSame(home, field(home.telemetryCoordinator, "activity"))
        assertSame(home, field(home.mapPresentationController, "activity"))
        assertNotNull(field(home.dashboardCoordinator, "activeDashboard"))
        assertNotNull(field(home.mediaCoordinator, "viewRefs"))
    }

    private fun assertDetached(home: HomeActivity) {
        assertTrue(home.isDestroyed)
        listOf(home.dashboardCoordinator, home.mediaCoordinator, home.telemetryCoordinator,
            home.mapPresentationController).forEach { owner ->
            assertNull("${owner.javaClass.simpleName} kept its Activity", field(owner, "activity"))
        }
        assertNull(field(home.dashboardCoordinator, "activeDashboard"))
        assertNull(field(home.dashboardCoordinator, "viewRefs"))
        assertNull(field(home.mediaCoordinator, "viewRefs"))
        val map = home.mapPresentationController
        listOf("root", "manager", "parkedMap", "mapPreDraw", "backgroundPreDraw", "pendingSavedState",
            "lastRealPosition", "mapStartupJob", "sdkPreparation",
            "inflateCardMap", "onPanelBound", "onMapSubmitted", "onPhase", "onInitialized",
            "motionAllowed", "thermalLevel", "radarRecords", "applyMotion", "isRealPositionFresh").forEach {
            assertNull("Map kept $it", field(map, it))
        }
        assertFalse(field(map, "initializationPending") as Boolean)
        // Retained messages must stay harmless even if a third party already dequeued them.
        (field(map, "mapInitializationRunnable") as Runnable).run()
        (field(map, "postMapStartupRunnable") as Runnable).run()
        assertNull(field(map, "manager"))
        home.views.javaClass.declaredFields.filter { View::class.java.isAssignableFrom(it.type) }.forEach {
            it.isAccessible = true
            assertNull("HomeViews kept ${it.name}", it.get(home.views))
        }
    }

    private fun musicScope(manager: MusicManager) = field(manager, "scope") as CoroutineScope

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)

    private fun restore(prefs: SharedPreferences, snapshot: Map<String, *>) {
        val editor = prefs.edit().clear()
        snapshot.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
                else -> error("Unsupported preference type for $key")
            }
        }
        assertTrue("Preference restore failed", editor.commit())
    }
}
