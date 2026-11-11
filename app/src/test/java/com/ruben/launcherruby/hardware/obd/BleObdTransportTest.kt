package com.ruben.launcherruby.hardware.obd

import android.bluetooth.BluetoothGattCharacteristic as Characteristic
import android.bluetooth.BluetoothGattService as Service
import java.util.UUID
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.os.Looper
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
@Suppress("DEPRECATION")
class BleObdTransportTest {
    @Test fun unexpectedDisconnectDiscardsBufferedInputAndClosesGatt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:77")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        try {
            val (gatt, rx) = openTransport(device, transport)
            val callback = shadowOf(gatt).gattCallback
            rx.value = "buffered>".toByteArray()
            callback.onCharacteristicChanged(gatt, rx)
            callback.onConnectionStateChange(gatt, 133, BluetoothProfile.STATE_DISCONNECTED)
            assertTrue(shadowOf(gatt).isClosed)
            val failure = runCatching { transport.read() }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertEquals("GATT disconnected status=133", failure?.message)
        } finally {
            transport.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun missingDisconnectCallbackClosesGattAtBoundedDeadline() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:87")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        try {
            val (gatt, _) = openTransport(device, transport)
            val shadow = shadowOf(gatt)
            val callback = shadow.gattCallback
            shadow.setGattCallback(null)
            transport.close()
            transport.close()
            val looper = shadowOf(Looper.getMainLooper())
            looper.idleFor(999, TimeUnit.MILLISECONDS)
            assertFalse(shadow.isClosed)
            looper.idleFor(1, TimeUnit.MILLISECONDS)
            assertTrue(shadow.isClosed)

            // API 28 may finish native registration after close ran with no client ID.
            shadow.setGattCallback(callback)
            shadow.notifyConnection(device.address)
            assertFalse("A late native connection must be disconnected", shadow.isConnected)
        } finally {
            transport.close()
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.openTransport(
        device: BluetoothDevice,
        transport: BleObdTransport
    ): Pair<BluetoothGatt, Characteristic> {
        val job = launch { transport.connect() }
        runCurrent()
        val gatt = shadowOf(device).bluetoothGatts.single()
        val shadow = shadowOf(gatt)
        val uart = service(Characteristic.PROPERTY_WRITE, Characteristic.PROPERTY_NOTIFY)
        val rx = uart.getCharacteristic(uuid("fff1"))
        rx.addDescriptor(BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE))
        shadow.addDiscoverableService(uart)
        shadow.allowCharacteristicNotification(rx)
        shadow.notifyConnection(device.address)
        runCurrent()
        assertTrue(job.isCompleted)
        return gatt to rx
    }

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

    @Test fun notificationDeliveryObservesSubscribedCharacteristicAndIgnoresMismatchedOrPostClose() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:AA")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        try {
            val (gatt, rx) = openTransport(device, transport)
            val shadow = shadowOf(gatt)
            val callback = shadow.gattCallback

            // 1. Delivery from matching subscribed characteristic is received
            rx.value = "ELM327\r>".toByteArray()
            callback.onCharacteristicChanged(gatt, rx)
            runCurrent()
            assertArrayEquals("ELM327\r>".toByteArray(), transport.read())

            // 2. Mismatched characteristic UUID is ignored
            val otherChar = Characteristic(uuid("ffff"), Characteristic.PROPERTY_NOTIFY, 0).apply {
                value = "unrelated".toByteArray()
            }
            callback.onCharacteristicChanged(gatt, otherChar)
            runCurrent()

            // 3. Close the transport; subsequent notifications are dropped cleanly without throwing
            transport.close()
            runCurrent()
            rx.value = "late_data".toByteArray()
            callback.onCharacteristicChanged(gatt, rx)
            runCurrent()
            val failure = runCatching { transport.read() }.exceptionOrNull()
            assertTrue(failure is IOException)
        } finally {
            transport.close()
            Dispatchers.resetMain()
        }
    }

    private fun uuid(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
    private fun cccd() = android.bluetooth.BluetoothGattDescriptor(uuid("2902"), android.bluetooth.BluetoothGattDescriptor.PERMISSION_WRITE)
    private fun service(txProperties: Int, rxProperties: Int, id: String = "fff0"): Service =
        Service(uuid(id), Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(uuid("fff2"), txProperties, 0))
            addCharacteristic(Characteristic(uuid("fff1"), rxProperties, 0).apply {
                addDescriptor(cccd())
            })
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

    @Test fun selectUartIdentifiesVgateAndNordicProfiles() {
        // 1. vGate iCar Pro BLE / V-LINK (18f0, TX 2af1, RX 2af0)
        val vgate = Service(uuid("18f0"), Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(uuid("2af1"), Characteristic.PROPERTY_WRITE, 0))
            addCharacteristic(Characteristic(uuid("2af0"), Characteristic.PROPERTY_NOTIFY, 0).apply {
                addDescriptor(cccd())
            })
        }
        val vgatePair = BleObdTransport.selectUart(listOf(vgate))
        assertNotNull(vgatePair)
        assertEquals(uuid("2af1"), vgatePair!!.first.uuid)
        assertEquals(uuid("2af0"), vgatePair.second.uuid)

        // 2. Nordic Semiconductor UART (6e400001, TX 6e400002, RX 6e400003)
        val nordicUuid = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val nordicTx = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val nordicRx = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val nordic = Service(nordicUuid, Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(nordicTx, Characteristic.PROPERTY_WRITE, 0))
            addCharacteristic(Characteristic(nordicRx, Characteristic.PROPERTY_NOTIFY, 0).apply {
                addDescriptor(cccd())
            })
        }
        val nordicPair = BleObdTransport.selectUart(listOf(nordic))
        assertNotNull(nordicPair)
        assertEquals(nordicTx, nordicPair!!.first.uuid)
        assertEquals(nordicRx, nordicPair.second.uuid)

        // 3. Viecar / vGate alternate (ff12, TX ff15, RX ff14)
        val viecar = Service(uuid("ff12"), Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(uuid("ff15"), Characteristic.PROPERTY_WRITE, 0))
            addCharacteristic(Characteristic(uuid("ff14"), Characteristic.PROPERTY_NOTIFY, 0).apply {
                addDescriptor(cccd())
            })
        }
        val viecarPair = BleObdTransport.selectUart(listOf(viecar))
        assertNotNull(viecarPair)
        assertEquals(uuid("ff15"), viecarPair!!.first.uuid)
        assertEquals(uuid("ff14"), viecarPair.second.uuid)
    }

    @Test fun candidateMissingCccdDescriptorIsRejected() {
        val withoutCccd = Service(uuid("18f0"), Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(uuid("2af1"), Characteristic.PROPERTY_WRITE, 0))
            addCharacteristic(Characteristic(uuid("2af0"), Characteristic.PROPERTY_NOTIFY, 0))
        }
        assertNull(BleObdTransport.selectUart(listOf(withoutCccd)))

        val withCccd = Service(uuid("ff12"), Service.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(Characteristic(uuid("ff15"), Characteristic.PROPERTY_WRITE, 0))
            addCharacteristic(Characteristic(uuid("ff14"), Characteristic.PROPERTY_NOTIFY, 0).apply {
                addDescriptor(cccd())
            })
        }
        val pair = BleObdTransport.selectUart(listOf(withoutCccd, withCccd))
        assertNotNull(pair)
        assertEquals(uuid("ff15"), pair!!.first.uuid)
        assertEquals(uuid("ff14"), pair.second.uuid)
    }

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
            shadow.notifyConnection(device.address)
            runCurrent()
            for ((command, response) in listOf(
                "ATZ" to "ATZ\rELM327 v2.3\r>",
                "ATE0" to "OK>",
                "ATL0" to "OK>",
                "ATH0" to "OK>",
                "ATSP0" to "OK>"
            )) {
                assertArrayEquals("$command\r".toByteArray(), shadow.latestWrittenBytes)
                rx.value = response.toByteArray()
                shadow.gattCallback.onCharacteristicChanged(gatt, rx)
                runCurrent()
            }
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

    @Test fun cancellationBeforeGattConnectionCallbackClosesTheHandle() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:66")
        val transport = BleObdTransport(RuntimeEnvironment.getApplication(), device)
        val job = launch { ObdProbe.run(transport, ObdTrace(), {}, {}) }
        try {
            runCurrent()
            val gatt = shadowOf(device).bluetoothGatts.single()
            job.cancel()
            runCurrent()
            assertFalse(job.isCompleted)
            shadowOf(Looper.getMainLooper()).idleFor(1_000, TimeUnit.MILLISECONDS)
            job.join()
            assertTrue(shadowOf(gatt).isClosed)
            shadowOf(device).simulateGattConnectionChange(0, BluetoothProfile.STATE_CONNECTED)
            assertTrue(job.isCancelled)
        } finally { job.cancel(); transport.close(); Dispatchers.resetMain() }
    }
}
