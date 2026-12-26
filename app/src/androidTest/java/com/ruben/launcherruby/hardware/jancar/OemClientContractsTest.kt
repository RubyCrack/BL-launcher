package com.ruben.launcherruby.hardware.jancar

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OemClientContractsTest {
    @Test fun bluetoothRegistrationDoesNotPerformSynchronousIpcOnMain() {
        val client = JancarBluetoothClient
        val saved = listOf("serviceBinder", "bound", "callback", "callbackGeneration",
            "deathRecipient", "listenerReady").associate { field(client, it) to field(client, it).get(client) }
        org.junit.Assume.assumeTrue("Do not replace a real OEM connection", field(client, "serviceBinder").get(client) == null)
        val completed = CountDownLatch(1)
        val mainThread = AtomicBoolean(true)
        val service = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                data.enforceInterface("com.jancar.btservice.bluetooth.IBluetooth")
                assertEquals(38, code)
                mainThread.set(Looper.myLooper() == Looper.getMainLooper())
                reply!!.writeNoException()
                completed.countDown()
                return true
            }
        }
        try {
            val connection = field(client, "connection").get(client) as ServiceConnection
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                field(client, "bound").setBoolean(client, true)
                connection.onServiceConnected(ComponentName("test", "Bluetooth"), service)
            }
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            assertFalse(mainThread.get())
        } finally {
            runBlocking { (field(client, "registrationJob").get(client) as? Job)?.join() }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                field(client, "registrationJob").set(client, null)
                (field(client, "deathRecipient").get(client) as? IBinder.DeathRecipient)
                    ?.let { service.unlinkToDeath(it, 0) }
                saved.forEach { (field, value) -> field.set(client, value) }
            }
        }
    }

    @Test fun delayedOlderMediaSourceReplyCannotReplaceNewerReply() {
        val client = JancarMediaSourceClient
        val controller = field(client, "connectionController").get(client)
        val binderField = field(controller, "binder")
        org.junit.Assume.assumeTrue("Never replace a real OEM connection", binderField.get(controller) == null)
        org.junit.Assume.assumeTrue(com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake)
        @Suppress("UNCHECKED_CAST")
        val source = field(client, "_source").get(client) as MutableStateFlow<Int>
        @Suppress("UNCHECKED_CAST")
        val snapshot = field(client, "_snapshot").get(client) as MutableStateFlow<JancarMediaSourceClient.MediaSourceSnapshot>
        @Suppress("UNCHECKED_CAST")
        val metadata = field(client, "_metadata").get(client) as MutableStateFlow<JancarMediaSourceClient.MediaMetadataSnapshot>
        val previousSource = source.value
        val previousSnapshot = snapshot.value
        val previousMetadata = metadata.value
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val reads = AtomicInteger()
        val service = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                data.enforceInterface("com.jancar.services.media.IMedia")
                if (code == 7) {
                    val first = reads.incrementAndGet() == 1
                    if (first) {
                        firstEntered.countDown()
                        check(releaseFirst.await(3, TimeUnit.SECONDS))
                    }
                    reply!!.writeNoException()
                    reply.writeInt(if (first) 1 else 7)
                } else reply!!.writeNoException()
                return true
            }
        }
        val read = client.javaClass.getDeclaredMethod("readSource", IBinder::class.java).apply { isAccessible = true }
        val old = Thread { read.invoke(client, service) }
        try {
            binderField.set(controller, service)
            old.start()
            assertTrue(firstEntered.await(3, TimeUnit.SECONDS))
            read.invoke(client, service)
            assertEquals(7, source.value)
            releaseFirst.countDown()
            old.join(3_000)
            assertFalse(old.isAlive)
            assertEquals(7, source.value)
            assertEquals(7, snapshot.value.source)
        } finally {
            releaseFirst.countDown()
            old.join(3_000)
            binderField.set(controller, null)
            source.value = previousSource
            snapshot.value = previousSnapshot
            metadata.value = previousMetadata
        }
    }

    @Test fun radioOnlyPollsActiveSourceButKeepsExplicitInactiveCaptures() {
        val client = JancarRadioClient
        val binderSession = field(client, "binderSession").get(client) as BinderSession
        val jobField = field(client, "pollJob")
        assumeTrue("Do not replace a live radio Binder", binderSession.binder == null)
        @Suppress("UNCHECKED_CAST")
        val source = field(JancarMediaSourceClient, "_source").get(JancarMediaSourceClient) as MutableStateFlow<Int>
        val originalSource = source.value
        @Suppress("UNCHECKED_CAST")
        val snapshot = field(client, "_snapshot").get(client) as MutableStateFlow<JancarRadioClient.RadioSnapshot>
        val originalSnapshot = snapshot.value
        val tuner = RadioBinder()
        val tunerBinder = object : IBinder by tuner {
            override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = Unit
            override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = true
        }
        assertNull(jobField.get(client))
        try {
            source.value = -1
            binderSession.invalidate()
            assertNotNull(binderSession.attach(tunerBinder) {})
            client.javaClass.getDeclaredMethod("startPolling").apply { isAccessible = true }.invoke(client)
            await { tuner.reads.get() >= 1 }
            SystemClock.sleep(1_250L)
            assertEquals(1, tuner.reads.get())
            source.value = 1
            await { tuner.reads.get() >= 2 }
            await { tuner.reads.get() >= 3 }
            val activeReads = tuner.reads.get()
            source.value = -1
            await { tuner.reads.get() > activeReads }
            val inactiveReads = tuner.reads.get()
            client.captureSnapshot()
            await { tuner.reads.get() == inactiveReads + 1 }
            SystemClock.sleep(10_250L)
            assertEquals(inactiveReads + 1, tuner.reads.get())
            assertEquals(0, tuner.commands.get())
        } finally {
            runBlocking { (jobField.get(client) as? Job)?.cancelAndJoin() }
            jobField.set(client, null)
            binderSession.invalidate()
            source.value = originalSource
            snapshot.value = originalSnapshot
        }
    }

    @Test fun a2dpPlaybackAndPauseKeepMetadataUntilActualDisconnection() {
        val client = JancarBluetoothClient
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_snapshot").get(client) as MutableStateFlow<JancarBluetoothClient.BtSnapshot>
        val original = state.value
        val binderField = field(client, "serviceBinder")
        val previousBinder = binderField.get(client)
        val owner = Binder()
        binderField.set(client, owner)
        val callback = client.javaClass.getDeclaredMethod("createCallback", IBinder::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(client, owner, field(client, "callbackGeneration").getLong(client)) as IBinder
        try {
            state.value = JancarBluetoothClient.BtSnapshot(musicTitle = "Track", musicDurationMs = 42_000L)
            for ((status, stopped) in listOf(4 to false, 3 to true, 4 to true)) {
                val request = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    request.writeInterfaceToken("com.jancar.btservice.bluetooth.IBluetoothCallback")
                    request.writeInt(status)
                    request.writeInt(if (stopped) 1 else 0)
                    assertTrue(callback.transact(4, request, reply, 0))
                    reply.readException()
                } finally { request.recycle(); reply.recycle() }
                assertEquals(true, state.value.a2dpConnected)
                assertEquals("Track", state.value.musicTitle)
            }
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeInterfaceToken("com.jancar.btservice.bluetooth.IBluetoothCallback")
                request.writeInt(0)
                request.writeInt(1)
                callback.transact(4, request, reply, 0)
                reply.readException()
            } finally { request.recycle(); reply.recycle() }
            assertEquals(false, state.value.a2dpConnected)
            assertEquals("", state.value.musicTitle)
        } finally { binderField.set(client, previousBinder); state.value = original }
    }

    @Test fun icarCachesEvenMissingMetadataButStillSamplesLiveSignalsAndReloadsOnReconnect() {
        val client = JancarCarServiceClient
        val binderField = field(client, "binder")
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state").get(client) as MutableStateFlow<JancarCarServiceClient.CarServiceState>
        val originalBinder = binderField.get(client)
        val originalState = state.value
        val metadataBinder = field(client, "metadataBinder")
        val metadataAt = field(client, "metadataReadAtMs")
        val originalMetadataBinder = metadataBinder.get(client)
        val originalMetadataAt = metadataAt.getLong(client)
        val read = client.javaClass.getDeclaredMethod("readSnapshot").apply { isAccessible = true }
        val first = CarBinder()
        val second = CarBinder()
        try {
            state.value = JancarCarServiceClient.CarServiceState()
            binderField.set(client, first)
            read.invoke(client)
            read.invoke(client)
            assertEquals(1, first.calls[2]) // car id
            assertEquals(1, first.calls[53]) // absent hardware version must not cause a 1 Hz retry
            assertEquals(2, first.calls[9]?.div(3)) // speed, rpm, steering on both reads
            assertEquals(2, first.calls[52]) // ACC remains live
            field(client, "metadataReadAtMs").setLong(client, SystemClock.elapsedRealtime() - 60_001L)
            read.invoke(client)
            assertEquals(2, first.calls[53]) // bounded retry still discovers late metadata
            binderField.set(client, second)
            read.invoke(client)
            assertEquals(1, second.calls[2])
            assertEquals(1, second.calls[53])
        } finally {
            binderField.set(client, originalBinder)
            metadataBinder.set(client, originalMetadataBinder)
            metadataAt.setLong(client, originalMetadataAt)
            state.value = originalState
        }
    }

    private class RadioBinder : Binder() {
        val reads = AtomicInteger()
        val commands = AtomicInteger()
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.radio.IRadio")
            reply!!.writeNoException()
            when (code) {
                4 -> { reads.incrementAndGet(); reply.writeInt(95_450) }
                6, 32 -> reply.writeInt(1)
                22 -> { data.readInt(); reply.writeString("Station") }
                else -> commands.incrementAndGet()
            }
            return true
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 2_500L
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20L)
        assertTrue("Timed out waiting for client", condition())
    }

    @Test fun icarGetterPreservesSignedSteeringAndTheMissingSentinel() {
        val client = JancarCarServiceClient
        val binderField = field(client, "binder")
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state").get(client) as MutableStateFlow<JancarCarServiceClient.CarServiceState>
        val originalBinder = binderField.get(client)
        val originalState = state.value
        val metadataBinder = field(client, "metadataBinder")
        val metadataAt = field(client, "metadataReadAtMs")
        val originalMetadataBinder = metadataBinder.get(client)
        val originalMetadataAt = metadataAt.getLong(client)
        val read = client.javaClass.getDeclaredMethod("readSnapshot").apply { isAccessible = true }
        val service = CarBinder()
        try {
            binderField.set(client, service)
            for ((angle, expected) in listOf(-120f to -120, -1f to Int.MIN_VALUE, 120f to 120)) {
                service.steering = angle
                read.invoke(client)
                assertEquals(expected, state.value.steeringAngle)
            }
            assertFalse(service.extraIds.contains(3))
        } finally {
            binderField.set(client, originalBinder)
            metadataBinder.set(client, originalMetadataBinder)
            metadataAt.setLong(client, originalMetadataAt)
            state.value = originalState
        }
    }

    @Test fun icarPollKeepsCallbacksReceivedWhileLaterGettersAreBlocked() {
        val client = JancarCarServiceClient
        val binderField = field(client, "binder")
        @Suppress("UNCHECKED_CAST")
        val state = field(client, "_state").get(client) as MutableStateFlow<JancarCarServiceClient.CarServiceState>
        val saved = listOf("binder", "metadataBinder", "metadataReadAtMs")
            .associate { name -> field(client, name).let { it to it.get(client) } }
        val original = state.value
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val read = client.javaClass.getDeclaredMethod("readSnapshot").apply { isAccessible = true }
        val service = CarBinder { code ->
            if (code == 52) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        }
        val poll = Thread { read.invoke(client) }
        try {
            state.value = JancarCarServiceClient.CarServiceState()
            binderField.set(client, service)
            poll.start()
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val push = client.javaClass.getDeclaredMethod("pushRealTime", Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType).apply { isAccessible = true }
            push.invoke(client, 1, 75f)
            push.invoke(client, 3, 2500f)
            client.javaClass.getDeclaredMethod("pushDoor", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(client, 1, 0)
            val pushed = state.value
            release.countDown()
            poll.join(3_000L)
            assertFalse(poll.isAlive)
            assertEquals(75, state.value.speed)
            assertEquals(2500, state.value.rpm)
            assertEquals(0, state.value.doorMask)
            assertEquals(pushed.lastSpeedAtMs, state.value.lastSpeedAtMs)
            assertEquals(pushed.lastRpmAtMs, state.value.lastRpmAtMs)
            assertEquals(1, state.value.powerStatus)
        } finally {
            release.countDown(); poll.join(3_000L)
            saved.forEach { (field, value) -> field.set(client, value) }
            state.value = original
        }
    }

    private class CarBinder(val beforeRead: (Int) -> Unit = {}) : Binder() {
        val calls = mutableMapOf<Int, Int>()
        val extraIds = mutableListOf<Int>()
        var steering = 12f
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.car.ICar")
            beforeRead(code)
            calls[code] = (calls[code] ?: 0) + 1
            reply!!.writeNoException()
            when (code) {
                1, 40, 53, 63, 66 -> reply.writeString("")
                9 -> { val id = data.readInt(); reply.writeFloat(if (id == 4) steering else 12f) }
                26 -> { extraIds.add(data.readInt()); reply.writeFloat(12f) }
                else -> reply.writeInt(1)
            }
            return true
        }
    }

    private fun field(target: Any, name: String) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }
}
