package com.ruben.launcherruby.hardware.obd

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.os.Looper
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("DEPRECATION")
class ObdGattOwnershipTest {
    @Test fun cancellationAfterOpenBeforeFirstCallbackDoesNotLoseGatt() = runTest {
        val delegate = StandardTestDispatcher(testScheduler)
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:88")
        lateinit var probe: Job
        val triggered = AtomicBoolean()
        val platform = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    block.run()
                    // Cancel after connectGatt returns, while the connection callback is pending.
                    if (shadowOf(device).bluetoothGatts.isNotEmpty() && triggered.compareAndSet(false, true)) {
                        probe.cancel()
                    }
                }
            }
        }
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device, platform = platform)
        try {
            probe = launch { ObdProbe.run(transport, ObdTrace(), {}, {}) }
            runCurrent()
            assertTrue(triggered.get())
            shadowOf(Looper.getMainLooper()).idleFor(1_000, TimeUnit.MILLISECONDS)
            probe.join()
            assertTrue("Opened GATT escaped both connect and finally close", shadowOf(shadowOf(device).bluetoothGatts.single()).isClosed)
        } finally {
            transport.close()
            shadowOf(device).bluetoothGatts.forEach { it.close() }
        }
    }

}
