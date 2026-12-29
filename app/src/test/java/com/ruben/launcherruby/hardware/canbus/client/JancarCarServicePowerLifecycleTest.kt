package com.ruben.launcherruby.hardware.canbus.client

import android.app.Application
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.ContinuationInterceptor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class JancarCarServicePowerLifecycleTest {
    private val client = JancarCarServiceClient

    @Test fun headlightAloneCountsButUnknownTemperatureCannotRenewIt() = runTest {
        Fixture(backgroundScope).use { f ->
            var onlyHeadlight = true
            val service = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    data.enforceInterface("com.jancar.services.car.ICar")
                    reply!!.writeNoException()
                    when {
                        code == 3 || code == 5 -> Unit
                        onlyHeadlight && code == 14 -> reply.writeInt(0)
                        !onlyHeadlight && code == 24 -> reply.writeInt(255)
                        else -> return false
                    }
                    return true
                }
            }
            f.connect(service)
            runCurrent()
            val first = client.state.value
            assertEquals(false, first.headLightOn)
            assertTrue(first.lastBodyAtMs > 0L)
            onlyHeadlight = false
            org.robolectric.shadows.ShadowSystemClock.advanceBy(1L, java.util.concurrent.TimeUnit.SECONDS)
            client.captureSnapshot()
            runCurrent()
            assertEquals(255, client.state.value.outsideTempRaw)
            assertEquals(first.lastBodyAtMs, client.state.value.lastBodyAtMs)
            assertTrue(client.state.value.lastSampleAtMs > first.lastSampleAtMs)
        }
    }

    @Test fun sleepCancelsPollAndDropsPushesThenWakeReusesHealthyCallback() = runTest {
        Fixture(backgroundScope).use { f ->
            val service = CarBinder()
            f.connect(service)
            runCurrent()
            val callback = service.callbacks.single()
            assertEquals(3, service.realtimeRegistrations)
            pushSpeed(callback, 120f)
            assertEquals(120, client.state.value.speed)
            client.setPowerAwake(f.context, false)
            assertEquals(0L, client.state.value.lastSpeedAtMs)
            assertEquals(Int.MIN_VALUE, client.state.value.speed)
            assertNull(field("pollJob").get(client))
            val reads = service.reads
            pushSpeed(callback, 130f)
            client.captureSnapshot()
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(reads, service.reads)
            assertFalse(client.state.value.connected)
            client.setPowerAwake(f.context, true)
            awaitWakeProbe()
            assertEquals(1, service.callbacks.size)
            assertEquals(3, service.realtimeRegistrations)
            pushSpeed(callback, 20f)
            assertEquals(20, client.state.value.speed)
        }
    }

    @Test fun wakeRebindsADeadBinderAndSleepRejectsLateConnection() = runTest {
        Fixture(backgroundScope).use { f ->
            val service = CarBinder()
            f.connect(service)
            runCurrent()
            client.setPowerAwake(f.context, false)
            service.alive = false
            client.setPowerAwake(f.context, true)
            awaitWakeProbe()
            verify(exactly = 1) { f.context.unbindService(any()) }
            verify(exactly = 2) { f.context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) }
            client.setPowerAwake(f.context, false)
            f.connect(CarBinder())
            runCurrent()
            assertNull(field("binder").get(client))
            assertFalse(client.state.value.connected)
        }
    }

    @Test fun deadObjectDuringSnapshotAbortsClearsBinderAndSchedulesReconnect() = runTest {
        Fixture(backgroundScope).use { f ->
            var readsOnDead = 0
            val service = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    data.enforceInterface("com.jancar.services.car.ICar")
                    if (code == 3 || code == 5) {
                        reply!!.writeNoException()
                        return true
                    }
                    readsOnDead++
                    if (readsOnDead > 22) throw android.os.DeadObjectException("car died")
                    reply!!.writeNoException()
                    when (code) {
                        1, 40, 53, 63, 66 -> reply.writeString("")
                        9, 26 -> { data.readInt(); reply.writeFloat(12f) }
                        else -> reply.writeInt(1)
                    }
                    return true
                }
            }
            f.connect(service)
            runCurrent()
            val sampleAt = client.state.value.lastSampleAtMs
            assertTrue(sampleAt > 0L)
            val beforeDeadReads = readsOnDead
            client.captureSnapshot()
            runCurrent()
            assertEquals(beforeDeadReads + 1, readsOnDead)
            assertNull(field("binder").get(client))
            assertFalse(client.state.value.connected)
            assertEquals("dead_object", client.state.value.lastEvent)
            assertEquals(0L, client.state.value.lastSampleAtMs)
        }
    }

    @Test fun replacementOnTheSameBinderRejectsAStaleWakeProbe() = runTest {
        Fixture(backgroundScope).use { f ->
            val service = CarBinder()
            f.connect(service)
            runCurrent()
            client.setPowerAwake(f.context, false)
            service.onPing = { f.connect(service); false }
            client.setPowerAwake(f.context, true)
            assertEquals(0, service.pings)
            awaitWakeProbe()
            assertEquals(1, service.pings)
            assertTrue(client.state.value.connected)
            verify(exactly = 0) { f.context.unbindService(any()) }
        }
    }

    @Test fun wakeCompletesOnlyRegistrationsMissingAtSuspend() = runTest {
        Fixture(backgroundScope).use { f ->
            val service = CarBinder()
            service.onRegister = { client.setPowerAwake(f.context, false) }
            f.connect(service)
            runCurrent()
            assertEquals(1, service.callbacks.size)
            assertEquals(0, service.realtimeRegistrations)
            service.onRegister = {}
            client.setPowerAwake(f.context, true)
            awaitWakeProbe()
            assertEquals("Successful generic registration must not be repeated", 1, service.callbacks.size)
            assertEquals(3, service.realtimeRegistrations)
        }
    }

    @Test fun suspendDuringFirstGetterPreventsFurtherSnapshotIpc() = runTest {
        Fixture(backgroundScope).use { f ->
            val service = CarBinder()
            service.onRead = { client.setPowerAwake(f.context, false) }
            f.connect(service)
            runCurrent()
        assertFalse("The synchronous call in flight may finish, later getters must stop", 1 < service.reads)
        }
    }

    @Test fun callbackRegistrationRetriesAfterTransientFailureAndCancelsOnSleep() = runTest {
        Fixture(backgroundScope).use { f ->
            var rejectRealtime = true
            val service = object : Binder() {
                var registerCalls = 0
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    data.enforceInterface("com.jancar.services.car.ICar")
                    if (code == 3 || code == 5) {
                        registerCalls++
                        if (code == 5 && rejectRealtime) return false
                        reply!!.writeNoException()
                        return true
                    }
                    reply!!.writeNoException()
                    reply.writeInt(0)
                    return true
                }
            }
            f.connect(service)
            runCurrent()
            val afterFirstAttempt = service.registerCalls
            assertTrue(afterFirstAttempt > 0)
            rejectRealtime = false
            advanceTimeBy(1_000L)
            runCurrent()
            assertTrue("Delayed retry must complete missing realtime callback registrations", service.registerCalls > afterFirstAttempt)
            assertTrue(field("callbacksRegistered").getBoolean(client))

            // When registration is incomplete and sleep happens, the retry job must be cancelled.
            field("callbacksRegistered").setBoolean(client, false)
            field("callbackRegistrationMask").setInt(client, 0)
            rejectRealtime = true
            client.setPowerAwake(f.context, false)
            client.setPowerAwake(f.context, true)
            awaitWakeProbe()
            val beforeSleep = service.registerCalls
            client.setPowerAwake(f.context, false)
            advanceTimeBy(2_000L)
            runCurrent()
            assertEquals(beforeSleep, service.registerCalls)
        }
    }

    private inner class Fixture(scope: CoroutineScope) : AutoCloseable {
        val context = mockk<Context>(relaxed = true)
        private val names = listOf("scope", "wakeDispatcher", "wakeProbe", "callbackRegistrationJob", "binder", "bound", "powerAwake", "powerRevision", "appContext", "pollJob",
            "deathRecipient", "carCallback", "callbacksRegistered", "callbackRegistrationMask", "metadataBinder", "metadataReadAtMs")
        private val saved = names.associateWith { field(it).get(client) }
        @Suppress("UNCHECKED_CAST") private val state = field("_state").get(client) as MutableStateFlow<JancarCarServiceClient.CarServiceState>
        private val originalState = state.value
        private val connection = field("connection").get(client) as ServiceConnection
        init {
            every { context.applicationContext } returns context
            every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
            setStatic("scope", scope)
            setStatic("wakeDispatcher", scope.coroutineContext[ContinuationInterceptor])
            field("binder").set(client, null)
            field("bound").set(client, false)
            field("powerAwake").set(client, true)
            field("pollJob").set(client, null)
            field("callbacksRegistered").setBoolean(client, false)
            field("callbackRegistrationMask").setInt(client, 0)
            client.start(context)
        }
        fun connect(service: IBinder) = connection.onServiceConnected(mockk(relaxed = true), service)
        override fun close() {
            (field("pollJob").get(client) as? Job)?.cancel()
            (field("reconnect").get(client) as com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController).connected()
            (field("wakeProbe").get(client) as? Job)?.cancel()
            (field("callbackRegistrationJob").get(client) as? Job)?.cancel()
            names.forEach {
                if (it == "scope" || it == "wakeDispatcher") setStatic(it, saved[it])
                else field(it).set(client, saved[it])
            }
            state.value = originalState
        }
    }

    private class CarBinder : Binder() {
        var alive = true
        override fun isBinderAlive() = alive
        var onPing: () -> Boolean = { alive }
        var pings = 0
        override fun pingBinder(): Boolean {
            pings++
            return onPing()
        }
        val callbacks = mutableListOf<IBinder>()
        var realtimeRegistrations = 0
        var reads = 0
        var onRegister: () -> Unit = {}
        var onRead: () -> Unit = {}
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.car.ICar")
            reply!!.writeNoException()
            when (code) {
                3 -> { callbacks += data.readStrongBinder()!!; onRegister() }
                5 -> { data.readInt(); data.readStrongBinder(); realtimeRegistrations++ }
                1, 40, 53, 63, 66 -> { reads++; reply.writeString("") }
                9, 26 -> { reads++; data.readInt(); reply.writeFloat(12f) }
                else -> { reads++; reply.writeInt(1) }
            }
            if (code != 3 && code != 5) onRead()
            return true
        }
    }

    private fun pushSpeed(callback: IBinder, speed: Float) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken("com.jancar.services.car.ICarCallback")
            data.writeInt(1)
            data.writeFloat(speed)
            assertTrue(callback.transact(13, data, reply, 0))
            reply.readException()
        } finally { data.recycle(); reply.recycle() }
    }
    private fun setStatic(name: String, value: Any?) {
        val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null) as sun.misc.Unsafe
        val staticField = field(name)
        unsafe.putObject(unsafe.staticFieldBase(staticField), unsafe.staticFieldOffset(staticField), value)
    }
    private fun kotlinx.coroutines.test.TestScope.awaitWakeProbe() {
        runCurrent()
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2)
        while ((field("wakeProbe").get(client) as? Job)?.isActive == true && System.nanoTime() < deadline) {
            Thread.sleep(5)
            runCurrent()
        }
        runCurrent()
    }
    private fun field(name: String) = client.javaClass.getDeclaredField(name).apply { isAccessible = true }
}
