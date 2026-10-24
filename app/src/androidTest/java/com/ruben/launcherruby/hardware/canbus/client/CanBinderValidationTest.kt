package com.ruben.launcherruby.hardware.canbus.client

import android.os.Binder
import android.os.IBinder
import org.junit.Assume.assumeTrue
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.InvocationTargetException

@RunWith(AndroidJUnit4::class)
class CanBinderValidationTest {
    @Test fun truncatedDashboardsCannotPublishValuesOrRefreshDeliveryTimes() {
        val client = JancarCanBusClient
        val read = client.javaClass.getDeclaredMethod("readDashboard", Parcel::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state") as MutableStateFlow<JancarCanBusClient.NativeCanState>
        val original = state.value
        val baseline = original.copy(instantFuelSample = 4.8f, lastFuelSampleAtMs = 123L)
        try {
            state.value = baseline
            for (size in 0 until 72) {
                val data = dashboard()
                try {
                    data.setDataSize(size)
                    data.setDataPosition(0)
                    try {
                        read.invoke(client, data, true)
                        fail("Accepted truncated DashboardInfo: $size bytes")
                    } catch (error: InvocationTargetException) {
                        assertTrue(error.cause is IllegalArgumentException)
                    }
                    assertEquals("Changed state after $size bytes", baseline, state.value)
                } finally { data.recycle() }
            }
        } finally { state.value = original }
    }

    @Test fun callbacksDistinguishNullMalformedAndDecodedDashboard() {
        val client = JancarCanBusClient
        val (controller, token) = nativeSession(Binder())
        val listener = client.javaClass.getDeclaredMethod("createListener", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(client, token) as Binder
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state") as MutableStateFlow<JancarCanBusClient.NativeCanState>
        val original = state.value
        val before = client.callbackDiagnostics()
        try {
            for (kind in 0..2) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken("com.autoai.canbus.ICanBusListener")
                    data.writeInt(if (kind == 0) 0 else 1)
                    if (kind == 2) {
                        val body = dashboard()
                        try { data.appendFrom(body, 0, body.dataSize()) } finally { body.recycle() }
                    }
                    assertTrue(listener.transact(6, data, reply, 0))
                    reply.readException()
                } finally { data.recycle(); reply.recycle() }
            }
            val after = client.callbackDiagnostics()
            assertEquals(3, (after.counts["DASHBOARD"] ?: 0) - (before.counts["DASHBOARD"] ?: 0))
            val old = before.outcomes["DASHBOARD"] ?: JancarCanBusClient.CallbackOutcome(0, 0, 0)
            val next = requireNotNull(after.outcomes["DASHBOARD"])
            assertEquals(1, next.decoded - old.decoded)
            assertEquals(1, next.nulls - old.nulls)
            assertEquals(1, next.invalid - old.invalid)
        } finally {
            controller.javaClass.getDeclaredMethod("invalidateBinder").apply { isAccessible = true }.invoke(controller)
            state.value = original
        }
    }

    @Test fun rejectedListenerRegistrationIsReportedAsFailure() {
        val client = JancarCanBusClient
        val register = client.javaClass.getDeclaredMethod("registerListener", IBinder::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val rejected = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int) = false
        }
        val (controller, token) = nativeSession(rejected)
        try {
            register.invoke(client, rejected, token)
            fail("A rejected registration must fail service setup")
        } catch (error: InvocationTargetException) {
            assertTrue(error.cause is IllegalStateException)
        } finally {
            controller.javaClass.getDeclaredMethod("invalidateBinder").apply { isAccessible = true }.invoke(controller)
        }
    }

    @Test fun icarPreservesSignedSteeringAndRejectsNonfiniteOrUnrepresentableValues() {
        val client = JancarCarServiceClient
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state") as MutableStateFlow<JancarCarServiceClient.CarServiceState>
        val original = state.value
        val push = client.javaClass.getDeclaredMethod("pushRealTime", Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val read = client.javaClass.getDeclaredMethod("toSteeringInt", java.lang.Float::class.java)
            .apply { isAccessible = true }
        try {
            for (angle in listOf(-120f, -2f, -1f, 0f, 120f)) {
                push.invoke(client, 4, angle)
                assertEquals(angle.toInt(), state.value.steeringAngle)
                assertEquals(angle.toInt(), read.invoke(client, angle))
            }
            val valid = state.value
            for (angle in listOf(Float.NaN, Float.POSITIVE_INFINITY, Int.MIN_VALUE.toFloat())) {
                push.invoke(client, 4, angle)
                assertEquals(valid, state.value)
                assertEquals(Int.MIN_VALUE, read.invoke(client, angle))
            }
            push.invoke(client, 1, -20f)
            assertEquals(valid, state.value)
        } finally { state.value = original }
    }

    private fun nativeSession(binder: IBinder): Pair<Any, Long> {
        val controller = field(JancarCanBusClient, "connectionController")
        assumeTrue("Never replace an active or pending OEM binding", controller.javaClass.getDeclaredMethod("activeBinder").invoke(controller) == null &&
            controller.javaClass.getDeclaredField("gate").apply { isAccessible = true }.get(controller).let { gate ->
                gate.javaClass.getDeclaredField("bindingClaimed").apply { isAccessible = true }.get(gate) == false
            })
        val generation = field(controller, "generation")
        val token = generation.javaClass.getDeclaredMethod("next").invoke(generation) as Long
        assertEquals(true, controller.javaClass.getDeclaredMethod("installBinder", IBinder::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(controller, binder, token))
        return controller to token
    }

    private fun dashboard(): Parcel = Parcel.obtain().apply {
        listOf(0, 9999, 620, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE).forEach(::writeInt)
        listOf(Float.NaN, Float.NaN, 0f, 4.8f, Float.NaN, Float.NaN, Float.NaN, 57f).forEach(::writeFloat)
        repeat(3) { writeInt(Int.MIN_VALUE) }
        setDataPosition(0)
    }

    private fun field(owner: Any, name: String): Any = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)!!
}
