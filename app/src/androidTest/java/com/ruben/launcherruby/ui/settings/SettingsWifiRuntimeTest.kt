package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Looper
import android.os.Handler
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28, maxSdkVersion = 28)
class SettingsWifiRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun hardwareAccessDuringBindingAndPowerRequestsStaysOffMain() {
        Fixture().use { f ->
            f.scenario.onActivity { f.controller.bind(f.binding) }
            assertTrue(f.scanned.await(3, TimeUnit.SECONDS))
            f.drain()
            assertFalse("Binding Wi-Fi must not perform IPC on Main", f.calls.any { it.second })
            f.scenario.onActivity { f.binding.btnWifiOff.performClick() }
            assertTrue(f.powerChanged.await(3, TimeUnit.SECONDS))
            f.drain()
            assertFalse("Power requests must not perform IPC on Main", f.calls.any { it.second })
        }
    }

    @Test fun anAlreadyQueuedBroadcastCannotReactivateAPausedSection() {
        Fixture().use { f ->
            f.scenario.onActivity { f.controller.bind(f.binding) }
            f.drain()
            f.scenario.onActivity { activity ->
                val receiver = f.field("wifiScanReceiver").get(f.controller) as BroadcastReceiver
                f.controller.pauseSection()
                f.calls.clear()
                receiver.onReceive(activity, Intent(WifiManager.WIFI_STATE_CHANGED_ACTION))
            }
            f.drain()
            assertTrue("An unregistered receiver must not schedule hardware work", f.calls.isEmpty())
        }
    }

    @Test fun aSlowReadCannotPublishOrStartAScanAfterPause() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            Fixture().use { f ->
                f.beforeStateRead = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                f.scenario.onActivity { f.controller.bind(f.binding) }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                f.scenario.onActivity { f.controller.pauseSection() }
                val before = f.buttonWrites.get()
                release.countDown()
                f.drain()
                assertEquals(before, f.buttonWrites.get())
                assertFalse(f.calls.any { it.first == "startScan" })
                f.scenario.onActivity { assertNull(f.binding.listaRedes.adapter) }
            }
        } finally { release.countDown() }
    }

    @Test fun aNativeReadFailureLeavesTheWorkerAvailableForRecovery() {
        Fixture().use { f ->
            f.connectionFailure = true
            f.scenario.onActivity { f.controller.bind(f.binding) }
            f.drain()
            f.scenario.onActivity {
                assertFalse(f.binding.btnWifiOn.isSelected)
                assertFalse(f.binding.btnWifiOff.isSelected)
            }
            f.connectionFailure = false
            f.scenario.onActivity { activity ->
                val receiver = f.field("wifiScanReceiver").get(f.controller) as BroadcastReceiver
                receiver.onReceive(activity, Intent(WifiManager.WIFI_STATE_CHANGED_ACTION))
            }
            f.drain()
            f.scenario.onActivity { assertTrue(f.binding.btnWifiOn.isSelected) }
            assertFalse(f.calls.any { it.second })
        }
    }

    @Test fun aRejectedPowerRequestKeepsTheObservedState() {
        Fixture().use { f ->
            f.powerAccepted = false
            f.scenario.onActivity { f.controller.bind(f.binding) }
            f.drain()
            f.scenario.onActivity { f.binding.btnWifiOff.performClick() }
            f.drain()
            f.scenario.onActivity {
                assertTrue(f.binding.btnWifiOn.isSelected)
                assertFalse(f.binding.btnWifiOff.isSelected)
            }
        }
    }

    private inner class Fixture : AutoCloseable {
        val scenario = ActivityScenario.launch(MapSettingsTestActivity::class.java)
        val calls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val scanned = CountDownLatch(1)
        val powerChanged = CountDownLatch(1)
        val buttonWrites = AtomicInteger()
        @Volatile var beforeStateRead: () -> Unit = {}
        @Volatile var connectionFailure = false
        @Volatile var powerAccepted = true
        @Volatile private var enabled = true
        lateinit var binding: TabConnectionsWifiBinding
        lateinit var controller: SettingsWifiController
        private val manager = instrumentation.targetContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        private val serviceField = WifiManager::class.java.getDeclaredField("mService").apply { isAccessible = true }
        private val original = serviceField.get(manager)
        private val service = Proxy.newProxyInstance(serviceField.type.classLoader, arrayOf(serviceField.type)) { _, method, args ->
            when (method.name) {
                "getWifiEnabledState" -> {
                    record(method.name); beforeStateRead()
                    if (enabled) WifiManager.WIFI_STATE_ENABLED else WifiManager.WIFI_STATE_DISABLED
                }
                "setWifiEnabled" -> {
                    record(method.name)
                    if (powerAccepted) enabled = args!!.last() as Boolean
                    powerChanged.countDown()
                    powerAccepted
                }
                "startScan" -> { record(method.name); scanned.countDown(); true }
                "getScanResults" -> { record(method.name); emptyList<ScanResult>() }
                "getConnectionInfo" -> {
                    record(method.name)
                    if (connectionFailure) throw SecurityException("Controlled OEM failure")
                    null
                }
                "asBinder" -> Binder()
                else -> method.invoke(original, *(args ?: emptyArray()))
            }
        }
        init {
            serviceField.set(manager, service)
            scenario.onActivity { activity ->
                binding = TabConnectionsWifiBinding.inflate(activity.layoutInflater)
                activity.setContentView(binding.root)
                controller = SettingsWifiController(activity) { view, selected ->
                    view?.isSelected = selected
                    buttonWrites.incrementAndGet()
                }
            }
        }
        private fun record(method: String) { calls += method to (Looper.myLooper() == Looper.getMainLooper()) }
        fun field(name: String) = controller.javaClass.getDeclaredField(name).apply { isAccessible = true }
        fun drain() {
            val completed = CountDownLatch(1)
            val handler = field("wifiHandler").get(controller) as Handler
            assertTrue(handler.post { completed.countDown() })
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
        }
        override fun close() {
            scenario.onActivity { controller.destroy() }
            // Drain the worker before restoring the process-wide platform adapter.
            val deadline = System.nanoTime() + 3_000_000_000L
            while (Thread.getAllStackTraces().keys.any { it.name == "wifi-th" && it.isAlive } && System.nanoTime() < deadline) {
                Thread.sleep(10L)
            }
            serviceField.set(manager, original)
            scenario.close()
        }
    }
}
