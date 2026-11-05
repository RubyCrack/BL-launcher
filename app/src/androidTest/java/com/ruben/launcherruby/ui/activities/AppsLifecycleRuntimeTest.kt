package com.ruben.launcherruby.ui.activities

import android.content.SharedPreferences
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.databinding.ActivityAppsBinding
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.testing.MotionTestActivity
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppsLifecycleRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = AppInfo("Test", instrumentation.targetContext.packageName, MotionTestActivity::class.java.name)

    @Test fun pausedClicksAreIgnoredAndOnlyOneLaunchIsAcceptedUntilResume() {
        val monitor = instrumentation.addMonitor(MotionTestActivity::class.java.name, null, true)
        try {
            ActivityScenario.launch(AppsActivity::class.java).use { scenario ->
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.onActivity { launch(it, target) }
                assertEquals(0, monitor.hits)
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { launch(it, target); launch(it, target) }
                assertEquals(1, monitor.hits)
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { launch(it, target) }
                assertEquals(2, monitor.hits)
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun failedLaunchAllowsImmediateRetry() {
        val monitor = instrumentation.addMonitor(MotionTestActivity::class.java.name, null, true)
        try {
            ActivityScenario.launch(AppsActivity::class.java).use { scenario ->
                scenario.onActivity {
                    launch(it, AppInfo("Missing", "missing.package", "missing.Activity"))
                    launch(it, target)
                }
                assertEquals(1, monitor.hits)
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun ambientPreferenceAndPauseAreAppliedEvenWhenThemeDoesNotChange() {
        ActivityScenario.launch(AppsActivity::class.java).use { scenario ->
            lateinit var prefs: ProfilePrefsManager
            lateinit var motionPrefs: SharedPreferences
            var previousMode: String? = null
            lateinit var background: AnimatedGradientView
            scenario.onActivity {
                prefs = ProfilePrefsManager(it)
                motionPrefs = motionPreferences(prefs)
                previousMode = motionPrefs.getString(Prefs.Key.MOTION_MODE, null)
                background = (AppsActivity::class.java.getDeclaredField("binding")
                    .apply { isAccessible = true }.get(it) as ActivityAppsBinding).animatedBackground
            }
            try {
                scenario.moveToState(Lifecycle.State.STARTED)
                assertFalse(animationDesired(background))
                instrumentation.runOnMainSync { prefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_OFF) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                assertFalse(animationDesired(background))
                scenario.moveToState(Lifecycle.State.STARTED)
                instrumentation.runOnMainSync { prefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_MEDIUM) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                assertTrue(animationDesired(background))
                scenario.moveToState(Lifecycle.State.STARTED)
                assertFalse(animationDesired(background))
            } finally {
                instrumentation.runOnMainSync { motionPrefs.edit().putString(Prefs.Key.MOTION_MODE, previousMode).commit() }
            }
        }
    }

    @Test fun selectorBreathingStopsOnPauseAndRestartsOnlyWhenMotionIsAllowed() {
        val prefs = ProfilePrefsManager(instrumentation.targetContext)
        val motionPrefs = motionPreferences(prefs)
        val previousMode = motionPrefs.getString(Prefs.Key.MOTION_MODE, null)
        try {
            instrumentation.runOnMainSync { prefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_MEDIUM) }
            ActivityScenario.launch<MainActivity>(MainActivity.profileSelectorIntent(instrumentation.targetContext)).use { scenario ->
                lateinit var original: Runnable
                scenario.onActivity { original = requireNotNull(breathing(it)); assertTrue(isBreathing(it)) }
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.onActivity { assertNull(breathing(it)); assertFalse(isBreathing(it)) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { assertNotNull(breathing(it)); assertTrue(isBreathing(it)); assertNotSame(original, breathing(it)) }
                scenario.moveToState(Lifecycle.State.STARTED)
                instrumentation.runOnMainSync { prefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_OFF) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { assertNull(breathing(it)) }
            }
        } finally {
            instrumentation.runOnMainSync { motionPrefs.edit().putString(Prefs.Key.MOTION_MODE, previousMode).commit() }
        }
    }

    private fun isBreathing(activity: MainActivity): Boolean =
        MainActivity::class.java.getDeclaredField("respirandoActivo")
            .apply { isAccessible = true }.getBoolean(activity)

    private fun breathing(activity: MainActivity): Runnable? =
        MainActivity::class.java.getDeclaredField("animadorRespiracion")
            .apply { isAccessible = true }.get(activity) as Runnable?

    private fun motionPreferences(manager: ProfilePrefsManager): SharedPreferences =
        ProfilePrefsManager::class.java.getDeclaredMethod("prefsForKey", String::class.java)
            .apply { isAccessible = true }.invoke(manager, Prefs.Key.MOTION_MODE) as SharedPreferences

    private fun launch(activity: AppsActivity, app: AppInfo) {
        AppsActivity::class.java.getDeclaredMethod("lanzarApp", AppInfo::class.java)
            .apply { isAccessible = true }.invoke(activity, app)
    }

    private fun animationDesired(background: AnimatedGradientView): Boolean {
        var desired = false
        instrumentation.runOnMainSync {
            desired = AnimatedGradientView::class.java.getDeclaredField("animadorDeseado")
                .apply { isAccessible = true }.getBoolean(background)
        }
        return desired
    }
}
