package com.ruben.launcherruby.hardware.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
internal class BleObdTransport(
    context: Context,
    private val device: BluetoothDevice,
    private val diagnostic: (String) -> Unit = {}
) : ObdTransport {
    private val context = context.applicationContext
    private val closed = AtomicBoolean()
    private val events = Channel<String>(16)
    private val input = Channel<ByteArray>(64)
    @Volatile private var gatt: BluetoothGatt? = null
    private var output: BluetoothGattCharacteristic? = null

    private fun fail(message: String) {
        val error = IOException(message)
        events.close(error)
        input.close(error)
    }

    private fun acknowledge(event: String, status: Int) {
        if (closed.get()) return
        if (status != BluetoothGatt.GATT_SUCCESS || !events.trySend(event).isSuccess) {
            fail("GATT $event status=$status or event queue overflow")
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (closed.get()) return
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                acknowledge("connected", status)
            } else if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail("GATT disconnected status=$status")
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = acknowledge("services", status)
        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            acknowledge("subscribed", status)
        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            acknowledge("written", status)
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (closed.get() || characteristic.uuid != RX) return
            val bytes = characteristic.value?.copyOf() ?: return
            if (!input.trySend(bytes).isSuccess) fail("GATT input queue overflow")
        }
    }

    override suspend fun connect() {
        val opened = withContext(DispatcherProvider.main) {
            val created = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("connectGatt returned null")
            // Own the handle before the cancellable return to the caller's dispatcher.
            synchronized(this) {
                if (closed.get()) { created.close(); throw IOException("Transport closed") }
                gatt = created
            }
            created
        }
        expect("connected")
        if (!opened.discoverServices()) throw IOException("GATT discovery rejected")
        expect("services")
        opened.services.forEach { service ->
            diagnostic("GATT_SERVICE ${service.uuid}")
            service.characteristics.forEach { diagnostic("GATT_CHAR ${it.uuid} properties=${it.properties}") }
        }
        val (tx, rx) = selectUart(opened.services) ?: throw ObdUnsupportedGattException()
        output = tx
        if (!opened.setCharacteristicNotification(rx, true)) throw IOException("GATT notifications rejected")
        val cccd = rx.getDescriptor(CCCD) ?: throw ObdUnsupportedGattException()
        cccd.value = if (rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        if (!opened.writeDescriptor(cccd)) throw IOException("GATT CCCD write rejected")
        expect("subscribed")
    }

    override suspend fun write(bytes: ByteArray) {
        val opened = gatt ?: throw IOException("GATT closed")
        val tx = output ?: throw IOException("GATT UART unavailable")
        // The default ATT MTU is 23: keep writes within its 20-byte payload on API 28.
        for (part in bytes.toList().chunked(20)) {
            tx.writeType = if (tx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            tx.value = part.toByteArray()
            if (!opened.writeCharacteristic(tx)) throw IOException("GATT write rejected")
            expect("written")
        }
    }

    override suspend fun read(): ByteArray = input.receive()

    private suspend fun expect(event: String) {
        if (events.receive() != event) throw IOException("Unexpected GATT operation completion")
    }

    override fun close() {
        closed.set(true)
        events.close(IOException("Transport closed"))
        input.close(IOException("Transport closed"))
        val previous = synchronized(this) { gatt.also { gatt = null } }
        try { runCatching { previous?.disconnect() } }
        finally { runCatching { previous?.close() } }
    }

    companion object {
        private fun uuid(value: String) = UUID.fromString("0000$value-0000-1000-8000-00805f9b34fb")
        private val SERVICE = uuid("fff0")
        private val TX = uuid("fff2")
        private val RX = uuid("fff1")
        private val CCCD = uuid("2902")

        fun selectUart(services: List<BluetoothGattService>): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
            val service = services.firstOrNull { it.uuid == SERVICE } ?: return null
            val tx = service.getCharacteristic(TX) ?: return null
            val rx = service.getCharacteristic(RX) ?: return null
            val writes = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            val updates = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
            if (tx.properties and writes == 0 || rx.properties and updates == 0) return null
            return tx to rx
        }
    }
}
