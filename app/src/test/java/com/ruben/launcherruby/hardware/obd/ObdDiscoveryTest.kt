package com.ruben.launcherruby.hardware.obd

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Looper
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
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
        val discovery = ObdDiscovery(RuntimeEnvironment.getApplication(), StandardTestDispatcher(testScheduler))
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
        assertNull(ReflectionHelpers.getField<Any?>(callback, "delegate"))
        callback.onScanResult(0, ScanResult(device, record, -50, 1))
        runCurrent()
        assertEquals(1, found.size)
    }

    @Test fun bleBurstRetainsDistinctDevicesAndLatestKnownNameAndSignal() = runTest {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val scanner = adapter.bluetoothLeScanner
        val found = mutableListOf<ObdDevice>()
        val job = launch { ObdDiscovery(RuntimeEnvironment.getApplication(), StandardTestDispatcher(testScheduler)).scan(ObdConnectionKind.BLE, found::add) }
        runCurrent()
        val callback = shadowOf(scanner).scanCallbacks.single()
        val first = adapter.getRemoteDevice("00:11:22:33:44:01")
        val name = "IOS-Vlink".toByteArray()
        val record = ReflectionHelpers.callStaticMethod<ScanRecord>(ScanRecord::class.java, "parseFromBytes",
            ClassParameter.from(ByteArray::class.java, byteArrayOf((name.size + 1).toByte(), 9) + name + byteArrayOf(0)))
        callback.onScanResult(0, ScanResult(first, record, -80, 0))
        repeat(200) { callback.onScanResult(0, ScanResult(first, null, -50, it.toLong())) }
        val later = adapter.getRemoteDevice("00:11:22:33:44:02")
        callback.onScanResult(0, ScanResult(later, null, -60, 0))
        runCurrent()
        assertTrue(job.isActive)
        assertEquals(setOf(first.address, later.address), found.map { it.address }.toSet())
        assertEquals("IOS-Vlink", found.last { it.address == first.address }.name)
        assertEquals(-50, found.last { it.address == first.address }.rssi)
        job.cancel(); job.join()
        assertTrue(shadowOf(scanner).scanCallbacks.isEmpty())
    }

    @Test fun bleScanLimitsUniqueAddressesButStillUpdatesAdmittedDevices() = runTest {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val scanner = adapter.bluetoothLeScanner
        val found = mutableListOf<ObdDevice>()
        val job = launch { ObdDiscovery(RuntimeEnvironment.getApplication(), StandardTestDispatcher(testScheduler)).scan(ObdConnectionKind.BLE, found::add) }
        runCurrent()
        val callback = shadowOf(scanner).scanCallbacks.single()
        val devices = (1..41).map { adapter.getRemoteDevice("00:11:22:33:44:%02X".format(it)) }
        devices.forEach { callback.onScanResult(0, ScanResult(it, null, -80, 0)) }
        callback.onScanResult(0, ScanResult(devices.first(), null, -40, 1))
        runCurrent()
        assertEquals(40, found.map { it.address }.distinct().size)
        assertFalse(found.any { it.address == devices.last().address })
        assertEquals(-40, found.last { it.address == devices.first().address }.rssi)
        job.cancel(); job.join()
        assertTrue(shadowOf(scanner).scanCallbacks.isEmpty())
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
        val discovery = ObdDiscovery(RuntimeEnvironment.getApplication(), StandardTestDispatcher(testScheduler))
        val job = launch { discovery.scan(ObdConnectionKind.CLASSIC, found::add) }
        runCurrent()
        assertEquals(listOf(classic.address), found.map { it.address })
        assertTrue(adapter.isDiscovering)
        job.cancel(); job.join()
        assertFalse(adapter.isDiscovering)
    }

    @Test fun classicJoinsExistingDiscoveryAndIgnoresStaleFinishedEvent() = runTest {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        assertTrue(adapter.startDiscovery())
        val context = RuntimeEnvironment.getApplication()
        val found = mutableListOf<ObdDevice>()
        val job = launch { ObdDiscovery(context, StandardTestDispatcher(testScheduler)).scan(ObdConnectionKind.CLASSIC, found::add) }
        runCurrent()
        context.sendBroadcast(Intent(BluetoothAdapter.ACTION_DISCOVERY_FINISHED))
        shadowOf(Looper.getMainLooper()).idle()
        runCurrent()
        assertTrue("A stale completion must not end an active discovery", job.isActive)
        val device = adapter.getRemoteDevice("00:11:22:33:44:77")
        shadowOf(device).setType(BluetoothDevice.DEVICE_TYPE_CLASSIC)
        context.sendBroadcast(Intent(BluetoothDevice.ACTION_FOUND).putExtra(BluetoothDevice.EXTRA_DEVICE, device))
        shadowOf(Looper.getMainLooper()).idle()
        runCurrent()
        assertTrue(found.any { it.address == device.address })
        job.cancel(); job.join()
        assertTrue("Cancellation must not stop another owner's discovery", adapter.isDiscovering)
        adapter.cancelDiscovery()
    }

    @Test fun scanRunsBluetoothSetupOnInjectedIoDispatcher() = runTest {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val scanner = adapter.bluetoothLeScanner
        val delegate = StandardTestDispatcher(testScheduler)
        var ioDispatches = 0
        val countingIo = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatches++
                delegate.dispatch(context, block)
            }
        }
        val discovery = ObdDiscovery(RuntimeEnvironment.getApplication(), countingIo)
        val found = mutableListOf<ObdDevice>()
        val job = launch { discovery.scan(ObdConnectionKind.BLE, found::add) }
        runCurrent()
        assertTrue(ioDispatches > 0)
        assertEquals(1, shadowOf(scanner).scanCallbacks.size)
        job.cancel(); job.join()
    }
}
