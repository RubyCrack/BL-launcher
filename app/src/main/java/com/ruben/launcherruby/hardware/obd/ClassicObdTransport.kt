package com.ruben.launcherruby.hardware.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

@SuppressLint("MissingPermission")
internal class ClassicObdTransport(
    private val device: BluetoothDevice,
    private val adapter: BluetoothAdapter
) : ObdTransport {
    @Volatile private var closed = false
    private val closeFinished = CompletableDeferred<Unit>()
    @Volatile private var socket: BluetoothSocket? = null
    private var pendingSocketOperations = 0

    override suspend fun connect() {
        try {
            withTimeout(CONNECT_TIMEOUT_MS) {
                try {
                    connectSocket(insecure = false)
                } catch (failure: IOException) {
                    if (closed) throw failure
                    connectSocket(insecure = true)
                }
            }
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private suspend fun connectSocket(insecure: Boolean) = io {
        synchronized(this) {
            if (closed) throw IOException("Transport closed")
        }
        val created = if (insecure) device.createInsecureRfcommSocketToServiceRecord(SPP)
            else device.createRfcommSocketToServiceRecord(SPP)
        val acquired = synchronized(this) {
            if (closed) false else {
                socket = created
                true
            }
        }
        if (!acquired) {
            runCatching { created.close() }
            throw IOException("Transport closed")
        }
        try {
            // Connecting only needs BLUETOOTH_CONNECT even if discovery control is denied.
            try { adapter.cancelDiscovery() } catch (_: SecurityException) { }
            created.connect()
        } catch (failure: Throwable) {
            closeRejectedSocket()
            throw failure
        }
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

    private suspend fun <T> io(block: () -> T): T = suspendCancellableCoroutine { continuation ->
        // shortcut: relies on socket.close() to unblock Android I/O, revisit if OEM firmware does not unblock it.
        continuation.invokeOnCancellation { close() }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        val admitted = synchronized(this) {
            if (closed) false else {
                pendingSocketOperations++
                true
            }
        }
        if (!admitted) {
            continuation.resumeWithException(IOException("Transport closed"))
            return@suspendCancellableCoroutine
        }
        try {
            DispatcherProvider.io.dispatch(EmptyCoroutineContext) {
                try {
                    if (!continuation.isActive) return@dispatch
                    val value = block()
                    if (continuation.isActive) continuation.resume(value)
                } catch (failure: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                    else if (failure is Error) throw failure
                } finally {
                    finishSocketOperation()
                }
            }
        } catch (failure: Throwable) {
            finishSocketOperation()
            if (continuation.isActive) continuation.resumeWithException(failure)
            else if (failure is Error) throw failure
        }
    }

    override fun close() {
        val previous = synchronized(this) {
            if (closed) return
            closed = true
            socket.also {
                socket = null
                if (it != null) pendingSocketOperations++
                else if (pendingSocketOperations == 0) closeFinished.complete(Unit)
            }
        }
        if (previous == null) return

        // Cancellation can run on Main while the socket worker is blocked in I/O.
        try {
            DispatcherProvider.io.dispatch(EmptyCoroutineContext) {
                try {
                    runCatching { previous.close() }
                } finally {
                    finishSocketOperation()
                }
            }
        } catch (failure: Throwable) {
            try {
                runCatching { previous.close() }
            } finally {
                finishSocketOperation()
            }
            if (failure is Error) throw failure
        }
    }

    override suspend fun awaitClosed() {
        closeFinished.await()
    }

    private fun closeRejectedSocket() {
        val previous = synchronized(this) {
            socket.also {
                socket = null
                if (it != null) pendingSocketOperations++
            }
        } ?: return
        try { runCatching { previous.close() } }
        finally { finishSocketOperation() }
    }

    @Synchronized private fun finishSocketOperation() {
        pendingSocketOperations--
        if (closed && pendingSocketOperations == 0) closeFinished.complete(Unit)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val TRANSFER_TIMEOUT_MS = 5_000L
        const val READ_TIMEOUT_MS = 10_000L
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    }
}
