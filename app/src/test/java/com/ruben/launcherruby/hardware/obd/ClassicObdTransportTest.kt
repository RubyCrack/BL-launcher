package com.ruben.launcherruby.hardware.obd

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, shadows = [ClassicObdTransportTest.Socket::class])
@Suppress("DEPRECATION")
class ClassicObdTransportTest {
    @Implements(BluetoothSocket::class)
    class Socket {
        companion object {
            var entered = CountDownLatch(1)
            var released = CountDownLatch(1)
            var blockConnect = false
            var blockWrite = false
            var closed = false
            var written = ByteArrayOutputStream()
        }
        private fun blocked(): Nothing {
            entered.countDown()
            check(released.await(5, TimeUnit.SECONDS)) { "Socket was not closed on cancellation" }
            throw IOException("Socket closed")
        }
        @Implementation fun connect() { if (blockConnect) blocked() }
        @Implementation fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int = blocked()
        }
        @Implementation fun getOutputStream(): OutputStream = if (blockWrite) object : OutputStream() {
            override fun write(value: Int) = blocked()
        } else written
        @Implementation fun close() { closed = true; released.countDown() }
    }

    private fun reset(connect: Boolean) {
        Socket.entered = CountDownLatch(1)
        Socket.released = CountDownLatch(1)
        Socket.blockConnect = connect
        Socket.blockWrite = false
        Socket.closed = false
        Socket.written = ByteArrayOutputStream()
    }

    private fun cancellation(connect: Boolean, write: Boolean = false) = runBlocking {
        reset(connect)
        Socket.blockWrite = write
        val failures = CopyOnWriteArrayList<Throwable>()
        val transport = ClassicObdTransport(BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55"))
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> failures += error })
        val job = owner.launch {
            transport.connect()
            if (write) transport.write("ATI\r".toByteArray()) else transport.read()
        }
        try {
            assertTrue("Blocking I/O started", Socket.entered.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) { job.cancelAndJoin() }
            assertTrue(Socket.closed)
            assertTrue(job.isCancelled)
            assertTrue("No leaked resume exception: $failures", failures.isEmpty())
        } finally {
            transport.close()
            owner.cancel()
        }
    }
    @Test fun cancellationClosesBlockedConnectWithoutLeakingExceptions() { cancellation(true) }
    @Test fun cancellationClosesBlockedReadWithoutLeakingExceptions() { cancellation(false) }
    @Test fun cancellationClosesBlockedWriteWithoutLeakingExceptions() { cancellation(false, write = true) }
    @Test fun writesReachSocketAndCloseIsIdempotent() = runBlocking {
        reset(false)
        val transport = ClassicObdTransport(BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55"))
        try {
            transport.connect()
            transport.write("ATI\r".toByteArray())
            assertArrayEquals("ATI\r".toByteArray(), Socket.written.toByteArray())
        } finally { transport.close(); transport.close() }
        assertTrue(Socket.closed)
    }
}
