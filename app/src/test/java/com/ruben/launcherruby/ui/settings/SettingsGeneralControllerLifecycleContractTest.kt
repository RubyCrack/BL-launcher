package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.widget.TextView
import android.view.View
import android.widget.FrameLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsGeneralControllerLifecycleContractTest {
    @Test fun switchingTabsCancelsSuspendedRadioPublication() = verifyPublication(PublicationCase.SWITCH_PENDING)

    @Test fun destroyingActivityCancelsSuspendedRadioPublication() = verifyPublication(PublicationCase.DESTROY_PENDING)

    @Test fun visibleRadioTabPublishesAfterResolutionCompletes() = verifyPublication(PublicationCase.VISIBLE)

    @Test fun switchingTabsAfterResolutionCancelsQueuedPublication() =
        verifyPublication(PublicationCase.SWITCH_BEFORE_PUBLICATION)

    @Test fun tabHostUsesThemedContextWithoutAnActivityStub() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { fontScale = 1.3f }
        val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        val host = SettingsTabHostController(context, profiles, SettingsUiStyler(context, profiles))
        val container = FrameLayout(context)
        try {
            host.show(container, "radio", R.layout.tab_general_radio, init = { assertSame(context, it.context) })
            assertSame(context, container.getChildAt(0).context)
            assertEquals(1.3f, container.getChildAt(0).resources.configuration.fontScale, 0f)
        } finally { host.clear() }
    }

    @Test fun dismissDialogsClosesAndReleasesTheCurrentDialog() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val guard = DrivingActionGuard(activity)
        val general = SettingsGeneralController(activity, {}, {}, {}, "test", guard,
            SettingsUiStyler(activity, ProfilePrefsManager(activity)))
        try {
            val binding = TabGeneralAboutBinding.inflate(activity.layoutInflater)
            general.bindAbout(binding)
            binding.rowLegalDocuments.performClick()
            val first = ShadowDialog.getLatestDialog()
            assertTrue(first.isShowing)
            general.dismissDialogs()
            general.dismissDialogs()
            assertFalse(first.isShowing)
            binding.rowLegalDocuments.performClick()
            val second = ShadowDialog.getLatestDialog()
            assertNotSame(first, second)
            assertTrue(second.isShowing)
        } finally {
            general.dismissDialogs()
            guard.close()
            owner.pause().stop().destroy()
        }
    }

    private enum class PublicationCase { VISIBLE, SWITCH_PENDING, DESTROY_PENDING, SWITCH_BEFORE_PUBLICATION }

    private fun verifyPublication(scenario: PublicationCase) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val activityController = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = activityController.get()
        val entry = JancarAppCatalog.radioSettings.first()
        shadowOf(activity.packageManager).installPackage(PackageInfo().apply {
            packageName = entry.packageName
            applicationInfo = ApplicationInfo().apply { packageName = entry.packageName }
            activities = arrayOf(ActivityInfo().apply {
                packageName = entry.packageName
                name = entry.activityNames.first()
                exported = true
                applicationInfo = ApplicationInfo().apply { packageName = entry.packageName }
            })
        })
        val profiles = ProfilePrefsManager(activity)
        val styler = SettingsUiStyler(activity, profiles)
        val guard = DrivingActionGuard(activity)
        val storage = TestCoroutineScheduler()
        val general = SettingsGeneralController(activity, {}, {}, {}, "test", guard, styler,
            radioDispatcher = StandardTestDispatcher(storage))
        val host = SettingsTabHostController(activity, profiles, styler)
        val container = FrameLayout(activity)
        lateinit var binding: TabGeneralRadioBinding
        lateinit var job: Job
        var destroyed = false
        try {
            host.show(container, "radio", R.layout.tab_general_radio,
                onShow = { view -> general.bindRadio(TabGeneralRadioBinding.bind(view)).also { job = it } },
                init = { view ->
                    binding = TabGeneralRadioBinding.bind(view)
                    binding.txtNoRadioSettings.visibility = View.VISIBLE
                })
            // Main has entered withContext; storage stays queued until explicitly released.
            runCurrent()
            assertTrue(job.isActive)
            assertEquals(View.VISIBLE, binding.txtNoRadioSettings.visibility)
            if (scenario == PublicationCase.SWITCH_BEFORE_PUBLICATION) {
                storage.runCurrent()
                assertTrue(job.isActive)
                assertEquals(0, binding.radioSettingsContainer.childCount)
                assertEquals(View.VISIBLE, binding.txtNoRadioSettings.visibility)
            }
            when (scenario) {
                PublicationCase.SWITCH_PENDING, PublicationCase.SWITCH_BEFORE_PUBLICATION -> host.show(container, "about", R.layout.tab_general_about, init = {})
                PublicationCase.DESTROY_PENDING -> {
                    activityController.pause().stop().destroy()
                    destroyed = true
                    runCurrent()
                }
                PublicationCase.VISIBLE -> Unit
            }
            val cancelled = scenario != PublicationCase.VISIBLE
            if (cancelled) assertTrue(job.isCancelled)
            storage.runCurrent()
            runCurrent()
            assertTrue(job.isCompleted)
            assertEquals(cancelled, job.isCancelled)
            assertEquals(if (cancelled) View.VISIBLE else View.GONE, binding.txtNoRadioSettings.visibility)
            assertEquals(if (cancelled) 0 else 1, binding.radioSettingsContainer.childCount)
            if (!cancelled) {
                val row = binding.radioSettingsContainer.getChildAt(0) as android.view.ViewGroup
                assertEquals(entry.label, (row.getChildAt(0) as TextView).text.toString())
            }
        } finally {
            host.clear()
            general.dismissDialogs()
            guard.close()
            if (!destroyed) activityController.pause().stop().destroy()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
