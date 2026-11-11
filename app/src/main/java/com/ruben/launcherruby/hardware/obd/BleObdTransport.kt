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
import android.os.Handler
import android.os.Looper
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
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
    private val events = Channel<String>(16)
    private val input = Channel<ByteArray>(64)
    private val handler = Handler(Looper.getMainLooper())
    private val closed = CompletableDeferred<Unit>()
    private val closeDeadline = Runnable { finishClose() }
    @Volatile private var failure: IOException? = null
    private var connectionStarted = false
    private var hasAcquiredGatt = false
    private var gatt: BluetoothGatt? = null
    private var output: BluetoothGattCharacteristic? = null
    @Volatile private var notifications: BluetoothGattCharacteristic? = null

    private fun checkOpen() { failure?.let { throw it } }

    private fun acknowledge(event: String, status: Int) {
        if (failure != null) return
        if (status != BluetoothGatt.GATT_SUCCESS || !events.trySend(event).isSuccess) {
            shutdown(IOException("GATT $event status=$status or event queue overflow"))
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) =
            connectionChanged(g, status, newState)
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = acknowledge("services", status)
        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            acknowledge("subscribed", status)
        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            acknowledge("written", status)
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val expected = synchronized(this@BleObdTransport) {
                if (failure != null) return
                notifications
            } ?: return
            if (characteristic.uuid != expected.uuid) return
            val bytes = characteristic.value?.copyOf() ?: return
            if (!input.trySend(bytes).isSuccess) shutdown(IOException("GATT input queue overflow"))
        }
    }

    @Synchronized private fun connectionChanged(g: BluetoothGatt, status: Int, state: Int) {
        val disconnected = state == BluetoothProfile.STATE_DISCONNECTED
        if (failure != null) {
            if (!hasAcquiredGatt) return
            // API 28 may register the native client after a close with no client ID.
            val detached = gatt == null
            when (state) {
                BluetoothProfile.STATE_DISCONNECTED -> {
                    gatt = g
                    finishClose()
                }
                BluetoothProfile.STATE_CONNECTED -> {
                    gatt = g
                    // A callback after the deadline gets one immediate teardown, without a new wait.
                    if (runCatching { g.disconnect() }.isFailure || detached) finishClose()
                }
            }
        } else if (disconnected) {
            shutdown(IOException("GATT disconnected status=$status"), disconnected = true)
        } else if (status != BluetoothGatt.GATT_SUCCESS) {
            shutdown(IOException("GATT connection status=$status"))
        } else if (state == BluetoothProfile.STATE_CONNECTED) {
            acknowledge("connected", status)
        }
    }

    override suspend fun connect() {
        synchronized(this) {
            checkOpen()
            if (connectionStarted) throw IOException("GATT connection already started")
            connectionStarted = true
        }
        try {
            connectAndSubscribe()
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    private suspend fun connectAndSubscribe() {
        val opened = withContext(DispatcherProvider.main) {
            checkOpen()
            val created = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("connectGatt returned null")
            // Own the handle before the cancellable return to the caller's dispatcher.
            synchronized(this) {
                hasAcquiredGatt = true
                gatt = created
                failure?.let {
                    runCatching { created.disconnect() }
                    finishClose()
                    throw it
                }
            }
            created
        }
        expect("connected")
        synchronized(this) {
            checkOpen()
            if (!opened.discoverServices()) throw IOException("GATT discovery rejected")
        }
        expect("services")
        opened.services.forEach { service ->
            diagnostic("GATT_SERVICE ${service.uuid}")
            service.characteristics.forEach { diagnostic("GATT_CHAR ${it.uuid} properties=${it.properties}") }
        }
        val (tx, rx) = selectUart(opened.services) ?: throw ObdUnsupportedGattException()
        synchronized(this) {
            checkOpen()
            val cccd = rx.getDescriptor(CCCD) ?: throw ObdUnsupportedGattException()
            if (!opened.setCharacteristicNotification(rx, true)) throw IOException("GATT notifications rejected")
            notifications = rx
            cccd.value = if (rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (!opened.writeDescriptor(cccd)) throw IOException("GATT CCCD write rejected")
        }
        expect("subscribed")
        synchronized(this) {
            checkOpen()
            output = tx
        }
    }

    override suspend fun write(bytes: ByteArray) {
        val tx = synchronized(this) {
            checkOpen()
            output ?: throw IOException("GATT UART unavailable")
        }
        // The default ATT MTU is 23: keep writes within its 20-byte payload on API 28.
        for (offset in bytes.indices step 20) {
            synchronized(this) {
                checkOpen()
                val opened = gatt ?: throw IOException("GATT closed")
                tx.writeType = if (tx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                } else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                tx.value = bytes.copyOfRange(offset, minOf(offset + 20, bytes.size))
                if (!opened.writeCharacteristic(tx)) throw IOException("GATT write rejected")
            }
            expect("written")
        }
    }

    override suspend fun read(): ByteArray {
        checkOpen()
        return input.receive().also { checkOpen() }
    }

    private suspend fun expect(event: String) {
        if (events.receive() != event) throw IOException("Unexpected GATT operation completion")
        checkOpen()
    }

    override fun close() {
        shutdown(IOException("Transport closed"))
    }

    override suspend fun awaitClosed() { closed.await() }

    @Synchronized private fun shutdown(error: IOException, disconnected: Boolean = false) {
        if (failure != null) {
            if (disconnected) finishClose()
            return
        }
        failure = error
        // Close with the transport error, then discard queued completions and fragments.
        events.close(error)
        input.close(error)
        events.cancel()
        input.cancel()
        val opened = gatt
        if (opened == null) {
            closed.complete(Unit)
            return
        }
        notifications?.let { runCatching { opened.setCharacteristicNotification(it, false) } }
        notifications = null
        output = null
        if (disconnected) finishClose() else disconnectForClose(opened)
    }

    private fun disconnectForClose(opened: BluetoothGatt) {
        // shortcut: wait at most 1 s of Main uptime for OEM disconnect, tune with real radio traces.
        val deadlineScheduled = handler.postDelayed(closeDeadline, 1_000)
        if (runCatching { opened.disconnect() }.isFailure || !deadlineScheduled) finishClose()
    }

    @Synchronized private fun finishClose() {
        val opened = gatt ?: return
        gatt = null
        handler.removeCallbacks(closeDeadline)
        runCatching { opened.close() }
        closed.complete(Unit)
    }

    internal data class BleUartProfile(val service: UUID, val tx: UUID, val rx: UUID)

    companion object {
        private fun uuid(value: String) = UUID.fromString("0000$value-0000-1000-8000-00805f9b34fb")
        private val CCCD = uuid("2902")

        internal val KNOWN_PROFILES = listOf(
            // 1. vGate iCar Pro BLE / V-LINK
            BleUartProfile(uuid("18f0"), uuid("2af1"), uuid("2af0")),
            // 2. Nordic Semiconductor UART (Veepeak, Carista, OBDLink CX)
            BleUartProfile(
                UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
                UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
                UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
            ),
            // 3. Viecar / vGate alternate
            BleUartProfile(uuid("ff12"), uuid("ff15"), uuid("ff14")),
            // 4. Microchip / Generic ELM327 BLE
            BleUartProfile(uuid("fff0"), uuid("fff2"), uuid("fff1")),
            // 5. TI CC254x / HM-10 UART (Tonwon, LELink, BAFX)
            BleUartProfile(uuid("ffe0"), uuid("ffe1"), uuid("ffe1"))
        )

        fun selectUart(services: List<BluetoothGattService>): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
            val writes = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            val updates = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE

            for (profile in KNOWN_PROFILES) {
                val service = services.firstOrNull { it.uuid == profile.service } ?: continue
                val tx = service.getCharacteristic(profile.tx) ?: continue
                val rx = service.getCharacteristic(profile.rx) ?: continue
                if (tx.properties and writes != 0 && rx.properties and updates != 0 && rx.getDescriptor(CCCD) != null) {
                    return tx to rx
                }
            }

            return null
        }
    }
}
