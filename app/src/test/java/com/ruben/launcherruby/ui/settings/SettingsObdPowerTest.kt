package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.view.LayoutInflater
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import sun.misc.Unsafe

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdPowerTest {
    @Test fun accOffCancelsAnActiveProbeAndRejectsNewOperationsUntilWake() = runTest {
        val controller = (Unsafe::class.java.getDeclaredField("theUnsafe").run {
            isAccessible = true; get(null)
        } as Unsafe).allocateInstance(SettingsObdController::class.java) as SettingsObdController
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
            started++
            try { awaitCancellation() } finally { closed = true }
        }
        try {
            power.value = McuState()
            start.invoke(controller, view, probe)
            runCurrent()
            assertEquals(1, started)
            power.value = McuState(powerAwake = false)
            runCurrent()
            assertTrue("ACC_OFF must close the active transport through probe finally", closed)
            start.invoke(controller, view, probe)
            runCurrent()
            assertEquals(1, started)
            power.value = McuState(powerAwake = true)
            start.invoke(controller, view, probe)
            runCurrent()
            assertEquals(2, started)
        } finally {
            (controller.javaClass.getDeclaredField("operation").run { isAccessible = true; get(controller) } as? Job)?.cancel()
            power.value = original
        }
    }
}
