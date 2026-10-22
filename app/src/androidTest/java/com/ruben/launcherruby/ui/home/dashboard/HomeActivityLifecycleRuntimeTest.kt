package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.Stage
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.startup.HomeStagedStartupController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeActivityLifecycleRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun classicSurvivesRealRecreationAndClosesEveryOwner() = exercise("classic", R.id.classicMainSurface)
    @Test fun cardSurvivesRealRecreationAndClosesEveryOwner() = exercise("card", R.id.mapContainer)
    @Test fun performanceSurvivesRealRecreationAndClosesEveryOwner() = exercise("performance", R.id.tachoViewPerformance)
    @Test fun cardCanRecreateAsClassic() = exercise("card", R.id.mapContainer, "classic", R.id.classicMainSurface)
    @Test fun classicCanRecreateAsCard() = exercise("classic", R.id.classicMainSurface, "card", R.id.mapContainer)
    @Test fun cardKeepsCompatibleMapState() = exercise("card", R.id.mapContainer, cardMapEnabled = true)
    @Test fun cardDoesNotPassMapStateToClassic() = exercise("card", R.id.mapContainer, "classic", R.id.classicMainSurface, true)
    @Test fun cardDoesNotReceiveClassicState() = exercise("classic", R.id.classicMainSurface, "card", R.id.mapContainer, true)

    private fun exercise(layout: String, expectedView: Int, nextLayout: String = layout, nextView: Int = expectedView,
                         cardMapEnabled: Boolean = false) {
        val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profile = context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
        val globalBefore = global.all
        val profileBefore = profile.all
        val mapStates = mutableListOf<Bundle?>()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is HomeActivity && stage == Stage.CREATED) {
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
            if (!cardMapEnabled) awaitEssentials(launched)
            lateinit var original: HomeActivity
            lateinit var retainedMusic: MusicManager
            launched.onActivity { home ->
                original = home
                retainedMusic = home.viewModel.musicManager
                assertInflatedAndAttached(home, expectedView)
                assertHierarchyRestorationBoundary(home, layout)
            }
            assertTrue(profile.edit().putString(Prefs.Key.DASHBOARD_TIPO, nextLayout).commit())
            launched.recreate()
            instrumentation.runOnMainSync {
                assertDetached(original)
                assertTrue("Recreation released the retained MusicManager", musicScope(retainedMusic).isActive)
            }
            if (!cardMapEnabled) awaitEssentials(launched)
            lateinit var recreated: HomeActivity
            launched.onActivity { home ->
                recreated = home
                assertNotSame(original, home)
                assertSame("HomeViewModel must retain MusicManager", retainedMusic, home.viewModel.musicManager)
                assertInflatedAndAttached(home, nextView)
                assertEquals(2, mapStates.size)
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
                scenario?.close()
            } finally {
                instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback) }
                try { restore(profile, profileBefore) } finally { restore(global, globalBefore) }
            }
        }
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

    private fun awaitEssentials(scenario: ActivityScenario<HomeActivity>) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var completed = false
            scenario.onActivity { home ->
                completed = home.startupTasks.stages
                    ?.hasCompletedEssentials == true
            }
            if (completed) return
            SystemClock.sleep(25L)
        }
        fail("Home did not complete its real Essentials stage")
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
        listOf("root", "manager", "mapPreDraw", "backgroundPreDraw", "pendingSavedState",
            "inflateCardMap", "onPanelBound", "onMapSubmitted", "onPhase", "onInitialized",
            "motionAllowed", "thermalLevel", "radarRecords", "applyMotion").forEach {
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
