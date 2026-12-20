package com.ruben.launcherruby.hardware.canbus.client

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class CanCallbackGenerationTest {
    @Test fun nativeRejectsDisconnectedAndSupersededListeners() = nativeFixture { client, controller ->
        val service = CallbackService("com.autoai.canbus.ICanBus", 1)
        installNative(client, controller, service)
        val old = service.callbacks.single()
        dashboard(old, 35)
        assertEquals(35, client.state.value.speed)
        connection(controller).onServiceDisconnected(component)
        val disconnected = client.state.value
        dashboard(old, 88)
        assertEquals(disconnected, client.state.value)
        installNative(client, controller, service)
        val current = service.callbacks.last()
        assertNotSame(old, current)
        dashboard(current, 42)
        val accepted = client.state.value
        assertEquals(42, accepted.speed)
        dashboard(old, 99)
        assertEquals(accepted, client.state.value)
    }

    @Test fun nativeRejectsGetterReplyThatReturnsAfterDisconnect() = nativeFixture { client, controller ->
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val service = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != 14) return false
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                reply!!.writeNoException()
                reply.writeInt(1)
                repeat(22) { reply.writeInt(1) }
                return true
            }
        }
        val token = installBinder(controller, service)
        val powerRevision = field(controller, "powerRevision") as Long
        val reader = thread {
            method(
                client,
                "readInitialState",
                IBinder::class.java,
                Long::class.javaPrimitiveType!!,
                Long::class.javaPrimitiveType!!
            ).invoke(client, service, token, powerRevision)
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            connection(controller).onServiceDisconnected(component)
            installBinder(controller, service)
            val replacement = client.state.value
            release.countDown()
            reader.join(3_000L)
            assertFalse(reader.isAlive)
            assertEquals(replacement, client.state.value)
        } finally { release.countDown(); reader.join(3_000L) }
    }

    @Test fun externRejectsDisconnectedAndSupersededCallbacks() {
        val client = JancarExternCanClient
        assumeTrue("Never replace an active or pending OEM binding", field(client, "externBinder") == null && field(client, "bound") == false)
        val contextField = client.javaClass.getDeclaredField("appContext").apply { isAccessible = true }
        val originalContext = contextField.get(client)
        cancelExternReconnect(client)
        contextField.set(client, null) // Simulated disconnects must not retry against the real OEM service.
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state") as MutableStateFlow<JancarExternCanClient.ExternCanState>
        val original = state.value
        val service = CallbackService("com.jancar.canbus.ICanbusService", 1)
        try {
            installExtern(client, service)
            val old = service.callbacks.single()
            reverse(old, true)
            assertEquals(true, client.state.value.reverseGear)
            connection(client).onServiceDisconnected(component)
            val disconnected = client.state.value
            reverse(old, false)
            assertEquals(disconnected, client.state.value)
            installExtern(client, service)
            val current = service.callbacks.last()
            assertNotSame(old, current)
            reverse(current, false)
            val accepted = client.state.value
            assertEquals(false, accepted.reverseGear)
            reverse(old, true)
            assertEquals(accepted, client.state.value)
        } finally {
            method(client, "invalidateBinder").invoke(client)
            cancelExternReconnect(client)
            state.value = original
            contextField.set(client, originalContext)
        }
    }

    private fun nativeFixture(block: (JancarCanBusClient, Any) -> Unit) {
        val client = JancarCanBusClient
        val controller = field(client, "connectionController")!!
        assumeTrue("Never replace an active or pending OEM binding", method(controller, "activeBinder").invoke(controller) == null &&
            field(controller, "bound") == false)
        val contextField = controller.javaClass.getDeclaredField("appContext").apply { isAccessible = true }
        val originalContext = contextField.get(controller)
        method(field(controller, "reconnect")!!, "cancelPending").invoke(field(controller, "reconnect"))
        contextField.set(controller, null) // Simulated disconnects must not retry against the real OEM service.
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state") as MutableStateFlow<JancarCanBusClient.NativeCanState>
        val original = state.value
        try { block(client, controller) } finally {
            method(controller, "invalidateBinder").invoke(controller)
            method(field(controller, "reconnect")!!, "cancelPending").invoke(field(controller, "reconnect"))
            state.value = original
            contextField.set(controller, originalContext)
        }
    }

    private fun installNative(client: Any, controller: Any, service: IBinder) {
        val token = installBinder(controller, service)
        method(client, "registerListener", IBinder::class.java, Long::class.javaPrimitiveType!!).invoke(client, service, token)
    }

    private fun installBinder(controller: Any, service: IBinder): Long {
        val generation = field(controller, "generation")!!
        val token = method(generation, "next").invoke(generation) as Long
        assertEquals(true, method(controller, "installBinder", IBinder::class.java, Long::class.javaPrimitiveType!!)
            .invoke(controller, service, token))
        return token
    }

    private fun installExtern(client: Any, service: IBinder) {
        val generation = field(client, "generation")!!
        val token = method(generation, "next").invoke(generation) as Long
        assertEquals(true, method(client, "installBinder", IBinder::class.java, Long::class.javaPrimitiveType!!)
            .invoke(client, service, token))
        method(client, "registerCallback", IBinder::class.java, Long::class.javaPrimitiveType!!).invoke(client, service, token)
    }

    private class CallbackService(val descriptor: String, val register: Int) : Binder() {
        val callbacks = mutableListOf<IBinder>()
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface(descriptor)
            assertEquals(register, code)
            callbacks += requireNotNull(data.readStrongBinder())
            reply!!.writeNoException()
            return true
        }
    }

    private fun dashboard(callback: IBinder, speed: Int) = send(callback, "com.autoai.canbus.ICanBusListener", 6) {
        writeInt(1)
        listOf(0, 9999, 620, 2000, speed, Int.MIN_VALUE, Int.MIN_VALUE).forEach(::writeInt)
        listOf(Float.NaN, Float.NaN, 0f, 4.8f, 90f, Float.NaN, Float.NaN, 57f).forEach(::writeFloat)
        repeat(3) { writeInt(Int.MIN_VALUE) }
    }

    private fun reverse(callback: IBinder, value: Boolean) = send(callback, "com.jancar.canbus.ICanbusCallback", 1) {
        writeInt(if (value) 1 else 0)
    }

    private fun send(callback: IBinder, descriptor: String, code: Int, body: Parcel.() -> Unit) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            data.body()
            assertTrue(callback.transact(code, data, reply, 0))
            reply.readException()
        } finally { data.recycle(); reply.recycle() }
    }

    private fun cancelExternReconnect(client: Any) {
        val reconnect = field(client, "reconnect")!!
        method(reconnect, "cancelPending").invoke(reconnect)
    }

    private fun connection(owner: Any) = field(owner, "connection") as ServiceConnection
    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
    private fun method(owner: Any, name: String, vararg types: Class<*>) =
        owner.javaClass.getDeclaredMethod(name, *types).apply { isAccessible = true }
    private val component = ComponentName("test", "CAN")
}
