package com.ruben.launcherruby.hardware.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

@SuppressLint("MissingPermission")
internal class ClassicObdTransport(private val device: BluetoothDevice) : ObdTransport {
    private val closed = AtomicBoolean()
    @Volatile private var socket: BluetoothSocket? = null

    override suspend fun connect() {
        try {
            withTimeout(CONNECT_TIMEOUT_MS) {
                try {
                    connectSocket(insecure = false)
                } catch (failure: IOException) {
                    if (closed.get()) throw failure
                    closeSocket()
                    connectSocket(insecure = true)
                }
            }
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private suspend fun connectSocket(insecure: Boolean) = io {
        val opened = if (insecure) device.createInsecureRfcommSocketToServiceRecord(SPP)
            else device.createRfcommSocketToServiceRecord(SPP)
        synchronized(this) {
            if (closed.get()) { opened.close(); throw IOException("Transport closed") }
            socket = opened
        }
        opened.connect()
    }

    override suspend fun write(bytes: ByteArray) = withTimeout(TRANSFER_TIMEOUT_MS) {
        io {
            val stream = socket?.outputStream ?: throw IOException("No socket")
            stream.write(bytes)
            stream.flush()
        }
    }

    override suspend fun read(): ByteArray = withTimeout(READ_TIMEOUT_MS) {
        io {
            val bytes = ByteArray(256)
            val count = (socket?.inputStream ?: throw IOException("No socket")).read(bytes)
            if (count < 0) throw IOException("Bluetooth disconnected")
            bytes.copyOf(count)
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(DispatcherProvider.io) {
        suspendCancellableCoroutine { continuation ->
            // shortcut: relies on socket.close() to unblock Android I/O, revisit if OEM firmware does not unblock it.
            continuation.invokeOnCancellation { close() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try { continuation.resume(block()) }
            catch (failure: Exception) { continuation.resumeWithException(failure) }
        }
    }

    override fun close() {
        closed.set(true)
        closeSocket()
    }

    private fun closeSocket() {
        val previous = synchronized(this) { socket.also { socket = null } }
        runCatching { previous?.close() }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val TRANSFER_TIMEOUT_MS = 5_000L
        const val READ_TIMEOUT_MS = 10_000L
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    }
}
