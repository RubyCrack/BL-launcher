package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.Drawable
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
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
                    val selectedApp = runBlocking { AppRegistryManager.loadApps(instrumentation.targetContext) }.first()
                    val packageName = selectedApp.packageName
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
                    scenario.onActivity { assertEquals(selectedApp.label, binding.txtNavAppSeleccionada.text.toString()) }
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
