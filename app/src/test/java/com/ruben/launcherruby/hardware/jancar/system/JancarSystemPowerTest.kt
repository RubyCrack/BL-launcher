package com.ruben.launcherruby.hardware.jancar.system

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarSystemPowerTest {
    private val client = JancarSystemClient
    private fun field(name: String) = client.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private lateinit var saved: Map<java.lang.reflect.Field, Any?>
    private lateinit var originalScope: CoroutineScope
    private var savedMemoryAppPackage: String? = null
    private val context = mockk<Context>(relaxed = true)
    private val component = ComponentName("test", "System")
    private val connection get() = field("connection").get(client) as ServiceConnection
    private val binderSession get() = field("binderSession").get(client) as BinderSession
    private val memoryAppPackage get() = field("_memoryAppPackage").get(client) as kotlinx.coroutines.flow.MutableStateFlow<String?>

    @Before fun saveState() {
        originalScope = field("scope").get(client) as CoroutineScope
        savedMemoryAppPackage = memoryAppPackage.value
        saved = listOf("bound", "appContext",
            "initialReadCompleted", "powerAwake").mapNotNull { runCatching { field(it) }.getOrNull() }.associateWith { it.get(client) }
        binderSession.invalidate()
        field("bound").set(client, false)
        field("appContext").set(client, null)
        field("initialReadCompleted").set(client, false)
        field("powerAwake").set(client, true)
        (field("reconnect").get(client) as ServiceReconnectController).setEnabled(true)
        (field("reconnect").get(client) as ServiceReconnectController).connected()
        memoryAppPackage.value = null
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
    }

    @After fun restoreState() {
        setScope(originalScope)
        (field("reconnect").get(client) as ServiceReconnectController).connected()
        binderSession.invalidate()
        saved.forEach { (field, value) -> field.set(client, value) }
        memoryAppPackage.value = savedMemoryAppPackage
        Dispatchers.resetMain()
    }

    @Test fun startReplacesADeadBoundProxyInsteadOfKeepingAnOrphan() = runTest {
        Dispatchers.setMain(testScheduler.let { kotlinx.coroutines.test.StandardTestDispatcher(it) })
        val service = mockk<IBinder>(relaxed = true)
        every { service.isBinderAlive } returns false
        assertNotNull(binderSession.attach(service) {})
        field("bound").set(client, true)
        field("appContext").set(client, context)

        client.start(context)

        verify(exactly = 1) { context.unbindService(connection) }
        verify(exactly = 1) { context.bindService(any(), connection, Context.BIND_AUTO_CREATE) }
        assertNull(binderSession.binder)
    }

    @Test fun failedDeathRegistrationNeverPublishesADeadService() = runTest {
        Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val service = mockk<IBinder>(relaxed = true)
        every { service.linkToDeath(any(), 0) } throws DeadObjectException()

        connection.onServiceConnected(component, service)

        assertNull(binderSession.binder)
        assertFalse(client.isStartupReady)
        verify(exactly = 0) { service.transact(any(), any(), any(), any()) }
    }

    @Test fun sleepWakeRebindsOnceAndRetiresTheOldDeathRecipient() = runTest {
        Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val old = mockk<IBinder>(relaxed = true)
        val current = mockk<IBinder>(relaxed = true)
        val deaths = mutableListOf<IBinder.DeathRecipient>()
        every { old.linkToDeath(capture(deaths), 0) } returns Unit
        client.start(context)
        connection.onServiceConnected(component, old)

        client.setPowerAwake(context, false)
        client.setPowerAwake(context, false)
        assertNull(binderSession.binder)
        assertFalse(client.isStartupReady)
        verify(exactly = 1) { old.unlinkToDeath(any(), 0) }
        verify(exactly = 1) { context.unbindService(connection) }
        connection.onServiceConnected(component, old)
        verify(exactly = 1) { old.linkToDeath(any(), 0) }

        client.setPowerAwake(context, true)
        client.setPowerAwake(context, true)
        connection.onServiceConnected(component, current)
        verify(exactly = 2) { context.bindService(any(), connection, Context.BIND_AUTO_CREATE) }
        verify(exactly = 1) { current.linkToDeath(any(), 0) }
        deaths.single().binderDied()
        assertSame(current, binderSession.binder)
    }

    @Test fun wakingBeforeDeferredStartupDoesNotBindTheSystemClient() {
        client.setPowerAwake(context, false)
        client.setPowerAwake(context, true)
        verify(exactly = 0) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
    }

    @Test fun lateConnectionDuringAccSleepIsIgnoredBeforeWakeCanBindAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        setScope(backgroundScope)
        val stale = mockk<IBinder>(relaxed = true)
        val current = mockk<IBinder>(relaxed = true)
        client.start(context)
        val sleepingConnection = connection

        client.setPowerAwake(context, false)
        sleepingConnection.onServiceConnected(component, stale)

        assertNull(binderSession.binder)
        assertFalse(client.isStartupReady)
        verify(exactly = 0) { stale.linkToDeath(any(), 0) }

        client.setPowerAwake(context, true)
        connection.onServiceConnected(component, current)
        runCurrent()

        assertSame(current, binderSession.binder)
        verify(exactly = 2) { context.bindService(any(), connection, Context.BIND_AUTO_CREATE) }
        verify(exactly = 1) { current.linkToDeath(any(), 0) }
    }

    @Test fun sleepingSystemRejectsLogcatBeforePreparingAFile() = runTest {
        client.setPowerAwake(context, false)
        val result = client.captureLogcat(0L,
            preparePath = { error("Unavailable service must not prepare a file") },
            onStarted = { fail("Rejected START cannot show a capture notice") }
        ) { fail("Rejected START cannot export") }
        assertEquals(OemCaptureResult.REJECTED, result)
    }

    @Test fun queuedStartRejectsANewConnectionEvenWhenTheBinderIsReused() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        setScope(backgroundScope)
        val service = LogcatBinder()
        client.start(context)
        connection.onServiceConnected(component, service)
        val capture = async(start = CoroutineStart.UNDISPATCHED) {
            client.captureLogcat(0L, { "/old.log" }, onStarted = { fail("Stale START") }) {
                fail("A rejected START cannot export")
            }
        }
        client.setPowerAwake(context, false)
        client.setPowerAwake(context, true)
        connection.onServiceConnected(component, service)
        runCurrent()
        assertEquals(OemCaptureResult.REJECTED, capture.await())
        assertEquals(0, service.starts)
        assertEquals(0, service.stops)
    }

    @Test fun queuedStartExpiresBeforeItCanReachBinder() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val queued = queueBinderCalls()
        val service = LogcatBinder()
        client.start(context)
        connection.onServiceConnected(component, service)
        val capture = async { client.captureLogcat(0L, { "/slow.log" }) {} }
        runCurrent()

        advanceTimeBy(5_001L)
        runCurrent()
        assertEquals(OemCaptureResult.REJECTED, capture.await())

        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(0, service.starts)
        assertEquals(0, service.stops)
    }

    @Test fun cancelledQueuedStartCannotReachBinder() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val queued = queueBinderCalls()
        val service = LogcatBinder()
        client.start(context)
        connection.onServiceConnected(component, service)
        val capture = launch { client.captureLogcat(0L, { "/cancelled.log" }) {} }
        runCurrent()

        capture.cancel()
        runCurrent()
        assertTrue(capture.isCompleted)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(0, service.starts)
        assertEquals(0, service.stops)
    }

    @Test fun issuedStartWithLateReplyRetainsAdmissionAndStopsAfterAcceptance() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val queued = queueBinderCalls()
        val replacement = LogcatBinder()
        val service = LogcatBinder {
            client.setPowerAwake(context, false)
            client.setPowerAwake(context, true)
            connection.onServiceConnected(component, replacement)
            advanceTimeBy(5_001L)
            runCurrent()
            val other = async { client.captureLogcat(0L, { "/other.log" }) {} }
            runCurrent()
            assertEquals(OemCaptureResult.BUSY, other.getCompleted())
        }
        client.start(context)
        connection.onServiceConnected(component, service)
        val capture = async { client.captureLogcat(0L, { "/slow.log" }) {} }
        runCurrent()

        while (queued.isNotEmpty()) queued.removeFirst().run()
        runCurrent()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(OemCaptureResult.START_TIMED_OUT, capture.await())
        assertEquals(1, service.starts)
        assertEquals(1, service.stops)
        assertEquals(0, replacement.starts)
        assertEquals(0, replacement.stops)
    }

    private fun kotlinx.coroutines.test.TestScope.queueBinderCalls(): ArrayDeque<Runnable> {
        val queued = ArrayDeque<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                queued.addLast(block)
            }
        }
        setScope(CoroutineScope(backgroundScope.coroutineContext + dispatcher))
        return queued
    }

    @Test fun cancelledLateStartStopsOnlyOnItsOriginalBinderAfterStr() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        setScope(backgroundScope)
        val replacement = LogcatBinder()
        lateinit var owner: Job
        val original = LogcatBinder {
            client.setPowerAwake(context, false)
            client.setPowerAwake(context, true)
            connection.onServiceConnected(component, replacement)
            owner.cancel()
        }
        client.start(context)
        connection.onServiceConnected(component, original)
        var exported: OemCaptureResult? = null
        owner = launch { client.captureLogcat(4_000L, { "/old.log" }) { exported = it } }
        runCurrent()
        assertTrue(owner.isCancelled)
        assertNull("Cancelled caller must not run a late export callback", exported)
        assertEquals(1, original.starts)
        assertEquals(1, original.stops)
        assertEquals(0, replacement.stops)
    }

    @Test fun delayedDeadObjectFromPreviousGenerationCannotDisconnectReusedBinder() {
        val service = mockk<IBinder>(relaxed = true)
        val stale = binderSession.attach(service) {}!!
        binderSession.invalidate()
        val current = binderSession.attach(service) {}!!

        client.javaClass.getDeclaredMethod("handleDeadBinder", IBinder::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(client, service, stale.generation)

        assertSame(service, binderSession.binder)
        assertTrue(binderSession.isCurrent(current))
    }

    private class LogcatBinder(private val onStart: () -> Unit = {}) : Binder() {
        var starts = 0
        var stops = 0
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.system.ISystem")
            reply!!.writeNoException()
            when (code) {
                7 -> { data.readString(); starts++; onStart() }
                8 -> stops++
                19 -> reply.writeString(null)
                else -> error("Unexpected ISystem transaction: $code")
            }
            return true
        }
    }

    private fun setScope(scope: CoroutineScope) {
        val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null) as sun.misc.Unsafe
        val field = field("scope")
        unsafe.putObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), scope)
    }
}
