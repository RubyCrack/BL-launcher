package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.BlackBirdApplication
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McuPowerLifecycleTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun accAndQuickBootShareOnePowerSessionWithoutRewritingRawTelemetry() = withMonitor {
        val transitions = mutableListOf<Boolean>()
        callback.set(JancarMcuEventMonitor, { awake: Boolean -> transitions += awake })
        receive("com.jancar.services.action.acc", 0)
        receive("com.jancar.services.action.acc", 0)
        receive("autochips.intent.action.QB_POWEROFF")
        assertEquals(listOf(false), transitions)
        assertEquals(1L, state.value.powerRevision)
        assertFalse(state.value.accActive)
        receive("autochips.intent.action.QB_POWERON")
        receive("com.jancar.services.action.acc", 1)
        assertEquals(listOf(false, true), transitions)
        assertEquals(1L, state.value.powerRevision)
        receive("autochips.intent.action.QB_POWEROFF")
        assertTrue(state.value.accActive)
        assertFalse(state.value.powerAwake)
        assertEquals(2L, state.value.powerRevision)
    }

    @Test fun quickBootOnlyWakeIsDeliveredAndDiagnosticCommandsDoNotChangePower() = withMonitor {
        val transitions = mutableListOf<Boolean>()
        callback.set(JancarMcuEventMonitor, { awake: Boolean -> transitions += awake })
        receive("autochips.intent.action.QB_POWEROFF")
        for (action in listOf("RESUME_APPS", "KILL_BGAPPS", "TEST_APPS", "SCREEN_OFF")) {
            receive("autochips.intent.action.$action")
            assertFalse(state.value.powerAwake)
        }
        receive("autochips.intent.action.QB_POWERON")
        assertEquals(listOf(false, true), transitions)
        assertTrue(state.value.powerAwake)
        assertTrue(state.value.accActive)
        assertEquals(1L, state.value.powerRevision)
    }

    @Test fun processWakeRearmsExhaustedOemClientsWithoutHomeAndPreservesFirstFrameGate() = withMonitor {
        val application = context.applicationContext as BlackBirdApplication
        val requested = field(application, "deferredClientsRequested")
        val wasRequested = requested.getBoolean(application)
        val owners = listOf(requireNotNull(field(JancarMediaSourceClient, "connectionController").get(JancarMediaSourceClient)),
            JancarRadioClient, JancarBluetoothClient, JancarSystemClient)
        assumeFalse("Requires absent OEM services", listOf("com.jancar.services", "com.jancar.btservice").any {
            try {
                context.packageManager.getApplicationInfo(it, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        })
        assumeFalse("Do not replace a live connection", owners.any { field(it, "bound").getBoolean(it) })
        val saved = owners.map { owner -> Triple(owner, field(owner, "reconnect"), field(owner, "reconnect").get(owner)) }
        val savedContexts = owners.map { owner -> field(owner, "appContext").let { Triple(owner, it, it.get(owner)) } }
        val pending = owners.map { ArrayDeque<Runnable>() }
        try {
            saved.forEachIndexed { index, (owner, reconnect, _) ->
                lateinit var controller: ServiceReconnectController
                controller = ServiceReconnectController(
                    schedule = { task, _ -> pending[index].add(task) }, cancel = {},
                    reconnect = { controller.schedule() }
                )
                reconnect.set(owner, controller)
            }
            // Earlier runtime tests can leave these clients initialized in the same process.
            savedContexts.forEach { (owner, appContext, _) -> appContext.set(owner, null) }
            requested.setBoolean(application, false)
            receive("autochips.intent.action.QB_POWEROFF")
            receive("autochips.intent.action.QB_POWERON")
            assertTrue(pending.all { it.isEmpty() })
            saved.forEachIndexed { index, (owner, reconnect, _) ->
                (reconnect.get(owner) as ServiceReconnectController).schedule()
                repeat(5) { pending[index].removeFirst().run() }
                assertTrue(pending[index].isEmpty())
            }
            application.retryDeferredClientsAfterOutage()
            assertTrue(pending.all { it.isEmpty() })
            receive("com.jancar.services.action.acc", 0)
            savedContexts.forEach { (owner, appContext, _) -> appContext.set(owner, application) }
            requested.setBoolean(application, true)
            application.retryDeferredClientsAfterOutage()
            assertTrue(pending.all { it.isEmpty() })
            receive("com.jancar.services.action.acc", 1)
            assertTrue(pending.all { it.size == 1 })
            receive("autochips.intent.action.QB_POWERON")
            assertTrue(pending.all { it.size == 1 })
        } finally {
            savedContexts.forEach { (owner, appContext, original) -> appContext.set(owner, original) }
            saved.forEach { (owner, reconnect, original) -> reconnect.set(owner, original) }
            requested.setBoolean(application, wasRequested)
        }
    }

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }

    private inner class MonitorFixture {
        @Suppress("UNCHECKED_CAST")
        val state = field(JancarMcuEventMonitor, "_state").get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        val callback = field(JancarMcuEventMonitor, "onPowerChanged")
        private val receiver = field(JancarMcuEventMonitor, "receiver").get(JancarMcuEventMonitor) as BroadcastReceiver
        fun receive(action: String, acc: Int? = null) {
            val intent = Intent(action)
            if (acc != null) intent.putExtra("acc", acc)
            receiver.onReceive(context, intent)
        }
    }

    private fun withMonitor(block: MonitorFixture.() -> Unit) {
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync {
            result = runCatching {
                val fixture = MonitorFixture()
                val previous = fixture.state.value
                val callback = fixture.callback.get(JancarMcuEventMonitor)
                try {
                    fixture.state.value = McuState()
                    fixture.block()
                } finally {
                    fixture.state.value = previous
                    fixture.callback.set(JancarMcuEventMonitor, callback)
                }
            }
        }
        checkNotNull(result).getOrThrow()
    }
}
