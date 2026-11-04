package com.ruben.launcherruby.hardware.jancar.system

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarSystemPowerTest {
    private val client = JancarSystemClient
    private fun field(name: String) = client.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private lateinit var saved: Map<java.lang.reflect.Field, Any?>
    private val context = mockk<Context>(relaxed = true)
    private val component = ComponentName("test", "System")
    private val connection get() = field("connection").get(client) as ServiceConnection

    @Before fun saveState() {
        saved = listOf("binder", "bound", "appContext", "deathRecipient", "connectionGeneration",
            "initialReadCompleted", "powerAwake").mapNotNull { runCatching { field(it) }.getOrNull() }.associateWith { it.get(client) }
        field("binder").set(client, null)
        field("bound").set(client, false)
        field("appContext").set(client, null)
        field("deathRecipient").set(client, null)
        field("initialReadCompleted").set(client, false)
        every { context.applicationContext } returns context
        every { context.bindService(any<android.content.Intent>(), any<ServiceConnection>(), any<Int>()) } returns true
    }

    @After fun restoreState() {
        (field("reconnect").get(client) as ServiceReconnectController).connected()
        saved.forEach { (field, value) -> field.set(client, value) }
        Dispatchers.resetMain()
    }

    @Test fun startReplacesADeadBoundProxyInsteadOfKeepingAnOrphan() = runTest {
        Dispatchers.setMain(testScheduler.let { kotlinx.coroutines.test.StandardTestDispatcher(it) })
        val service = mockk<IBinder>(relaxed = true)
        every { service.isBinderAlive } returns false
        field("binder").set(client, service)
        field("bound").set(client, true)
        field("appContext").set(client, context)

        client.start(context)

        verify(exactly = 1) { context.unbindService(connection) }
        verify(exactly = 1) { context.bindService(any(), connection, Context.BIND_AUTO_CREATE) }
        assertNull(field("binder").get(client))
    }

    @Test fun failedDeathRegistrationNeverPublishesADeadService() = runTest {
        Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val service = mockk<IBinder>(relaxed = true)
        every { service.linkToDeath(any(), 0) } throws DeadObjectException()

        connection.onServiceConnected(component, service)

        assertNull(field("binder").get(client))
        assertFalse(client.isStartupReady)
        verify(exactly = 0) { service.transact(any(), any(), any(), any()) }
    }

    @Test fun sleepWakeRebindsOnceAndRetiresTheOldDeathRecipient() = runTest {
        Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val old = mockk<IBinder>(relaxed = true)
        val current = mockk<IBinder>(relaxed = true)
        val deaths = mutableListOf<IBinder.DeathRecipient>()
        every { old.linkToDeath(capture(deaths), 0) } returns Unit
        client.start(context)
        connection.onServiceConnected(component, old)

        client.setPowerAwake(context, false)
        client.setPowerAwake(context, false)
        assertNull(field("binder").get(client))
        assertFalse(client.isStartupReady)
        verify(exactly = 1) { old.unlinkToDeath(any(), 0) }
        verify(exactly = 1) { context.unbindService(connection) }
        connection.onServiceConnected(component, old)
        verify(exactly = 1) { old.linkToDeath(any(), 0) }

        client.setPowerAwake(context, true)
        client.setPowerAwake(context, true)
        connection.onServiceConnected(component, current)
        verify(exactly = 2) { context.bindService(any(), connection, Context.BIND_AUTO_CREATE) }
        verify(exactly = 1) { current.linkToDeath(any(), 0) }
        deaths.single().binderDied()
        assertSame(current, field("binder").get(client))
    }

    @Test fun wakingBeforeDeferredStartupDoesNotBindTheSystemClient() {
        client.setPowerAwake(context, false)
        client.setPowerAwake(context, true)
        verify(exactly = 0) { context.bindService(any(), any<ServiceConnection>(), any<Int>()) }
    }

}
