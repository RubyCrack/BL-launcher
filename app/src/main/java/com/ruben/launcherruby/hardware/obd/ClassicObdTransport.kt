package com.ruben.launcherruby.hardware.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@SuppressLint("MissingPermission")
internal class ClassicObdTransport(private val device: BluetoothDevice) : ObdTransport {
    private val closed = AtomicBoolean()
    @Volatile private var socket: BluetoothSocket? = null

    override suspend fun connect() = io {
        val opened = device.createRfcommSocketToServiceRecord(SPP)
        synchronized(this) {
            if (closed.get()) { opened.close(); throw IOException("Transport closed") }
            socket = opened
        }
        opened.connect()
    }

    override suspend fun write(bytes: ByteArray) = io {
        val stream = socket?.outputStream ?: throw IOException("No socket")
        stream.write(bytes)
        stream.flush()
    }

    override suspend fun read(): ByteArray = io {
        val bytes = ByteArray(256)
        val count = (socket?.inputStream ?: throw IOException("No socket")).read(bytes)
        if (count < 0) throw IOException("Bluetooth disconnected")
        bytes.copyOf(count)
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            // Closing the socket also interrupts Android's blocking connect/read on cancellation.
            continuation.invokeOnCancellation { close() }
            try { continuation.resume(block()) }
            catch (failure: Exception) { continuation.resumeWithException(failure) }
        }
    }

    override fun close() {
        closed.set(true)
        val previous = synchronized(this) { socket.also { socket = null } }
        runCatching { previous?.close() }
    }

    private companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    }
}
