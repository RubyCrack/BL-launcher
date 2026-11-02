package com.ruben.launcherruby.ui.settings

import android.content.Intent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.updater.OtaUpdateNotifications
import com.ruben.launcherruby.ui.activities.SettingsActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OtaSettingsRouteTest {
    private fun updateIntent() = Intent(InstrumentationRegistry.getInstrumentation().targetContext, SettingsActivity::class.java)
        .putExtra("settings_section", "system")
        .putExtra("settings_tab", "update")

    @Test fun updateRouteOpensTheUpdatePageInANewSettingsInstance() {
        ActivityScenario.launch<SettingsActivity>(updateIntent()).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<View>(R.id.btnCheckUpdate).isShown)
            }
        }
    }

    @Test fun actualNotificationPendingIntentOpensUpdatesFromAnExistingSettingsTask() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val initial = Intent(context, SettingsActivity::class.java)
            .putExtra("settings_section", "functions").putExtra("settings_tab", "apps")
        ActivityScenario.launch<SettingsActivity>(initial).use {
            val notification = OtaUpdateNotifications.download(context, 0)
            notification.contentIntent.send()
            val opened = awaitPage(R.id.btnCheckUpdate)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { opened.finish() }
        }
    }

    @Test fun updateRouteAlsoWorksWhenSettingsIsAlreadyOpenElsewhere() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val initial = Intent(context, SettingsActivity::class.java)
            .putExtra("settings_section", "functions").putExtra("settings_tab", "apps")
        ActivityScenario.launch<SettingsActivity>(initial).use { scenario ->
            scenario.onActivity { activity -> activity.startActivity(updateIntent()) }
            val opened = awaitPage(R.id.btnCheckUpdate)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { opened.finish() }
            awaitPage(R.id.btnSeleccionarNavApp)
        }
    }

    private fun awaitPage(viewId: Int): SettingsActivity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = System.nanoTime() + 5_000_000_000L
        var opened: SettingsActivity? = null
        while (opened == null && System.nanoTime() < deadline) {
            instrumentation.runOnMainSync {
                opened = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<SettingsActivity>()
                    .firstOrNull { it.findViewById<View>(viewId)?.isShown == true }
            }
            if (opened == null) android.os.SystemClock.sleep(50)
        }
        return requireNotNull(opened) { "Settings page $viewId must be resumed and visible" }
    }
}
