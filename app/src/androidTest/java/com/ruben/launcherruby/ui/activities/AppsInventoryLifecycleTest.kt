package com.ruben.launcherruby.ui.activities

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.apps.AppRegistryCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.models.AppInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppsInventoryLifecycleTest {
    @Test fun aDiscoveryThatFinishesWhileStoppedWaitsUntilTheDrawerStartsAgain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        runBlocking {
            val original = AppRegistryManager.loadApps(context)
            val registry = AppRegistryManager::class.java.getDeclaredField("registry")
                .apply { isAccessible = true }.get(null) as AppRegistryCache
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val extra = AppInfo("New app", "test.inventory.extra", "test.inventory.extra.Main")
            registry.invalidate(extra.packageName)
            val scan = async(Dispatchers.IO) {
                registry.load {
                    started.complete(Unit)
                    release.await()
                    original + extra
                }
            }
            var scenario: ActivityScenario<AppsActivity>? = null
            try {
                withTimeout(5_000L) { started.await() }
                val launched = ActivityScenario.launch(AppsActivity::class.java)
                scenario = launched
                launched.moveToState(Lifecycle.State.CREATED)
                lateinit var adapter: RecyclerView.Adapter<*>
                launched.onActivity {
                    adapter = requireNotNull(it.findViewById<RecyclerView>(R.id.rvApps).adapter)
                    assertEquals(original.size, adapter.itemCount)
                }
                // Queued after the Activity's load: its completion has reached Main first.
                val barrier = async(start = CoroutineStart.UNDISPATCHED) {
                    registry.load { error("The completed scan must be reused") }
                }
                release.complete(Unit)
                withTimeout(5_000L) { scan.await(); barrier.await() }
                instrumentation.waitForIdleSync()
                launched.onActivity {
                    assertEquals("Stopped drawers must not render completed discovery", original.size, adapter.itemCount)
                }
                launched.moveToState(Lifecycle.State.RESUMED)
                val deadline = SystemClock.elapsedRealtime() + 5_000L
                var count = original.size
                while (count != original.size + 1 && SystemClock.elapsedRealtime() < deadline) {
                    launched.onActivity { count = adapter.itemCount }
                    if (count != original.size + 1) SystemClock.sleep(10L)
                }
                assertEquals("The latest inventory must render when the drawer returns", original.size + 1, count)
            } finally {
                release.complete(Unit)
                scan.cancelAndJoin()
                scenario?.close()
                registry.invalidate(extra.packageName)
                registry.load { original }
            }
        }
    }
}
