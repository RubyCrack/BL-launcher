package com.ruben.launcherruby.hardware.canbus.connection

import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28], application = android.app.Application::class)
class JancarCanBusConnectionControllerTest {

    @Test fun startsWithoutAnActiveBinder() {
        val controller = JancarCanBusConnectionController(
            scope = CoroutineScope(Dispatchers.Unconfined),
            resolveCanBusBinder = { null },
            onBinderReady = { _, _ -> },
            onConnectionChanged = { _, _ -> },
            onDiagnostic = {}
        )

        assertNull(controller.activeBinder())
    }

    @Test fun failedBindingsUseBoundedExponentialBackoff() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every {
            context.bindService(any(), any<ServiceConnection>(), any<Int>())
        } returns false

        val controller = JancarCanBusConnectionController(
            scope = backgroundScope,
            resolveCanBusBinder = { null },
            onBinderReady = { _, _ -> },
            onConnectionChanged = { _, _ -> },
            onDiagnostic = {}
        )

        controller.start(context)
        verify(exactly = 1) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }

        for ((delayMs, expectedCalls) in listOf(1_000L to 2, 2_000L to 3, 4_000L to 4, 8_000L to 5, 16_000L to 6)) {
            advanceTimeBy(delayMs)
            runCurrent()
            verify(exactly = expectedCalls) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
        }

        every { context.bindService(any(), any<ServiceConnection>(), any<Int>()) } returns true
        advanceTimeBy(31_999L)
        runCurrent()
        verify(exactly = 6) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
        advanceTimeBy(1L)
        runCurrent()
        verify(exactly = 7) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
    }

    @Test fun duplicateStartRegistersReceiverAndBindsOnceWhenAccepted() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every {
            context.bindService(any(), any<ServiceConnection>(), any<Int>())
        } returns true

        val diagnostics = mutableListOf<String>()
        val controller = JancarCanBusConnectionController(
            scope = backgroundScope,
            resolveCanBusBinder = { null },
            onBinderReady = { _, _ -> },
            onConnectionChanged = { _, _ -> },
            onDiagnostic = diagnostics::add
        )

        controller.start(context)
        controller.start(context)

        verify(exactly = 1) { context.registerReceiver(any(), any(), isNull(), isNull(), any()) }
        verify(exactly = 1) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
        org.junit.Assert.assertEquals(1, diagnostics.count { it == "SERVICE_START_RECEIVER_REGISTERED" })
    }

    @Test fun onDeadBinderInvalidatesCurrentBinderAndSchedulesReconnect() = runTest {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val connections = mutableListOf<ServiceConnection>()
        every {
            context.bindService(any(), capture(connections), any<Int>())
        } returns true

        val resolvedBinder = Binder()
        val ready = mutableListOf<Pair<IBinder, Long>>()
        val connectionStates = mutableListOf<Pair<Boolean, String>>()
        val controller = JancarCanBusConnectionController(
            scope = backgroundScope,
            resolveCanBusBinder = { resolvedBinder },
            onBinderReady = { binder, generation -> ready += binder to generation },
            onConnectionChanged = { connected, reason -> connectionStates += connected to reason },
            onDiagnostic = {}
        )

        controller.start(context)
        val serviceConnection = connections.single()
        serviceConnection.onServiceConnected(mockk(relaxed = true), Binder())
        runCurrent()

        val (activeBinder, generation) = ready.single()
        // Stale generation or foreign binder must be ignored.
        controller.onDeadBinder(Binder(), generation)
        controller.onDeadBinder(activeBinder, generation + 1)
        org.junit.Assert.assertEquals(activeBinder to generation, controller.activeConnection())

        // Current dead binder invalidates and schedules reconnect.
        controller.onDeadBinder(activeBinder, generation)
        assertNull(controller.activeConnection())
        org.junit.Assert.assertTrue(connectionStates.contains(false to "dead_object"))

        advanceTimeBy(1_000L)
        runCurrent()
        verify(exactly = 2) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
    }
}
