package com.ruben.launcherruby.hardware.jancar

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JancarCarServiceLifecycleTest {
    private val client = JancarCarServiceClient

    @Test fun retiredBinderAndGenerationCannotPublishCallbacks() {
        val binderField = field(client, "binder")
        val originalBinder = binderField.get(client)
        val state = state()
        val originalState = state.value
        val generation = field(field(client, "generation").get(client)!!, "generation")
            .get(field(client, "generation").get(client)) as AtomicLong
        val token = generation.get()
        val first = Binder()
        val second = Binder()
        try {
            binderField.set(client, first)
            val oldCallback = callback(first, token)
            pushSpeed(oldCallback, 55f)
            assertEquals(55, state.value.speed)
            binderField.set(client, null)
            state.value = CarServiceState(lastEvent = "service_disconnected")
            pushSpeed(oldCallback, 88f)
            assertFalse(state.value.connected)
            assertEquals(Int.MIN_VALUE, state.value.speed)

            binderField.set(client, second)
            pushSpeed(callback(second, token), 20f)
            val current = state.value
            pushSpeed(oldCallback, 99f)
            pushSpeed(callback(second, token - 1), 77f)
            assertEquals(current, state.value)
            assertEquals(20, state.value.speed)
        } finally {
            binderField.set(client, originalBinder)
            state.value = originalState
        }
    }

    @Test fun pollingSleepsWithoutConsumersAndResumesForObserversOrRecordingOrExplicitCapture() {
        stopRecording()
        val saved = listOf("binder", "metadataBinder", "metadataReadAtMs", "appContext", "_state", "state").associateWith { field(client, it).get(client) }
        val jobField = field(client, "pollJob")
        assertNull("This fixture requires an emulator without an OEM service", jobField.get(client))
        val state = MutableStateFlow(CarServiceState())
        val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val service = CarBinder()
        try {
            field(client, "appContext").set(client, null)
            field(client, "_state").set(client, state)
            field(client, "state").set(client, state.asStateFlow())
            val reconnect = field(client, "reconnect").get(client)!!
            reconnect.javaClass.getDeclaredMethod("cancelPending").invoke(reconnect)
            field(client, "binder").set(client, service)
            client.javaClass.getDeclaredMethod("startPolling").apply { isAccessible = true }.invoke(client)
            await { state.value.lastSampleAtMs > 0L && state.value.lastEvent == "sample" }
            val initial = service.reads.get()
            SystemClock.sleep(1_250L)
            assertEquals("subscribers=${state.subscriptionCount.value} logger=${com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger.isAcceptingEvents}", initial, service.reads.get())

            val observer = observerScope.launch { client.state.collect {} }
            await { service.reads.get() > initial }
            runBlocking { observer.cancelAndJoin() }
            SystemClock.sleep(1_250L)
            val idle = service.reads.get()
            SystemClock.sleep(1_250L)
            assertEquals(idle, service.reads.get())
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true))
            await { service.reads.get() > idle }
            SystemClock.sleep(250L)
            val recording = service.reads.get()
            await { service.reads.get() > recording }
            stopRecording()
            SystemClock.sleep(1_250L)
            val stopped = service.reads.get()
            client.captureSnapshot()
            await { service.reads.get() > stopped }
        } finally {
            stopRecording()
            observerScope.cancel()
            runBlocking { (jobField.get(client) as? Job)?.cancelAndJoin() }
            jobField.set(client, null)
            saved.forEach { (name, value) -> field(client, name).set(client, value) }
        }
    }

    @Test fun snapshotStopsAfterPowerSessionChangesDuringGetter() {
        val saved = listOf("binder", "powerAwake", "powerRevision", "carCallback", "metadataBinder", "metadataReadAtMs")
            .associateWith { field(client, it).get(client) }
        @Suppress("UNCHECKED_CAST")
        val pushedSignals = field(client, "pushedSignals").get(client) as MutableSet<Any>
        val savedPushed = pushedSignals.toSet()
        val stateFlow = state()
        val originalState = stateFlow.value
        val calls = AtomicInteger()
        val service = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                calls.incrementAndGet()
                field(client, "powerRevision").setLong(client, (saved["powerRevision"] as Long) + 2)
                reply!!.writeNoException()
                reply.writeFloat(12f)
                return true
            }
        }
        try {
            field(client, "powerAwake").setBoolean(client, true)
            field(client, "binder").set(client, service)
            field(client, "metadataBinder").set(client, null)
            val staleState = CarServiceState(lastEvent = "pre_snapshot")
            stateFlow.value = staleState
            client.javaClass.getDeclaredMethod("readSnapshot").apply { isAccessible = true }.invoke(client)
            assertEquals(1, calls.get())
            assertEquals(staleState, stateFlow.value)
            assertNull(field(client, "metadataBinder").get(client))

            // Also verify publishSnapshot rejects a SnapshotSession whose powerRevision, carCallback, or powerAwake changed.
            val sessionClass = Class.forName("com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient\$SnapshotSession")
            val sessionCtor = sessionClass.getDeclaredConstructor(IBinder::class.java, Long::class.javaPrimitiveType, IBinder::class.java)
                .apply { isAccessible = true }
            val publishMethod = client.javaClass.getDeclaredMethod(
                "publishSnapshot",
                CarServiceState::class.java,
                sessionClass,
                Boolean::class.javaPrimitiveType,
                Long::class.javaPrimitiveType
            ).apply { isAccessible = true }
            val staleSession = sessionCtor.newInstance(service, saved["powerRevision"] as Long, null)
            assertNull(publishMethod.invoke(client, CarServiceState(connected = true, speed = 42), staleSession, true, 1234L))

            val currentRev = field(client, "powerRevision").getLong(client)
            val wrongCallback = sessionCtor.newInstance(service, currentRev, Binder())
            assertNull(publishMethod.invoke(client, CarServiceState(connected = true, speed = 42), wrongCallback, true, 1234L))

            field(client, "powerAwake").setBoolean(client, false)
            val sleepingSession = sessionCtor.newInstance(service, currentRev, field(client, "carCallback").get(client) as IBinder?)
            assertNull(publishMethod.invoke(client, CarServiceState(connected = true, speed = 42), sleepingSession, true, 1234L))
            assertEquals(staleState, stateFlow.value)
            assertNull(field(client, "metadataBinder").get(client))
        } finally {
            pushedSignals.clear()
            pushedSignals.addAll(savedPushed)
            saved.forEach { (name, value) -> field(client, name).set(client, value) }
            stateFlow.value = originalState
        }
    }

    private fun stopRecording() {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val finished = CountDownLatch(1)
        CanBusDiagnosticLogger.stopSession(silent = true, onExport = { finished.countDown() })
        assertTrue("CAN fixture did not finish exporting", finished.await(10, TimeUnit.SECONDS))
    }

    private fun callback(binder: IBinder, token: Long): IBinder = client.javaClass
        .getDeclaredMethod("createCallback", IBinder::class.java, Long::class.javaPrimitiveType)
        .apply { isAccessible = true }.invoke(client, binder, token) as IBinder

    private fun pushSpeed(callback: IBinder, value: Float) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken("com.jancar.services.car.ICarCallback")
            data.writeInt(1)
            data.writeFloat(value)
            assertTrue(callback.transact(13, data, reply, 0))
            reply.readException()
        } finally { data.recycle(); reply.recycle() }
    }

    private class CarBinder : Binder() {
        val reads = AtomicInteger()
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.car.ICar")
            reads.incrementAndGet()
            reply!!.writeNoException()
            when (code) {
                1, 40, 53, 63, 66 -> reply.writeString("")
                9 -> { data.readInt(); reply.writeFloat(12f) }
                26 -> { data.readInt(); reply.writeFloat(12f) }
                else -> reply.writeInt(1)
            }
            return true
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun state() = field(client, "_state").get(client) as MutableStateFlow<CarServiceState>
    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20)
        assertTrue("Timed out waiting for ICar", condition())
    }
}
