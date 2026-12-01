package com.ruben.launcherruby.hardware.jancar

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaConnectionController
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class DeferredClientReconnectTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("Client did not recover", condition())
    }

    private inner class FakeServiceContext(val type: String, val bindFailures: Int = 1,
        val callbackFailures: Int = 0, val failFirstCallbackAsDead: Boolean = false) : ContextWrapper(instrumentation.targetContext) {
        val attempts = AtomicInteger()
        val registrations = AtomicInteger()
        lateinit var connection: ServiceConnection
        private val handler = Handler(Looper.getMainLooper())
        private val component = ComponentName("audit", type)
        private val service = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (type == "radio") return false
                if (type == "bluetooth" && code == 38 && registrations.incrementAndGet() <= callbackFailures) {
                    if (failFirstCallbackAsDead) throw DeadObjectException()
                    return false
                }
                reply?.writeNoException()
                if (type == "system") reply?.writeString(null)
                return true
            }
        }
        override fun getApplicationContext(): Context = this
        override fun bindService(intent: Intent, conn: ServiceConnection, flags: Int): Boolean {
            connection = conn
            if (attempts.incrementAndGet() <= bindFailures) return false
            handler.post { conn.onServiceConnected(component, service) }
            return true
        }
        override fun unbindService(conn: ServiceConnection) = Unit
        fun nullBinding() = connection.onNullBinding(component)
    }

    @Test fun radioBluetoothAndSystemRecoverFromRejectedAndNullBindings() {
        data class Client(val instance: Any, val type: String, val binderField: String,
            val start: (Context) -> Unit, val ready: () -> Boolean)
        val clients = listOf(
            Client(JancarRadioClient, "radio", "binderSession", JancarRadioClient::start, { JancarRadioClient.isStartupReady }),
            Client(JancarBluetoothClient, "bluetooth", "serviceBinder", JancarBluetoothClient::start, { JancarBluetoothClient.isStartupReady }),
            Client(JancarSystemClient, "system", "binderSession", JancarSystemClient::start, { JancarSystemClient.isStartupReady })
        )
        for (client in clients) {
            val clazz = client.instance.javaClass
            fun field(name: String) = clazz.getDeclaredField(name).apply { isAccessible = true }
            assumeFalse("Do not replace a real OEM connection", field("bound").getBoolean(client.instance))
            val names = listOf("bound", client.binderField, "appContext", "deathRecipient", "pollJob", "initialReadCompleted", "listenerReady")
            val saved = names.mapNotNull { name -> runCatching { field(name) }.getOrNull() }.associateWith { it.get(client.instance) }
            @Suppress("UNCHECKED_CAST")
            val snapshot = runCatching { field("_snapshot").get(client.instance) as MutableStateFlow<Any> }.getOrNull()
            val originalSnapshot = snapshot?.value
            val reconnect = field("reconnect").get(client.instance) as ServiceReconnectController
            val binderSession = if (client.instance === JancarRadioClient || client.instance === JancarSystemClient) {
                field("binderSession").get(client.instance) as BinderSession
            } else null
            val context = FakeServiceContext(client.type)
            try {
                main { reconnect.connected(); client.start(context) }
                await { context.attempts.get() == 2 && client.ready() }
                main { context.nullBinding() }
                await { context.attempts.get() == 3 && client.ready() }
            } finally {
                main {
                    reconnect.connected()
                    runCatching { (field("pollJob").get(client.instance) as? Job)?.cancel() }
                    binderSession?.invalidate()
                    saved.forEach { (field, value) -> field.set(client.instance, value) }
                    if (originalSnapshot != null) snapshot?.value = originalSnapshot
                }
            }
        }
    }

    @Test fun mediaRecoversAndStopsItsRetriesWhenTheOwnerIsCancelled() {
        val context = FakeServiceContext("media")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = JancarMediaConnectionController(scope, { true }, {}, {}, {})
        try {
            main { client.start(context) }
            await { context.attempts.get() == 2 && client.isStartupReady() }
            main { context.nullBinding() }
            await { context.attempts.get() == 3 && client.isStartupReady() }
            main { context.nullBinding(); scope.cancel() }
            val before = context.attempts.get()
            Thread.sleep(1200)
            assertEquals(before, context.attempts.get())
        } finally { scope.cancel() }
    }

    @Test fun mediaDoesNotClaimReadinessUntilCallbackRegistrationRecovers() {
        val context = FakeServiceContext("media", bindFailures = 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val registrations = AtomicInteger()
        val client = JancarMediaConnectionController(scope, { registrations.incrementAndGet() > 1 }, {}, {}, {})
        try {
            main { client.start(context) }
            await { registrations.get() == 1 }
            assertFalse(client.isStartupReady())
            await { client.isStartupReady() }
            assertEquals(2, registrations.get())
            assertEquals(1, context.attempts.get())
        } finally { scope.cancel() }
    }

    @Test fun bluetoothRetriesRejectedListenerWithoutRebindingTheService() =
        assertBluetoothRecoversRegistration(failAsDead = false)

    @Test fun bluetoothRebindsAfterDeadObjectWithoutAPlatformDisconnect() =
        assertBluetoothRecoversRegistration(failAsDead = true)

    private fun assertBluetoothRecoversRegistration(failAsDead: Boolean) {
        val client = JancarBluetoothClient
        fun field(name: String) = client.javaClass.getDeclaredField(name).apply { isAccessible = true }
        assumeFalse("Do not replace a real OEM connection", field("bound").getBoolean(client))
        val saved = listOf("bound", "serviceBinder", "appContext", "listenerReady",
            "deathRecipient", "callback", "registrationJob", "callbackGeneration")
            .associate { name -> field(name).let { it to it.get(client) } }
        val reconnect = field("reconnect").get(client) as ServiceReconnectController
        val context = FakeServiceContext("bluetooth", bindFailures = 0, callbackFailures = 1,
            failFirstCallbackAsDead = failAsDead)
        try {
            main { reconnect.connected(); client.start(context) }
            await { context.registrations.get() == 1 }
            assertFalse(client.isStartupReady)
            await { client.isStartupReady }
            assertEquals(2, context.registrations.get())
            assertEquals(if (failAsDead) 2 else 1, context.attempts.get())
        } finally {
            main { reconnect.connected(); saved.forEach { (field, value) -> field.set(client, value) } }
        }
    }
}
