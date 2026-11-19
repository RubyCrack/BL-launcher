package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.hardware.obd.ObdProbe
import com.ruben.launcherruby.hardware.obd.ObdTrace
import com.ruben.launcherruby.hardware.obd.ObdTransport
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdPowerTest {
    @Test fun accOffCancelsAnActiveProbeAndRejectsNewOperationsUntilWake() = runTest {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get()
        val controller = SettingsObdController(activity, mockk(relaxed = true), mockk(relaxed = true), {}, {})
        val view = TabConnectionsObdBinding.inflate(LayoutInflater.from(RuntimeEnvironment.getApplication()))
        fun set(name: String, value: Any) = controller.javaClass.getDeclaredField(name).run {
            isAccessible = true; set(controller, value)
        }
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true; get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        }
        val original = power.value
        val start = controller.javaClass.getDeclaredMethod("startOperation", TabConnectionsObdBinding::class.java,
            Function1::class.java).apply { isAccessible = true }
        set("binding", view)
        set("scope", backgroundScope)
        var closed = false
        var started = 0
        val probe: suspend () -> Unit = {
            val transport = object : ObdTransport {
                override suspend fun connect() { started++ }
                override suspend fun write(bytes: ByteArray) = Unit
                override suspend fun read(): ByteArray = awaitCancellation()
                override fun close() { closed = true }
            }
            ObdProbe.run(transport, ObdTrace(), {}, {})
        }
        try {
            assertEquals(View.GONE, view.obdProgress.visibility)
            power.value = McuState()
            start.invoke(controller, view, probe)
            runCurrent()
            assertEquals(1, started)
            assertEquals(View.VISIBLE, view.obdProgress.visibility)
            view.obdStatus.text = "Connecting"
            power.value = McuState(powerAwake = false)
            runCurrent()
            assertEquals(View.GONE, view.obdProgress.visibility)
            assertTrue("ACC_OFF must close the active transport through probe finally", closed)
            assertEquals(RuntimeEnvironment.getApplication().getString(R.string.settings_obd_disconnected), view.obdStatus.text.toString())
            start.invoke(controller, view, probe)
            runCurrent()
            assertEquals(1, started)
            power.value = McuState(powerAwake = true)
            runCurrent()
            assertEquals("Wake must not reconnect automatically", 1, started)
            start.invoke(controller, view, probe)
            runCurrent()
            assertEquals(2, started)

            val release = CompletableDeferred<Unit>()
            val closing: suspend () -> Unit = {
                try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
            }
            val queued: suspend () -> Unit = { started++ }
            start.invoke(controller, view, closing)
            runCurrent()
            start.invoke(controller, view, queued)
            runCurrent()
            start.invoke(controller, view, queued)
            runCurrent()
            assertEquals("The third request must wait for the first cleanup", 2, started)
            power.value = McuState(powerAwake = false, powerRevision = 1L)
            power.value = McuState(powerAwake = true, powerRevision = 2L)
            release.complete(Unit)
            runCurrent()
            assertEquals("An operation queued before STR must not start after wake", 2, started)
            assertFalse(view.btnObdDisconnect.isEnabled)

            val closeStarted = CompletableDeferred<Unit>()
            val closeFinished = CompletableDeferred<Unit>()
            val failedProbe: suspend () -> Unit = {
                val transport = object : ObdTransport {
                    override suspend fun connect() = Unit
                    override suspend fun write(bytes: ByteArray) = Unit
                    override suspend fun read(): ByteArray = throw IOException("Device disconnected")
                    override fun close() { closeStarted.complete(Unit) }
                    override suspend fun awaitClosed() = closeFinished.await()
                }
                ObdProbe.run(transport, ObdTrace())
            }
            start.invoke(controller, view, failedProbe)
            try {
                runCurrent()
                assertTrue("The failed probe must already be closing", closeStarted.isCompleted)
                power.value = McuState(powerAwake = false, powerRevision = 3L)
                runCurrent()
                assertEquals(View.GONE, view.obdProgress.visibility)
            } finally {
                closeFinished.complete(Unit)
            }
            runCurrent()
            assertEquals(activity.getString(R.string.settings_obd_disconnected), view.obdStatus.text.toString())
            assertFalse(view.btnObdDisconnect.isEnabled)
        } finally {
            (controller.javaClass.getDeclaredField("operation").run { isAccessible = true; get(controller) } as? Job)?.cancel()
            power.value = original
        }
    }
}
