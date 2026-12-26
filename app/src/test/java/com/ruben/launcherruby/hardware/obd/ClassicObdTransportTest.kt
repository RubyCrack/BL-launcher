package com.ruben.launcherruby.hardware.obd

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class,
    shadows = [ClassicObdTransportTest.Device::class, ClassicObdTransportTest.Socket::class])
@Suppress("DEPRECATION")
@OptIn(ExperimentalCoroutinesApi::class)
class ClassicObdTransportTest {
    @Implements(BluetoothDevice::class)
    class Device : ShadowBluetoothDevice() {
        companion object {
            val attempts = CopyOnWriteArrayList<String>()
            @Volatile var secureSocket: BluetoothSocket? = null
            @Volatile var insecureSocket: BluetoothSocket? = null
            @Volatile var beforeCreate: () -> Unit = {}
        }

        @Implementation override fun createRfcommSocketToServiceRecord(uuid: UUID): BluetoothSocket {
            attempts += "secure"
            beforeCreate()
            return Shadow.newInstanceOf(BluetoothSocket::class.java).also { secureSocket = it }
        }

        @Implementation fun createInsecureRfcommSocketToServiceRecord(uuid: UUID): BluetoothSocket {
            attempts += "insecure"
            val secure = secureSocket
            val isSecureClosed = secure != null && Shadow.extract<Socket>(secure).isClosed
            assertTrue("Rejected socket must close before fallback", isSecureClosed)
            return Shadow.newInstanceOf(BluetoothSocket::class.java).also { insecureSocket = it }
        }
    }

    @Implements(BluetoothSocket::class)
    class Socket {
        @RealObject private lateinit var socket: BluetoothSocket
        @Volatile var closeCount = 0
            private set
        val isClosed get() = closeCount > 0

