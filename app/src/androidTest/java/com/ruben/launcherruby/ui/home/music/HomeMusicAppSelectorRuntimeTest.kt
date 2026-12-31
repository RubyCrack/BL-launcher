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

    @Test fun pausingReleasesTheMusicSelectorAndLetsItReopenAfterResume() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var controller: HomeMusicAppSelectorController
            lateinit var manager: MusicManager
            var request: Job? = null
            lateinit var anchor: View
            try {
                scenario.onActivity { activity ->
                    anchor = View(activity)
                    activity.setContentView(anchor)
                    val prefs = ProfilePrefsManager(activity)
                    manager = MusicManager(activity, prefs)
                    controller = HomeMusicAppSelectorController(activity, activity.lifecycleScope, manager, prefs)
                    controller.showSelector(anchor)
                    request = selectionJob(controller)
                    assertTrue(request != null || dialog(controller) != null)
                }
                request?.let { runBlocking { withTimeout(5_000L) { it.join() } } }
                lateinit var original: androidx.appcompat.app.AlertDialog
                scenario.onActivity { original = requireNotNull(dialog(controller)) }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity {
                    assertFalse("A paused Home must release its music selector", original.isShowing)
                    assertNull(dialog(controller))
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity {
                    controller.showSelector(anchor)
                    request = selectionJob(controller)
                    assertTrue(request != null || dialog(controller) != null)
                }
                request?.let { runBlocking { withTimeout(5_000L) { it.join() } } }
                scenario.onActivity { assertTrue(requireNotNull(dialog(controller)).isShowing) }
            } finally { scenario.onActivity { controller.dismiss(); manager.liberar() } }
        }
    }

    private fun selectionJob(controller: HomeMusicAppSelectorController): Job? =
        controller.javaClass.getDeclaredField("selectionJob").apply { isAccessible = true }.get(controller) as? Job

    private fun dialog(controller: HomeMusicAppSelectorController): androidx.appcompat.app.AlertDialog? =
        controller.javaClass.getDeclaredField("selectorDialog").apply { isAccessible = true }.get(controller) as androidx.appcompat.app.AlertDialog?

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
            lateinit var request: Job
            scenario.onActivity { activity ->
                owner = Owner()
                val prefs = ProfilePrefsManager(activity)
                manager = MusicManager(activity, prefs)
                val pending = ArrayDeque<Runnable>()
                controller = HomeMusicAppSelectorController(
                    activity,
                    owner.lifecycleScope,
                    manager,
                    prefs,
                    object : kotlinx.coroutines.CoroutineDispatcher() {
                        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                            pending += block
                        }
                    }
                )
                controller.showSelector(View(activity))
                request = owner.lifecycleScope.coroutineContext[Job]!!.children.single()
                controller.dismiss()
                while (pending.isNotEmpty()) pending.removeFirst().run()
            }
            try {
                assertTrue("Dismiss must cancel discovery, not only discard its result", request.isCancelled)
                runBlocking { withTimeout(5_000L) {
                    owner.lifecycleScope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
                } }
                instrumentation.runOnMainSync {
                    assertNull(controller.javaClass.getDeclaredField("selectorDialog").apply { isAccessible = true }.get(controller))
                }
            } finally { scenario.onActivity { controller.dismiss(); manager.liberar(); owner.registry.currentState = Lifecycle.State.DESTROYED } }
        }
    }

    @Test fun aNewRequestCancelsThePreviousDiscovery() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val owner = Owner()
                val prefs = ProfilePrefsManager(activity)
                val manager = MusicManager(activity, prefs)
                val pending = ArrayDeque<Runnable>()
                val controller = HomeMusicAppSelectorController(
                    activity,
                    owner.lifecycleScope,
                    manager,
                    prefs,
                    object : kotlinx.coroutines.CoroutineDispatcher() {
                        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                            pending += block
                        }
                    }
                )
                try {
                    controller.showSelector(View(activity))
                    val previous = owner.lifecycleScope.coroutineContext[Job]!!.children.single()
                    controller.showSelector(View(activity))
                    assertTrue("Repeated taps must cancel obsolete discovery", previous.isCancelled)
                    assertEquals(1, owner.lifecycleScope.coroutineContext[Job]!!.children.count { it.isActive })
                    controller.dismiss()
                    while (pending.isNotEmpty()) pending.removeFirst().run()
                } finally {
                    controller.dismiss()
                    manager.liberar()
                    owner.registry.currentState = Lifecycle.State.DESTROYED
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun discover(controller: HomeMusicAppSelectorController, activePackage: String?): List<Pair<String, String>> =
        controller.javaClass.getDeclaredMethod("getMusicApps", String::class.java).apply { isAccessible = true }
            .invoke(controller, activePackage) as List<Pair<String, String>>
}
