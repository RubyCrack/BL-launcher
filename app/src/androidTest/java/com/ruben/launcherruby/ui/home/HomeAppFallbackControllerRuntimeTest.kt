package com.ruben.launcherruby.ui.home

import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.apps.AppRegistryCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class HomeAppFallbackControllerRuntimeTest {
    @Test fun pausingClosesTheSelectorAndAllowsANewRequestAfterResume() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var controller: HomeAppFallbackController
            lateinit var request: Job
            try {
                scenario.onActivity { activity ->
                    controller = HomeAppFallbackController(activity, activity.lifecycleScope, ProfilePrefsManager(activity))
                    controller.launchOrSelect("Seleccionar app", "", {})
                    request = selectionJob(controller)
                }
                runBlocking { withTimeout(5_000L) { request.join() } }
                lateinit var original: AlertDialog
                scenario.onActivity { original = requireNotNull(activeDialog(controller)) }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity {
                    assertFalse("A paused Home must release its selector", original.isShowing)
                    assertNull(activeDialog(controller))
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity {
                    controller.launchOrSelect("Seleccionar app", "", {})
                    request = selectionJob(controller)
                }
                runBlocking { withTimeout(5_000L) { request.join() } }
                scenario.onActivity { assertTrue(requireNotNull(activeDialog(controller)).isShowing) }
            } finally { scenario.onActivity { controller.dismissDialogs() } }
        }
    }

    @Test fun discoveryCompletingAfterPauseCannotOpenASelector(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = AppRegistryManager.loadApps(context)
        val registry = AppRegistryManager::class.java.getDeclaredField("registry")
            .apply { isAccessible = true }.get(null) as AppRegistryCache
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        registry.invalidate("test.selector.pause")
        val scan = async(Dispatchers.IO) {
            registry.load { started.complete(Unit); release.await(); original }
        }
        try {
            withTimeout(5_000L) { started.await() }
            ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
                lateinit var controller: HomeAppFallbackController
                lateinit var request: Job
                try {
                    scenario.onActivity { activity ->
                        controller = HomeAppFallbackController(activity, activity.lifecycleScope, ProfilePrefsManager(activity))
                        controller.launchOrSelect("Seleccionar app", "", {})
                        request = selectionJob(controller)
                    }
                    scenario.moveToState(Lifecycle.State.CREATED)
                    release.complete(Unit)
                    withTimeout(5_000L) { scan.await(); request.join() }
                    scenario.onActivity {
                        assertNull("Late discovery must not open a background window", activeDialog(controller))
                        assertTrue("Pause must cancel discovery", request.isCancelled)
                    }
                    scenario.moveToState(Lifecycle.State.RESUMED)
                    scenario.onActivity {
                        assertNull("Resuming must not reopen the cancelled selector", activeDialog(controller))
                    }
                } finally { scenario.onActivity { controller.dismissDialogs() } }
            }
        } finally {
            release.complete(Unit)
            scan.cancelAndJoin()
            registry.invalidate("test.selector.pause")
            registry.load { original }
        }
    }

    private fun selectionJob(controller: HomeAppFallbackController): Job =
        controller.javaClass.getDeclaredField("selectionJob").apply { isAccessible = true }.get(controller) as Job

    @Test fun anOpenSelectorIsReusedAndCanBeReopenedAfterDismiss() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var controller: HomeAppFallbackController
            lateinit var request: Job
            try {
                scenario.onActivity { activity ->
                    controller = HomeAppFallbackController(activity, activity.lifecycleScope, ProfilePrefsManager(activity))
                    controller.launchOrSelect("Seleccionar app", "", {})
                    request = activity.lifecycleScope.coroutineContext[Job]!!.children.single()
                }
                runBlocking { withTimeout(5_000L) { request.join() } }
                lateinit var original: AlertDialog
                scenario.onActivity {
                    original = requireNotNull(activeDialog(controller))
                    assertTrue(original.isShowing)
                    controller.launchOrSelect("Seleccionar app", "", {})
                    assertSame(original, activeDialog(controller))
                    controller.dismissDialogs()
                    assertFalse(original.isShowing)
                    controller.launchOrSelect("Seleccionar app", "", {})
                    request = it.lifecycleScope.coroutineContext[Job]!!.children.single()
                }
                runBlocking { withTimeout(5_000L) { request.join() } }
                scenario.onActivity {
                    val reopened = requireNotNull(activeDialog(controller))
                    assertTrue(reopened.isShowing)
                    assertNotSame(original, reopened)
                }
            } finally {
                scenario.onActivity { controller.dismissDialogs() }
            }
        }
    }

    @Test fun dismissCancelsPendingDiscoveryAndAllowsANewRequest() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dispatcher = QueuedDispatcher()
        val parent = SupervisorJob()
        val scope = CoroutineScope(parent + dispatcher)
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            var controller: HomeAppFallbackController? = null
            try {
                scenario.onActivity { activity ->
                    val selector = HomeAppFallbackController(activity, scope, ProfilePrefsManager(activity))
                    controller = selector
                    selector.launchOrSelect("Seleccionar app", "", {})
                    val previous = parent.children.single()
                    selector.launchOrSelect("Seleccionar app", "", {})
                    assertEquals("Repeated taps must share one pending request", 1, parent.children.count())
                    selector.dismissDialogs()
                    assertTrue("Dismiss must cancel pending discovery", previous.isCancelled)
                    selector.launchOrSelect("Seleccionar app", "", {})
                    assertEquals(1, parent.children.count { it.isActive })
                    selector.dismissDialogs()
                    assertFalse(parent.children.any { it.isActive })
                    dispatcher.drain()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertNull(activeDialog(requireNotNull(controller)))
                }
            } finally {
                scenario.onActivity { controller?.dismissDialogs() }
                scope.cancel()
                instrumentation.runOnMainSync { dispatcher.drain() }
            }
        }
    }

    private fun activeDialog(controller: HomeAppFallbackController): AlertDialog? =
        HomeAppFallbackController::class.java.getDeclaredField("activeDialog")
            .apply { isAccessible = true }.get(controller) as AlertDialog?

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }
}
