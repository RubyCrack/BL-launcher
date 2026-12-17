package com.ruben.launcherruby.hardware.canbus.client

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import com.ruben.launcherruby.hardware.canbus.connection.JancarCanBusConnectionController
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class JancarCanBusListenerRecoveryTest {
    @Test fun passiveRecoveryReusesOneListenerAndNewGenerationFencesTheOldOne() = runTest {
        val client = JancarCanBusClient
        val scopeField = field("scope")
        val controllerField = field("connectionController")
        val originalScope = scopeField.get(client)
        val originalController = controllerField.get(client)
        val originalListener = field("canListener").get(client)
        val originalGeneration = field("listenerGeneration").getLong(client)
        @Suppress("UNCHECKED_CAST")
        val callbackSequences = field("callbackSequences").get(client) as MutableMap<Int, Long>
        val originalSequences = callbackSequences.toMap()
        @Suppress("UNCHECKED_CAST")
        val state = field("_state").get(client) as MutableStateFlow<JancarCanBusClient.NativeCanState>
        val originalState = state.value
        val register = client.javaClass.getDeclaredMethod("registerListener", IBinder::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val controller = JancarCanBusConnectionController(backgroundScope, { it },
            { binder, generation -> register.invoke(client, binder, generation) }, { _, _ -> }, {})
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        val component = mockk<ComponentName>(relaxed = true)
        val service = CanBinder()
        try {
            field("canListener").set(client, null)
            field("listenerGeneration").setLong(client, Long.MIN_VALUE)
            replaceFinal(scopeField, backgroundScope)
            replaceFinal(controllerField, controller)
            controller.start(context)
            connection.onServiceConnected(component, service)
            runCurrent()
            val first = service.listeners.single()
            service.onCabinRead = { pushCabin(first, frontLeftDoor = 1) }
            service.onLightRead = { pushLight(first, 1) }
            repeat(2) { client.requestPassiveRecovery("regression", it + 1) }
            runCurrent()
            assertEquals("The cabin callback must win over the older pending cabin getter reply", 1, state.value.cabin.frontLeftDoor)
            assertEquals("The callback must win over the older pending getter reply", 1, state.value.leftTurn)
            assertEquals(3, service.listeners.size)
            service.listeners.forEach { assertSame("Recovery must reuse its listener Binder", first, it) }
            connection.onServiceDisconnected(component)
            connection.onServiceConnected(component, service)
            runCurrent()
            val current = service.listeners.last()
            assertNotSame(first, current)
            pushLight(current, 1)
            assertEquals(1, state.value.leftTurn)
            assertFalse(CanBusDiagnosticLogger.isAcceptingEvents)
            pushHvac(current, 21.5f)
            assertEquals(HvacSetpoint(celsius = 21.5f), state.value.driverHvacSetpoint)
            val accepted = state.value
            pushLight(first, 0)
            pushHvac(first, 19f)
            assertEquals("Retired listener must not update the current connection", accepted, state.value)
        } finally {
            backgroundScope.coroutineContext[Job]!!.children.forEach(Job::cancel)
            replaceFinal(scopeField, originalScope)
            replaceFinal(controllerField, originalController)
            field("canListener").set(client, originalListener)
            field("listenerGeneration").setLong(client, originalGeneration)
            callbackSequences.clear()
            callbackSequences.putAll(originalSequences)
            state.value = originalState
        }
    }

    private class CanBinder : Binder() {
        val listeners = mutableListOf<IBinder>()
        var onCabinRead: (() -> Unit)? = null
        var onLightRead: (() -> Unit)? = null
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.autoai.canbus.ICanBus")
            reply!!.writeNoException()
            when (code) {
                1 -> listeners += data.readStrongBinder()!!
                14 -> {
                    onCabinRead?.invoke()
                    reply.writeInt(1)
                    repeat(22) { reply.writeInt(0) }
                }
                17 -> {
                    onLightRead?.invoke()
                    reply.writeInt(1)
                    repeat(3) { reply.writeInt(0) }
                }
                else -> reply.writeInt(0)
            }
            return true
        }
    }

    private fun pushCabin(callback: IBinder, frontLeftDoor: Int) = push(callback, 2) { data ->
        data.writeInt(0) // bonnet
        data.writeInt(frontLeftDoor)
        repeat(20) { data.writeInt(0) }
    }

    private fun pushLight(callback: IBinder, left: Int) = push(callback, 5) { data ->
        listOf(left, 0, 0).forEach(data::writeInt)
    }

    private fun pushHvac(callback: IBinder, driverTemperature: Float) = push(callback, 1) { data ->
        repeat(24) { data.writeInt(0) }
        val temperatures = FloatArray(16)
        temperatures[0] = 32f
        temperatures[1] = 14f
        temperatures[10] = driverTemperature
        temperatures.forEach(data::writeFloat)
        repeat(10) { data.writeInt(0) }
    }

    private fun push(callback: IBinder, code: Int, write: (Parcel) -> Unit) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken("com.autoai.canbus.ICanBusListener")
            data.writeInt(1)
            write(data)
            assertTrue(callback.transact(code, data, reply, 0))
            reply.readException()
        } finally { data.recycle(); reply.recycle() }
    }
    private fun field(name: String) = JancarCanBusClient.javaClass.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("DEPRECATION")
    private fun replaceFinal(field: java.lang.reflect.Field, value: Any) {
        val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null) as sun.misc.Unsafe
        unsafe.putObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), value)
    }
}
