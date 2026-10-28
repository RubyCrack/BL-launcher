package com.ruben.launcherruby.hardware.obd

import android.bluetooth.BluetoothGattCharacteristic as Characteristic
import android.bluetooth.BluetoothGattService as Service
import java.util.UUID
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class BleObdTransportTest {
    @Test fun explicitCloseReportsTransportIOException() = runTest {
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:99")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        transport.close()
        try {
            transport.read()
            fail("Closed transport must fail")
        } catch (expected: java.io.IOException) {
            assertEquals("Transport closed", expected.message)
        }
    }

    private fun uuid(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
    private fun service(txProperties: Int, rxProperties: Int, id: String = "fff0"): Service =
        Service(uuid(id), Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(uuid("fff2"), txProperties, 0))
            addCharacteristic(Characteristic(uuid("fff1"), rxProperties, 0))
        }

    @Test fun discoveredUartNeedsBothWritableTxAndSubscribableRx() {
        val valid = service(Characteristic.PROPERTY_WRITE, Characteristic.PROPERTY_NOTIFY)
        val pair = BleObdTransport.selectUart(listOf(valid))!!
        assertEquals(uuid("fff2"), pair.first.uuid)
        assertEquals(uuid("fff1"), pair.second.uuid)
        assertNotNull(BleObdTransport.selectUart(listOf(service(
            Characteristic.PROPERTY_WRITE_NO_RESPONSE, Characteristic.PROPERTY_INDICATE))))
        assertNull(BleObdTransport.selectUart(listOf(service(Characteristic.PROPERTY_READ, Characteristic.PROPERTY_NOTIFY))))
        assertNull(BleObdTransport.selectUart(listOf(service(Characteristic.PROPERTY_WRITE, Characteristic.PROPERTY_READ))))
        assertNull(BleObdTransport.selectUart(listOf(service(Characteristic.PROPERTY_WRITE, Characteristic.PROPERTY_NOTIFY, "180f"))))
        assertNull(BleObdTransport.selectUart(emptyList()))
    }

    @Suppress("DEPRECATION")
    @Test fun iosNamedDeviceUsesDiscoveredGattAndClosesAfterIdentification() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val device = adapter.getRemoteDevice("00:11:22:33:44:55")
        shadowOf(device).setName("IOS-Vlink")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        var identity: String? = null
        val job = launch { ObdProbe.run(transport, ObdTrace(), {}, { identity = it }) }
        try {
            runCurrent()
            val gatt = shadowOf(device).bluetoothGatts.single()
            val shadow = shadowOf(gatt)
            val uart = service(Characteristic.PROPERTY_WRITE, Characteristic.PROPERTY_NOTIFY)
            val rx = uart.getCharacteristic(uuid("fff1"))
            rx.addDescriptor(BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE))
            shadow.addDiscoverableService(uart)
            shadow.allowCharacteristicNotification(rx)
            shadowOf(device).simulateGattConnectionChange(0, BluetoothProfile.STATE_CONNECTED)
            runCurrent()
            assertArrayEquals("ATI\r".toByteArray(), shadow.latestWrittenBytes)
            rx.value = "ATI\rELM327 v2.3\r>".toByteArray()
            shadow.gattCallback.onCharacteristicChanged(gatt, rx)
            runCurrent()
            assertEquals("ELM327 v2.3", identity)
            job.join()
            assertTrue(job.isCompleted)
            assertTrue(shadow.isClosed)
            rx.value = "late\r>".toByteArray()
            shadow.gattCallback.onCharacteristicChanged(gatt, rx)
            assertFalse(job.isCancelled)
        } finally {
            job.cancel(); transport.close(); Dispatchers.resetMain()
        }
    }

    @Suppress("DEPRECATION")
    @Test fun cancellationBeforeGattConnectionCallbackClosesTheHandle() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:66")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        val job = launch { ObdProbe.run(transport, ObdTrace(), {}, {}) }
        try {
            runCurrent()
            val gatt = shadowOf(device).bluetoothGatts.single()
            job.cancel(); job.join()
            assertTrue(shadowOf(gatt).isClosed)
            shadowOf(device).simulateGattConnectionChange(0, BluetoothProfile.STATE_CONNECTED)
            assertTrue(job.isCancelled)
        } finally { job.cancel(); transport.close(); Dispatchers.resetMain() }
    }
}
