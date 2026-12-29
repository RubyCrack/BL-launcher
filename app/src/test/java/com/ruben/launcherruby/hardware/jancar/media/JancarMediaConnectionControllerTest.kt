package com.ruben.launcherruby.hardware.jancar.media

import android.app.Application
import android.content.Context
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.slot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarMediaConnectionControllerTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @After fun cancelControllerJobs() { scope.cancel() }

    @Test fun startsWithoutBinderOrPolling() {
        val controller = JancarMediaConnectionController(
            scope = scope,
            onBinderReady = { true },
            onBinderLost = {},
            onPoll = {},
            onDiagnostic = {}
        )

        assertNull(controller.activeBinder())
        assertFalse(controller.isPollingActive())
    }

    @Test fun failedLinkToDeathRejectsDeadBinder() {
        val lostEvents = mutableListOf<String>()
        val controller = JancarMediaConnectionController(
            scope = scope,
            onBinderReady = { true },
            onBinderLost = { lostEvents += it },
            onPoll = {},
            onDiagnostic = {}
        )
        val dead = mockk<IBinder>(relaxed = true)
        every { dead.linkToDeath(any(), 0) } throws DeadObjectException()
        val conn = connect(controller)

        conn.onServiceConnected(ComponentName("test", "Media"), dead)

        assertNull(controller.activeBinder())
        assertEquals(listOf("link_death_failed"), lostEvents)
    }

    @Test fun staleDeathRecipientCannotClearReconnectedSameBinder() {
        val controller = JancarMediaConnectionController(
            scope = scope,
            onBinderReady = { true },
            onBinderLost = {},
            onPoll = {},
            onDiagnostic = {}
        )
        val recipients = mutableListOf<IBinder.DeathRecipient>()
        val service = mockk<IBinder>(relaxed = true)
        every { service.linkToDeath(capture(recipients), 0) } returns Unit
        val conn = connect(controller)

        conn.onServiceConnected(ComponentName("test", "Media"), service)
        val firstGeneration = controller.generationFor(service)!!
        conn.onServiceDisconnected(ComponentName("test", "Media"))
        conn.onServiceConnected(ComponentName("test", "Media"), service)

        assertEquals(2, recipients.size)
        recipients.first().binderDied()
        controller.onDeadBinder(service, firstGeneration)
        assertSame(service, controller.activeBinder())
    }

    @Test fun liveBinderPreservesRegistrationOnSuspendAndWake() {
        val events = mutableListOf<String>()
        val controller = JancarMediaConnectionController(
            scope = scope,
            onBinderReady = { events += "registered"; true },
            onBinderLost = { events += it },
            onPoll = {},
            onDiagnostic = {},
            wakeContext = Dispatchers.Unconfined,
            onPowerSuspended = { events += "suspended" }
        )
        val context = bindingContext()
        val service = mockk<IBinder>(relaxed = true)
        every { service.isBinderAlive } returns true
        every { service.pingBinder() } returns true
        controller.start(context)
        val conn = connection(context)
        conn.onServiceConnected(ComponentName("test", "Media"), service)

        controller.setPowerAwake(context, false)
        assertNull(controller.activeBinder())
        controller.setPowerAwake(context, true)

        assertSame(service, controller.activeBinder())
        assertTrue(controller.isStartupReady())
        assertEquals(listOf("registered", "suspended"), events)
        verify(exactly = 1) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }
    }

    @Test fun disconnectRetainsTheBindingUntilAndroidReleasesIt() {
        val controller = JancarMediaConnectionController(scope, { true }, {}, {}, {})
        val context = bindingContext()
        controller.start(context)
        val conn = connection(context)
        val component = ComponentName("test", "Media")
        conn.onServiceConnected(component, mockk(relaxed = true))
        conn.onServiceDisconnected(component)
        assertFalse(controller.isPollingActive())
        controller.start(context)
        verify(exactly = 1) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }
        conn.onNullBinding(component)
        controller.start(context)
        verify(exactly = 2) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }
    }

    @Test fun repeatedBinderDeathsDuringRegistrationRespectTheRetryBudget() = kotlinx.coroutines.test.runTest {
        val testScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val context = bindingContext()
        val service = mockk<IBinder>(relaxed = true)
        val main = Looper.getMainLooper()
        every { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) } answers {
            val conn = secondArg<ServiceConnection>()
            Handler(main).post { conn.onServiceConnected(ComponentName("test", "Media"), service) }
            true
        }
        lateinit var controller: JancarMediaConnectionController
        controller = JancarMediaConnectionController(testScope, { owner ->
            controller.onDeadBinder(owner, controller.generationFor(owner)!!)
            false
        }, {}, {}, {})

        try {
            controller.start(context)
            repeat(120) {
                shadowOf(main).idle()
                testScheduler.advanceTimeBy(1_000L)
                testScheduler.runCurrent()
            }
            shadowOf(main).idle()

            verify(exactly = 6) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }
            assertFalse(controller.isStartupReady())
        } finally {
            testScope.cancel()
        }
    }

    private fun connect(controller: JancarMediaConnectionController): ServiceConnection {
        val context = bindingContext()
        controller.start(context)
        return connection(context)
    }

    private fun bindingContext(): Context = mockk<Context>(relaxed = true).also { context ->
        every { context.applicationContext } returns context
        every { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) } returns true
    }

    private fun connection(context: Context): ServiceConnection {
        val connection = slot<ServiceConnection>()
        verify(exactly = 1) { context.bindService(any(), capture(connection), Context.BIND_AUTO_CREATE) }
        return connection.captured
    }
}
