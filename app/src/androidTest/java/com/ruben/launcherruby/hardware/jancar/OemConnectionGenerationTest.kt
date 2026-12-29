package com.ruben.launcherruby.hardware.jancar

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class OemConnectionGenerationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val component = ComponentName("test", "OEM")
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun radioRejectsALateReadingAfterReconnectingTheSameBinder() = Fixture(JancarRadioClient).use { f ->
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val service = radioBinder {
            if (reads.getAndIncrement() == 0) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                95_450
            } else 101_700
        }
        try {
            main { f.connection.onServiceConnected(component, service) }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val previous = f.children()
            main {
                f.connection.onServiceDisconnected(component)
                f.connection.onServiceConnected(component, service)
            }
            // The old call must leave the single IPC worker before the new one can run.
            release.countDown()
            join(previous)
            assertTrue(JancarRadioClient.snapshot.value.freqRaw != 95_450)
            await { JancarRadioClient.snapshot.value.freqRaw == 101_700 }
            assertEquals(101_700, JancarRadioClient.snapshot.value.freqRaw)
        } finally { release.countDown() }
    }

    @Test fun systemRejectsALatePackageAfterReconnectingTheSameBinder() = Fixture(JancarSystemClient).use { f ->
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val service = systemBinder {
            if (reads.getAndIncrement() == 0) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                "old.app"
            } else "current.app"
        }
        try {
            main { f.connection.onServiceConnected(component, service) }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val previous = f.children()
            main {
                f.connection.onServiceDisconnected(component)
                f.connection.onServiceConnected(component, service)
            }
            // The old call must leave the single IPC worker before the new one can run.
            release.countDown()
            join(previous)
            assertTrue(JancarSystemClient.memoryAppPackage.value != "old.app")
            await { JancarSystemClient.memoryAppPackage.value == "current.app" && JancarSystemClient.isStartupReady }
            assertEquals("current.app", JancarSystemClient.memoryAppPackage.value)
        } finally { release.countDown() }
    }

    @Test fun oldRadioDeathCannotDisconnectTheReplacementUsingTheSameBinder() = checkDeath(JancarRadioClient, radioBinder { 95_450 })

    @Test fun oldSystemDeathCannotDisconnectTheReplacementUsingTheSameBinder() = checkDeath(JancarSystemClient, systemBinder { "current.app" })

    private fun checkDeath(client: Any, target: IBinder) = Fixture(client).use { f ->
        val recipients = CopyOnWriteArrayList<IBinder.DeathRecipient>()
        val service = object : IBinder by target {
            override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) { recipients += recipient }
            override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = true
        }
        main { f.connection.onServiceConnected(component, service) }
        join(f.children().filterNot { it === f.field("pollJob")?.get(client) })
        val old = recipients.single()
        main {
            f.connection.onServiceDisconnected(component)
            f.connection.onServiceConnected(component, service)
        }
        assertEquals(2, recipients.size)
        old.binderDied()
        assertSame("An old death recipient must not clear the new connection", service, f.currentBinder())
        recipients.last().binderDied()
        assertNull(f.currentBinder())
    }

    @Test fun losingTheSystemConnectionClearsItsRememberedPackage() = Fixture(JancarSystemClient).use { f ->
        main { f.connection.onServiceConnected(component, systemBinder { "current.app" }) }
        await { JancarSystemClient.memoryAppPackage.value == "current.app" }
        main { f.connection.onServiceDisconnected(component) }
        assertNull(JancarSystemClient.memoryAppPackage.value)
        assertFalse(JancarSystemClient.isStartupReady)
    }

    private fun radioBinder(frequency: () -> Int) = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.radio.IRadio")
            reply!!.writeNoException()
            when (code) {
                4 -> reply.writeInt(frequency())
                6, 32 -> reply.writeInt(1)
                22 -> { data.readInt(); reply.writeString("Station") }
                else -> error("Unexpected radio transaction: $code")
            }
            return true
        }
    }

    private fun systemBinder(packageName: () -> String?) = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.system.ISystem")
            assertEquals(19, code)
            reply!!.writeNoException()
            reply.writeString(packageName())
            return true
        }
    }

    private inner class Fixture(val client: Any) : AutoCloseable {
        fun field(name: String) = runCatching { client.javaClass.getDeclaredField(name).apply { isAccessible = true } }.getOrNull()
        private val isRadio = client === JancarRadioClient
        private val usesBinderSession = isRadio || client === JancarSystemClient
        private val binderSession = if (usesBinderSession) {
            field("binderSession")!!.get(client) as BinderSession
        } else null
        private val binder = if (usesBinderSession) null else field("binder")!!
        private val reconnect = field("reconnect")!!.get(client) as ServiceReconnectController
        private val saved = listOf("binder", "bound", "appContext", "deathRecipient", "pollJob", "seekFeedbackJob",
            "initialReadCompleted", "connectionGeneration")
            .filterNot { usesBinderSession && it in setOf("binder", "deathRecipient", "connectionGeneration") }
            .mapNotNull(::field).associateWith { it.get(client) }
        @Suppress("UNCHECKED_CAST")
        private val state = (field("_snapshot") ?: field("_memoryAppPackage"))!!.get(client) as MutableStateFlow<Any?>
        private val previous = state.value
        @Suppress("UNCHECKED_CAST")
        private val source = JancarMediaSourceClient.javaClass.getDeclaredField("_source").apply { isAccessible = true }
            .get(JancarMediaSourceClient) as MutableStateFlow<Int>
        private val previousSource = source.value
        val connection = field("connection")!!.get(client) as ServiceConnection
        init {
            assumeTrue("Never replace a real OEM connection", currentBinder() == null && field("bound")!!.getBoolean(client).not())
            main {
                reconnect.connected()
                field("bound")!!.setBoolean(client, true)
                source.value = -1
            }
        }
        fun currentBinder(): IBinder? = binderSession?.binder ?: binder?.get(client) as IBinder?
        fun children() = (field("scope")!!.get(client) as CoroutineScope).coroutineContext[Job]!!.children.toList()
        override fun close() {
            val jobs = children()
            main { reconnect.connected(); jobs.forEach(Job::cancel) }
            join(jobs)
            main {
                binderSession?.invalidate()
                saved.forEach { (field, value) -> field.set(client, value) }
                state.value = previous
                source.value = previousSource
            }
        }
    }

    private fun join(jobs: List<Job>) = runBlocking { withTimeout(5_000L) { jobs.forEach { it.join() } } }
    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000L
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10L)
        assertTrue("OEM result did not arrive", condition())
    }
}
