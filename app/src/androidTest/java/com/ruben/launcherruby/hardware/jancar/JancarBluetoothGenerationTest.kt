package com.ruben.launcherruby.hardware.jancar

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class JancarBluetoothGenerationTest {
    @Test fun wakeReusesHealthyListenerAndRejectsRetiredServicesEvenWithTheSameBinder() {
        val client = JancarBluetoothClient
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        fun field(name: String) = client.javaClass.getDeclaredField(name).apply { isAccessible = true }
        assumeTrue("Do not replace a real OEM connection", field("serviceBinder").get(client) == null)
        val saved = listOf("serviceBinder", "listenerReady", "bound", "appContext", "callback",
            "callbackGeneration", "deathRecipient", "powerAwake", "wakeReady", "powerRevision")
            .associate { name -> field(name) to field(name).get(client) }
        @Suppress("UNCHECKED_CAST")
        val snapshot = field("_snapshot").get(client) as MutableStateFlow<JancarBluetoothClient.BtSnapshot>
        val original = snapshot.value
        val reconnect = field("reconnect").get(client) as ServiceReconnectController
        val connection = field("connection").get(client) as ServiceConnection
        val callbacks = CopyOnWriteArrayList<IBinder>()
        val pendingCallback = AtomicReference<CountDownLatch?>()
        val component = ComponentName("test", "Bluetooth")
        val service = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                assertEquals(38, code)
                data.enforceInterface("com.jancar.btservice.bluetooth.IBluetooth")
                callbacks += requireNotNull(data.readStrongBinder())
                pendingCallback.get()?.countDown()
                reply?.writeNoException()
                return true
            }
        }
        fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
        fun register(action: () -> Unit): IBinder {
            val before = callbacks.size
            val latch = CountDownLatch(1)
            pendingCallback.set(latch)
            main(action)
            assertTrue("Timed out waiting for Bluetooth callback registration", latch.await(3, TimeUnit.SECONDS))
            pendingCallback.set(null)
            assertEquals(before + 1, callbacks.size)
            runBlocking { withTimeout(3_000) { (field("registrationJob").get(client) as Job).join() } }
            return callbacks.last()
        }
        fun connect(): IBinder = register {
            field("bound").setBoolean(client, true)
            connection.onServiceConnected(component, service)
        }
        fun send(callback: IBinder, code: Int, write: (Parcel) -> Unit) {
            val data = Parcel.obtain(); val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken("com.jancar.btservice.bluetooth.IBluetoothCallback")
                write(data)
                assertTrue(callback.transact(code, data, reply, 0)); reply.readException()
            } finally { data.recycle(); reply.recycle() }
        }
        fun emit(callback: IBinder, title: String) {
            send(callback, 4) { it.writeInt(4); it.writeInt(0) }
            send(callback, 5) { it.writeString(title); it.writeString("Artist"); it.writeString("Album"); it.writeLong(42_000L) }
            send(callback, 2) { it.writeInt(4); it.writeString("123"); it.writeString("Contact") }
        }
        try {
            main {
                field("appContext").set(client, context)
                field("powerAwake").setBoolean(client, true)
            }
            val beforeSleep = connect()
            emit(beforeSleep, "Before ACC OFF")
            main { client.setPowerAwake(context, false) }
            emit(beforeSleep, "Late during ACC OFF")
            assertFalse(snapshot.value.isCallActive)
            assertEquals("", snapshot.value.musicTitle)
            main { client.setPowerAwake(context, true) }
            runBlocking { withTimeout(3_000) { (field("wakeProbe").get(client) as Job).join() } }
            assertSame(service, field("serviceBinder").get(client))
            assertSame(beforeSleep, callbacks.single())
            assertTrue(client.isStartupReady)
            emit(beforeSleep, "Current after ACC ON")
            assertEquals("Current after ACC ON", snapshot.value.musicTitle)
            assertTrue(snapshot.value.isCallActive)

            // The service was lost while suspended. The replacement does not run the old wake probe.
            main {
                client.setPowerAwake(context, false)
                connection.onServiceDisconnected(component)
                field("appContext").set(client, null)
                client.setPowerAwake(context, true)
                field("appContext").set(client, context)
            }
            val replacement = connect()
            emit(beforeSleep, "Late after replacement")
            assertFalse(snapshot.value.isCallActive)
            assertTrue(client.isStartupReady)
            emit(replacement, "Replacement")
            assertEquals("Replacement", snapshot.value.musicTitle)
            assertTrue(snapshot.value.isCallActive)

            for (loss in 0..2) {
                val old = connect()
                emit(old, "Old")
                assertEquals(true, snapshot.value.a2dpConnected)
                main {
                    when (loss) {
                        0 -> connection.onServiceDisconnected(component)
                        1 -> connection.onBindingDied(component)
                        else -> connection.onNullBinding(component)
                    }
                }
                val cleared = snapshot.value
                assertNull(cleared.a2dpConnected)
                assertEquals("", cleared.musicTitle)
                assertEquals(-1, cleared.callStatus)
                emit(old, "Late")
                assertEquals(cleared, snapshot.value)
                val current = connect()
                assertNotSame(old, current)
                emit(current, "Current")
                val fresh = snapshot.value
                assertEquals("Current", fresh.musicTitle)
                assertEquals(4, fresh.callStatus)
                emit(old, "Late after reconnect")
                assertEquals(fresh, snapshot.value)
            }
        } finally {
            main {
                reconnect.connected()
                (field("registrationJob").get(client) as? Job)?.cancel()
                field("registrationJob").set(client, null)
                (field("wakeProbe").get(client) as? Job)?.cancel()
                field("wakeProbe").set(client, null)
                (field("deathRecipient").get(client) as? IBinder.DeathRecipient)
                    ?.let { service.unlinkToDeath(it, 0) }
                saved.forEach { (field, value) -> field.set(client, value) }
                snapshot.value = original
            }
        }
    }
}
