package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.Drawable
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.hardware.apps.AppRegistryCache
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.models.AppInfo
import kotlinx.coroutines.runBlocking
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class SettingsAppIconLoadingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun openingSelectorRefreshesItsOptionsAndRevisitingRefreshesMissingSelection() {
        val context = instrumentation.targetContext
        val originalApps = runBlocking { AppRegistryManager.loadApps(context) }
        val options = runBlocking { AppRegistryManager.loadPackageApps(context) }.take(2)
        assertEquals(2, options.size)
        val firstComponent = requireNotNull(JancarAppCatalog.createLaunchIntent(context, options[0].second)?.component)
        val secondComponent = requireNotNull(JancarAppCatalog.createLaunchIntent(context, options[1].second)?.component)
        val first = AppInfo("Original label", firstComponent.packageName, firstComponent.className)
        val installed = AppInfo("Just installed", secondComponent.packageName, secondComponent.className)
        val registry = AppRegistryManager::class.java.getDeclaredField("registry")
            .apply { isAccessible = true }.get(null) as AppRegistryCache
        fun publish(apps: List<AppInfo>) = runBlocking {
            registry.invalidate(first.packageName)
            registry.load { apps }
        }
        val io = QueuedDispatcher()
        val prefix = "app_selector_${System.nanoTime()}_"
        try {
            publish(listOf(first))
            ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
                lateinit var binding: TabFeaturesGeneralBinding
                lateinit var prefs: ProfilePrefsManager
                lateinit var controller: SettingsAppSelectorController
                scenario.onActivity { activity ->
                    val isolated = object : ContextWrapper(activity) {
                        override fun getApplicationContext(): Context = this
                        override fun getSharedPreferences(name: String, mode: Int) =
                            super.getSharedPreferences(prefix + name, mode)
                    }
                    prefs = ProfilePrefsManager(isolated)
                    prefs.putString(Prefs.Key.PKG_NAV, first.packageName)
                    prefs.putString(Prefs.Key.PKG_PHONE, "missing.phone")
                    prefs.putString(Prefs.Key.PKG_SEARCH, "missing.search")
                    binding = TabFeaturesGeneralBinding.inflate(activity.layoutInflater)
                    activity.setContentView(binding.root)
                    controller = SettingsAppSelectorController(activity, prefs, activity.lifecycleScope, io)
                    controller.bindFeatureGeneralApps(binding)
                }
                drainIo(io)
                scenario.onActivity { assertEquals("Original label", binding.txtNavAppSeleccionada.text.toString()) }

                publish(listOf(first.copy(label = "Updated label"), installed))
                scenario.onActivity { binding.btnSeleccionarNavApp.performClick() }
                drainIo(io)
                onView(withText("Just installed")).inRoot(isDialog()).check(matches(isDisplayed()))
                onView(withText("App de navegación")).inRoot(isDialog()).check(matches(isDisplayed()))
                scenario.onActivity {
                    assertEquals("Updated label", binding.txtNavAppSeleccionada.text.toString())
                    controller.dismissDialogs()
                }

                publish(emptyList())
                scenario.onActivity { controller.bindFeatureGeneralApps(binding) }
                drainIo(io)
                scenario.onActivity {
                    assertEquals(binding.root.context.getString(com.ruben.launcherruby.R.string.settings_apps_empty), binding.txtNavAppSeleccionada.text.toString())
                    assertEquals(first.packageName, prefs.getString(Prefs.Key.PKG_NAV, ""))
                }
            }
        } finally {
            publish(originalApps)
            AppIconCache.trim()
            for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) {
                context.deleteSharedPreferences(prefix + name)
            }
        }
    }

    private fun drainIo(io: QueuedDispatcher) {
        while (io.hasTasks()) {
            io.runNext()
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun iconLoadingWaitsForIoAndPublishesOnlyForTheCurrentSelection() {
        for (changeSelection in listOf(false, true)) {
            AppIconCache.trim()
            val io = QueuedDispatcher()
            val prefix = "app_icon_${System.nanoTime()}_"
            try {
                ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
                    lateinit var binding: TabFeaturesGeneralBinding
                    lateinit var prefs: ProfilePrefsManager
                    lateinit var placeholder: Drawable
                    val selectedApp = runBlocking { AppRegistryManager.loadPackageApps(instrumentation.targetContext) }.first()
                    val packageName = selectedApp.second
                    scenario.onActivity { activity ->
                        val isolated = object : ContextWrapper(activity) {
                            override fun getApplicationContext(): Context = this
                            override fun getSharedPreferences(name: String, mode: Int) =
                                super.getSharedPreferences(prefix + name, mode)
                        }
                        prefs = ProfilePrefsManager(isolated)
                        prefs.putString(Prefs.Key.PKG_NAV, packageName)
                        prefs.putString(Prefs.Key.PKG_PHONE, "missing.phone")
                        prefs.putString(Prefs.Key.PKG_SEARCH, "missing.search")
                        binding = TabFeaturesGeneralBinding.inflate(activity.layoutInflater)
                        activity.setContentView(binding.root)
                        SettingsAppSelectorController(activity, prefs, activity.lifecycleScope, io)
                            .bindFeatureGeneralApps(binding)
                    }

                    io.runNext() // Enumerate apps outside Main.
                    instrumentation.waitForIdleSync()
                    assertTrue("Icon decoding must be queued on IO", io.hasTasks())
                    scenario.onActivity { assertEquals(selectedApp.first, binding.txtNavAppSeleccionada.text.toString()) }
                    assertNull(AppIconCache[packageName])
                    scenario.onActivity {
                        placeholder = binding.imgNavApp.drawable
                        if (changeSelection) prefs.putString(Prefs.Key.PKG_NAV, "missing.new.selection")
                    }
                    io.runNext()
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        assertNotNull(AppIconCache[packageName])
                        if (changeSelection) assertSame(placeholder, binding.imgNavApp.drawable)
                        else assertNotSame(placeholder, binding.imgNavApp.drawable)
                    }
                }
            } finally {
                AppIconCache.trim()
                for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) {
                    instrumentation.targetContext.deleteSharedPreferences(prefix + name)
                }
            }
        }
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            synchronized(tasks) { tasks.addLast(block) }
        }
        fun hasTasks(): Boolean = synchronized(tasks) { tasks.isNotEmpty() }
        fun runNext() { synchronized(tasks) { checkNotNull(tasks.pollFirst()) }.run() }
    }
}
