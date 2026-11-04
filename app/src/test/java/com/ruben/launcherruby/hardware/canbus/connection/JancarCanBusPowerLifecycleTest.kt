package com.ruben.launcherruby.hardware.canbus.connection

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28], application = android.app.Application::class)
class JancarCanBusPowerLifecycleTest {
    @Test fun sleepPausesCallbacksAndWakeReusesOneHealthyListener() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
        val service = mockk<IBinder>(relaxed = true)
        every { service.isBinderAlive } returns true
        every { service.pingBinder() } returns true
        var registrations = 0
        val controller = JancarCanBusConnectionController(backgroundScope, { it },
            { _, _ -> registrations++ }, { _, _ -> }, {})
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        controller.start(context)
        connection.onServiceConnected(mockk<ComponentName>(relaxed = true), service)
        runCurrent()
        val token = controller.activeConnection()!!.second
        assertEquals(1, registrations)
        controller.setPowerAwake(context, false)
        assertNull(controller.activeConnection())
        assertFalse(controller.runIfCurrent(token) { fail("Sleeping callback accepted") })
        controller.setPowerAwake(context, true)
        runCurrent()
        assertSame(service, controller.activeBinder())
        assertEquals(1, registrations)
    }

    @Test fun wakeDuringInitialSnapshotKeepsThePendingListenerRegistration() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
        val service = mockk<IBinder>(relaxed = true)
        every { service.isBinderAlive } returns true
        every { service.pingBinder() } returns true
        lateinit var controller: JancarCanBusConnectionController
        controller = JancarCanBusConnectionController(backgroundScope, { it }, { _, _ ->
            controller.setPowerAwake(context, false)
            controller.setPowerAwake(context, true)
        }, { _, _ -> }, {})
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        controller.start(context)
        connection.onServiceConnected(mockk<ComponentName>(relaxed = true), service)
        runCurrent()
        assertSame(service, controller.activeBinder())
        verify(exactly = 1) { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) }
        verify(exactly = 0) { context.unbindService(any()) }
    }

    @Test fun wakeBeforeSuspendedSetupFailsStillRetriesTheMissingListener() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
        val service = mockk<IBinder>(relaxed = true)
        every { service.isBinderAlive } returns true
        every { service.pingBinder() } returns true
        var setups = 0
        var listeners = 0
        lateinit var controller: JancarCanBusConnectionController
        controller = JancarCanBusConnectionController(backgroundScope, { it }, { _, _ ->
            if (setups++ == 0) {
                controller.setPowerAwake(context, false)
                controller.setPowerAwake(context, true)
                error("Registration preflight observed suspend")
            }
            listeners++
        }, { _, _ -> }, {})
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        val component = mockk<ComponentName>(relaxed = true)
        controller.start(context)
        connection.onServiceConnected(component, service)
        runCurrent()
        assertNull(controller.activeBinder())
        advanceTimeBy(1_000)
        runCurrent()
        verify(exactly = 2) { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) }
        connection.onServiceConnected(component, service)
        runCurrent()
        assertSame(service, controller.activeBinder())
        assertEquals(1, listeners)
    }

    @Test fun suspendDiscardsNativeClocksBeforeAQuickWakeCanReplayThem() {
        val client = com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
        val stateField = client.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val state = stateField.get(client) as kotlinx.coroutines.flow.MutableStateFlow<com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState>
        val original = state.value
        try {
            state.value = original.copy(connected = true, speed = 120, rpm = 3_000, lastDashboardAtMs = 10_000,
                lastSpeedAtMs = 10_000, lastRpmAtMs = 10_000, lastFuelSampleAtMs = 10_000)
            client.javaClass.getDeclaredMethod("publishConnection", Boolean::class.javaPrimitiveType, String::class.java)
                .apply { isAccessible = true }.invoke(client, false, "power_suspended")
            assertEquals(Int.MIN_VALUE, state.value.speed)
            assertEquals(0L, state.value.lastSpeedAtMs)
            assertEquals(0L, state.value.lastRpmAtMs)
            assertEquals(0L, state.value.lastDashboardAtMs)
            assertEquals(0L, state.value.lastFuelSampleAtMs)
        } finally { state.value = original }
    }

    @Test fun connectionArrivingAsleepCannotInstallOrRegisterAListener() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
        var registrations = 0
        val controller = JancarCanBusConnectionController(backgroundScope, { it },
            { _, _ -> registrations++ }, { _, _ -> }, {})
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        controller.start(context)
        controller.setPowerAwake(context, false)
        connection.onServiceConnected(mockk<ComponentName>(relaxed = true), mockk(relaxed = true))
        runCurrent()
        assertNull(controller.activeBinder())
        assertEquals(0, registrations)
    }
}
