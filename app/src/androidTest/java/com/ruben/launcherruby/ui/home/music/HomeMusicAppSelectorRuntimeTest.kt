package com.ruben.launcherruby.ui.home.music

import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMusicAppSelectorRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
        override val lifecycle: Lifecycle get() = registry
    }

    @Test fun eachDiscoveryReadsCurrentInventory() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var controller: HomeMusicAppSelectorController
            lateinit var manager: MusicManager
            lateinit var owner: Owner
            scenario.onActivity { activity ->
                val prefs = ProfilePrefsManager(activity)
                owner = Owner()
                manager = MusicManager(activity, prefs)
                controller = HomeMusicAppSelectorController(activity, owner.lifecycleScope, manager, prefs)
            }
            try {
                runBlocking(Dispatchers.IO) {
                    val baseline = discover(controller, null)
                    // Framework package is installed but does not advertise a music application.
                    assertFalse(baseline.any { it.second == "android" })
                    assertTrue(discover(controller, "android").any { it.second == "android" })
                    assertFalse(discover(controller, null).any { it.second == "android" })
                }
            } finally { scenario.onActivity { controller.dismiss(); manager.liberar(); owner.registry.currentState = Lifecycle.State.DESTROYED } }
        }
    }

    @Test fun dismissedRequestNeverOpensDialog() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var controller: HomeMusicAppSelectorController
            lateinit var manager: MusicManager
            lateinit var owner: Owner
            scenario.onActivity { activity ->
                owner = Owner()
                val prefs = ProfilePrefsManager(activity)
                manager = MusicManager(activity, prefs)
                controller = HomeMusicAppSelectorController(activity, owner.lifecycleScope, manager, prefs)
                controller.showSelector(View(activity))
                controller.dismiss()
            }
            try {
                runBlocking { withTimeout(5_000L) {
                    owner.lifecycleScope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
                } }
                instrumentation.runOnMainSync {
                    assertNull(controller.javaClass.getDeclaredField("selectorDialog").apply { isAccessible = true }.get(controller))
                }
            } finally { scenario.onActivity { controller.dismiss(); manager.liberar(); owner.registry.currentState = Lifecycle.State.DESTROYED } }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun discover(controller: HomeMusicAppSelectorController, activePackage: String?): List<Pair<String, String>> =
        controller.javaClass.getDeclaredMethod("getMusicApps", String::class.java).apply { isAccessible = true }
            .invoke(controller, activePackage) as List<Pair<String, String>>
}