        companion object {
            @Volatile var entered = CountDownLatch(1)
            @Volatile var released = CountDownLatch(1)
            @Volatile var blockConnect = false
            @Volatile var blockWrite = false
            @Volatile var closed = false
            @Volatile var rejectSecure = false
            @Volatile var beforeClose: () -> Unit = {}
            @Volatile var written = ByteArrayOutputStream()
        }
        private fun blocked(): Nothing {
            entered.countDown()
            check(released.await(5, TimeUnit.SECONDS)) { "Socket was not closed on cancellation" }
            throw IOException("Socket closed")
        }
        @Implementation fun connect() {
            if (rejectSecure && socket === Device.secureSocket) throw IOException("Secure socket rejected")
            if (blockConnect) blocked()
        }
        @Implementation fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int = blocked()
        }
        @Implementation fun getOutputStream(): OutputStream = if (blockWrite) object : OutputStream() {
            override fun write(value: Int) = blocked()
        } else written
        @Implementation fun close() {
            beforeClose()
            closeCount++
            closed = true
            released.countDown()
        }
    }

    private fun reset(connect: Boolean) {
        Socket.entered = CountDownLatch(1)
        Socket.released = CountDownLatch(1)
        Socket.blockConnect = connect
        Socket.blockWrite = false
        Socket.closed = false
        Socket.rejectSecure = false
        Socket.beforeClose = {}
        Device.attempts.clear()
        Device.secureSocket = null
        Device.insecureSocket = null
        Device.beforeCreate = {}
        Socket.written = ByteArrayOutputStream()
    }

    private fun cancellation(connect: Boolean, write: Boolean = false) = runBlocking {
        reset(connect)
        Socket.blockWrite = write
        val failures = CopyOnWriteArrayList<Throwable>()
        val transport = newTransport()
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> failures += error })
        val job = owner.launch {
            transport.connect()
            if (write) transport.write("ATI\r".toByteArray()) else transport.read()
        }
        try {
            assertTrue("Blocking I/O started", Socket.entered.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) {
                job.cancelAndJoin()
                transport.awaitClosed()
            }
            assertTrue(Socket.closed)
            assertTrue(job.isCancelled)
            assertTrue("No leaked resume exception: $failures", failures.isEmpty())
        } finally {
            Socket.released.countDown()
            transport.close()
            transport.awaitClosed()
            owner.cancel()
            owner.coroutineContext[Job]?.children?.forEach { it.join() }
        }
    }
    @Test fun cancellationClosesBlockedConnectWithoutLeakingExceptions() { cancellation(true) }
    @Test fun cancellationClosesBlockedReadWithoutLeakingExceptions() { cancellation(false) }
    @Test fun cancellationClosesBlockedWriteWithoutLeakingExceptions() { cancellation(false, write = true) }

    @Test fun rejectedSecureSocketUsesOneInsecureFallback() = runBlocking {
        reset(false)
        Socket.rejectSecure = true
        val transport = newTransport()
        try {
            transport.connect()
            assertEquals(listOf("secure", "insecure"), Device.attempts)
            val secure = Device.secureSocket
            val insecure = Device.insecureSocket
            assertNotNull(secure)
            assertNotNull(insecure)
            assertTrue("Rejected secure socket must be closed", Shadow.extract<Socket>(secure!!).isClosed)
            assertFalse("Insecure socket must remain open", Shadow.extract<Socket>(insecure!!).isClosed)
            transport.write("ATI\r".toByteArray())
            assertArrayEquals("ATI\r".toByteArray(), Socket.written.toByteArray())
        } finally {
            transport.close()
            transport.awaitClosed()
        }
        val insecure = Device.insecureSocket
        assertNotNull(insecure)
        assertTrue("Insecure socket must be closed after transport close", Shadow.extract<Socket>(insecure!!).isClosed)
    }

    @Test fun blockedConnectClosesAtTenSeconds() = timeout(connect = true, deadlineMs = 10_000)
    @Test fun blockedReadClosesAtTenSeconds() = timeout(connect = false, deadlineMs = 10_000)

    private fun timeout(connect: Boolean, deadlineMs: Long) = runTest {
        reset(connect)
        val transport = newTransport()
        // Keep the setup socket on wall time. Only the blocked operation uses virtual time.
        if (!connect) withContext(Dispatchers.Default) { transport.connect() }
        val operation = async {
            if (connect) transport.connect() else transport.read()
        }
        try {
            runCurrent()
            assertTrue("Blocking I/O started", Socket.entered.await(5, TimeUnit.SECONDS))
            advanceTimeBy(deadlineMs - 1)
            runCurrent()
            assertFalse(Socket.closed)
            advanceTimeBy(1)
            runCurrent()
            assertTrue(runCatching { operation.await() }.exceptionOrNull() is TimeoutCancellationException)
            transport.awaitClosed()
            assertTrue("Socket must close at the deadline", Socket.closed)
            assertEquals(listOf("secure"), Device.attempts)
        } finally {
            transport.close()
            operation.cancelAndJoin()
            transport.awaitClosed()
        }
    }

    private fun newTransport(adapter: BluetoothAdapter = BluetoothAdapter.getDefaultAdapter()) =
        ClassicObdTransport(adapter.getRemoteDevice("00:11:22:33:44:55"), adapter)

    @Test fun closeWaitsForSocketCreationAndRetiresTheReturnedSocket() = runBlocking {
        reset(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Device.beforeCreate = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val transport = newTransport()
        val job = launch(Dispatchers.Default) { runCatching { transport.connect() } }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            transport.close()
            assertNull(withTimeoutOrNull(100) { transport.awaitClosed(); true })
            release.countDown()
            withTimeout(5_000) { transport.awaitClosed(); job.join() }
            assertTrue(Shadow.extract<Socket>(checkNotNull(Device.secureSocket)).isClosed)
        } finally {
            release.countDown()
            Socket.released.countDown()
            transport.close()
            transport.awaitClosed()
            job.join()
        }
    }

    @Test fun closeWaitsForRejectedSocketRetirement() = runBlocking {
        reset(false)
        Socket.rejectSecure = true
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Socket.beforeClose = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val transport = newTransport()
        val job = launch(Dispatchers.Default) { runCatching { transport.connect() } }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            transport.close()
            assertNull(withTimeoutOrNull(100) { transport.awaitClosed(); true })
            release.countDown()
            withTimeout(5_000) { transport.awaitClosed(); job.join() }
            assertTrue(Shadow.extract<Socket>(checkNotNull(Device.secureSocket)).isClosed)
            assertEquals(listOf("secure"), Device.attempts)
        } finally {
            release.countDown()
            Socket.released.countDown()
            transport.close()
            transport.awaitClosed()
            job.join()
        }
    }

    @Test fun failedSocketCreationReleasesCloseWaiter() = runBlocking {
        reset(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Device.beforeCreate = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            throw IOException("Creation failed")
        }
        val transport = newTransport()
        val job = launch(Dispatchers.Default) { runCatching { transport.connect() } }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            transport.close()
            assertNull(withTimeoutOrNull(100) { transport.awaitClosed(); true })
            release.countDown()
            withTimeout(5_000) { transport.awaitClosed(); job.join() }
            assertNull(Device.secureSocket)
        } finally {
            release.countDown()
            Socket.released.countDown()
            transport.close()
            transport.awaitClosed()
            job.join()
        }
    }

    @Test fun closeRequestReturnsWhileThePlatformCloseIsBlocked() = runBlocking {
        reset(false)
        val transport = newTransport()
        transport.connect()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Socket.beforeClose = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val request = async(Dispatchers.Default) { transport.close() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            withTimeout(1_000) { request.await() }
            assertFalse(Socket.closed)
        } finally {
            release.countDown()
            request.join()
            transport.awaitClosed()
        }
        assertTrue(Socket.closed)
    }

    @Test fun writesReachSocketAndCloseIsIdempotent() = runBlocking {
        reset(false)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        assertTrue(adapter.startDiscovery())
        val transport = newTransport(adapter)
        try {
            transport.connect()
            assertFalse(adapter.isDiscovering)
            transport.write("ATI\r".toByteArray())
            assertArrayEquals("ATI\r".toByteArray(), Socket.written.toByteArray())
        } finally {
            transport.close()
            transport.close()
            transport.awaitClosed()
        }
        assertEquals(1, Shadow.extract<Socket>(checkNotNull(Device.secureSocket)).closeCount)
    }

    @Test fun bluetoothOnWakesTheRetryWithoutWaitingForTheBackoff() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
        val retry = async { ObdDashboardTelemetry.awaitBluetoothEnabled(context, adapter, 60_000L) }
        runCurrent()
        assertFalse(retry.isCompleted)

        fun announceOn() {
            context.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED)
                .putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_ON))
            shadowOf(Looper.getMainLooper()).idle()
            runCurrent()
        }

        announceOn()
        assertFalse(retry.isCompleted)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        announceOn()
        assertTrue(retry.isCompleted)
        assertTrue(retry.await())
    }

    @Test fun losingBluetoothDuringAConnectionReportsBluetoothDisabledImmediately() = runBlocking {
        reset(false)
        val context = RuntimeEnvironment.getApplication()
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        Device.beforeCreate = {
            shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
            Socket.released.countDown()
        }
        val selected = "CLASSIC|00:11:22:33:44:55"
        val power = MutableStateFlow(com.ruben.launcherruby.utils.McuState())
        val fap = C4FapState(MutableStateFlow(selected), power, selectedAdapter = { selected })
        try {
            val failure = withTimeout(5_000) {
                ObdDashboardTelemetry.readings(context, selected, fap, power,
                    optionalReadFailures = mutableMapOf(), adapterProvider = { adapter }, logObd = {})
                    .first { it?.failure != null }
            }
            assertEquals(ObdLiveFailure.BLUETOOTH_DISABLED, failure?.failure)
        } finally {
            Device.beforeCreate = {}
        }
    }

    @Test fun ioPropagatesErrorsImmediatelyInsteadOfTimingOut() = runBlocking {
        reset(false)
        Device.beforeCreate = { throw AssertionError("worker boom") }
        val transport = newTransport()
        try {
            val thrown = try {
                withTimeout(2_000) { transport.connect() }
                null
            } catch (error: AssertionError) {
                error
            }
            assertEquals("worker boom", thrown?.message)
        } finally {
            Device.beforeCreate = {}
            transport.close()
            transport.awaitClosed()
        }
    }
}
