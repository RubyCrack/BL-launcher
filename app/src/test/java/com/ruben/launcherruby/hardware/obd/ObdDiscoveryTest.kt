package com.ruben.launcherruby.hardware.obd

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("DEPRECATION")
class ObdDiscoveryTest {
    @Test fun bleDiscoveryUsesAdvertisedIosNameAndStopsOnCancellation() = runTest {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val scanner = adapter.bluetoothLeScanner
        val discovery = ObdDiscovery(RuntimeEnvironment.getApplication())
        val found = mutableListOf<ObdDevice>()
        val job = launch { discovery.scan(ObdConnectionKind.BLE, found::add) }
        runCurrent()
        val callback = shadowOf(scanner).scanCallbacks.single()
        val device = adapter.getRemoteDevice("00:11:22:33:44:55")
        val name = "IOS-Vlink".toByteArray()
        val record = ReflectionHelpers.callStaticMethod<ScanRecord>(ScanRecord::class.java, "parseFromBytes",
            ClassParameter.from(ByteArray::class.java, byteArrayOf((name.size + 1).toByte(), 9) + name + byteArrayOf(0)))
        callback.onScanResult(0, ScanResult(device, record, -65, 0))
        runCurrent()
        assertEquals("IOS-Vlink", found.single().name)
        assertEquals(-65, found.single().rssi)
        job.cancel(); job.join()
        assertTrue(shadowOf(scanner).scanCallbacks.isEmpty())
        callback.onScanResult(0, ScanResult(device, record, -50, 1))
        runCurrent()
        assertEquals(1, found.size)
    }

    @Test fun classicIncludesPairedClassicButNotBleOnlyAndStopsDiscovery() = runTest {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val classic = adapter.getRemoteDevice("00:11:22:33:44:55")
        val ble = adapter.getRemoteDevice("00:11:22:33:44:66")
        shadowOf(classic).setType(BluetoothDevice.DEVICE_TYPE_CLASSIC)
        shadowOf(ble).setType(BluetoothDevice.DEVICE_TYPE_LE)
        shadowOf(adapter).setBondedDevices(setOf(classic, ble))
        val found = mutableListOf<ObdDevice>()
        val discovery = ObdDiscovery(RuntimeEnvironment.getApplication())
        val job = launch { discovery.scan(ObdConnectionKind.CLASSIC, found::add) }
        runCurrent()
        assertEquals(listOf(classic.address), found.map { it.address })
        assertTrue(adapter.isDiscovering)
        job.cancel(); job.join()
        assertFalse(adapter.isDiscovering)
    }
}
