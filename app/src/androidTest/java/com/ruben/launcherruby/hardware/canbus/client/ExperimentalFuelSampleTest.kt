package com.ruben.launcherruby.hardware.canbus.client

import android.os.Parcel
import com.ruben.launcherruby.hardware.canbus.state.ExperimentalConsumptionPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperimentalFuelSampleTest {
    @Test fun gettersDoNotRefreshFuelAndInvalidCallbacksReplaceEarlierSamples() {
        val client = JancarCanBusClient
        val field = client.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(client) as MutableStateFlow<JancarCanBusClient.NativeCanState>
        val original = flow.value
        val read = client.javaClass.getDeclaredMethod("readDashboard", Parcel::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        fun sample(fuel: Float, callback: Boolean) {
            val parcel = Parcel.obtain()
            try {
                for (value in listOf(1, 100, 750, 1500, 50, 0, 0)) parcel.writeInt(value)
                for (value in listOf(0f, 0f, 0f, fuel, 85f, 0f, 0f, 20f)) parcel.writeFloat(value)
                repeat(3) { parcel.writeInt(0) }
                parcel.setDataPosition(0)
                read.invoke(client, parcel, callback)
            } finally { parcel.recycle() }
        }
        try {
            flow.value = JancarCanBusClient.NativeCanState(fuelUnit = "L/100km")
            sample(5f, false)
            assertEquals(0L, flow.value.lastFuelSampleAtMs)
            assertTrue(flow.value.instantFuelSample.isNaN())
            sample(5f, true)
            val callbackTime = flow.value.lastFuelSampleAtMs
            assertTrue(callbackTime > 0L)
            assertEquals(5f, flow.value.instantFuelSample, 0f)
            assertEquals(5f, ExperimentalConsumptionPolicy.direct(flow.value.instantFuelSample,
                flow.value.fuelUnit, callbackTime, callbackTime)!!, 0f)
            sample(9f, false)
            assertEquals(callbackTime, flow.value.lastFuelSampleAtMs)
            assertEquals(5f, flow.value.instantFuelSample, 0f)
            sample(-0.1f, true)
            assertEquals(-0.1f, flow.value.instantFuelSample, 0f)
            assertNull(ExperimentalConsumptionPolicy.direct(flow.value.instantFuelSample,
                flow.value.fuelUnit, flow.value.lastFuelSampleAtMs, flow.value.lastFuelSampleAtMs))
            val connection = client.javaClass.getDeclaredMethod("publishConnection", Boolean::class.javaPrimitiveType, String::class.java).apply { isAccessible = true }
            connection.invoke(client, false, "test_disconnect")
            connection.invoke(client, true, "test_connect")
            sample(7f, false)
            assertEquals(0L, flow.value.lastFuelSampleAtMs)
            assertTrue(flow.value.instantFuelSample.isNaN())
        } finally { flow.value = original }
    }
}
