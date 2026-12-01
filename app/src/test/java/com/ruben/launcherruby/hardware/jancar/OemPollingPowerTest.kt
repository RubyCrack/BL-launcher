package com.ruben.launcherruby.hardware.jancar

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.Parcel
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaConnectionController
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import sun.misc.Unsafe

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OemPollingPowerTest {
    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    private val power = field(JancarMcuEventMonitor, "_state").get(null) as MutableStateFlow<McuState>

    @Test fun mediaPollingHasNoTimersWhileAsleepAndRestartsOnWake() = runTest {
        val saved = power.value
        var polls = 0
        val controller = JancarMediaConnectionController(backgroundScope, { true }, {}, { polls++ }, {})
        try {
            power.value = McuState()
            val context = io.mockk.mockk<android.content.Context>()
            io.mockk.every { context.applicationContext } returns context
            io.mockk.every { context.bindService(any(), any(), any<Int>()) } returns true
            controller.start(context)
            val connection = field(controller, "connection").get(controller) as ServiceConnection
            connection.onServiceConnected(ComponentName("test", "Media"), Binder())
            runCurrent()
            assertEquals(1, polls)
            power.value = power.value.copy(powerAwake = false, powerRevision = 1L)
            runCurrent()
            advanceTimeBy(60_000); runCurrent()
            assertEquals(1, polls)
            var explicitReads = 0
            val service = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    explicitReads++
                    return false
                }
            }
            JancarMediaSourceClient.javaClass.getDeclaredMethod("readSource", android.os.IBinder::class.java)
                .apply { isAccessible = true }.invoke(JancarMediaSourceClient, service)
            assertEquals(0, explicitReads)
            power.value = power.value.copy(powerAwake = true)
            runCurrent()
            assertEquals(2, polls)
            advanceTimeBy(1_000); runCurrent()
            assertEquals(3, polls)
        } finally { power.value = saved }
    }

    @Test fun radioPollingAndExplicitReadsStaySilentDuringSleep() = runTest {
        val client = JancarRadioClient
        val scopeField = field(client, "scope")
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").run { isAccessible = true; get(null) as Unsafe }
        val scopeBase = unsafe.staticFieldBase(scopeField)
        val scopeOffset = unsafe.staticFieldOffset(scopeField)
        val oldScope = scopeField.get(null)
        val binderSession = field(client, "binderSession").get(null)!!
        val binderValueField = field(binderSession, "binderValue")
        val oldBinder = binderValueField.get(binderSession)
        @Suppress("UNCHECKED_CAST")
        val snapshot = field(client, "_snapshot").get(null) as MutableStateFlow<JancarRadioClient.RadioSnapshot>
        val oldSnapshot = snapshot.value
        val savedPower = power.value
        @Suppress("UNCHECKED_CAST")
        val source = field(JancarMediaSourceClient, "_source").get(null) as MutableStateFlow<Int>
        val savedSource = source.value
        var reads = 0
        var seeks = 0
        var metadataReads = 0
        var sleepDuringFrequency = false
        val tuner = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                data.enforceInterface("com.jancar.services.radio.IRadio")
                reply!!.writeNoException()
                when (code) {
                    4 -> {
                        reads++
                        if (sleepDuringFrequency) power.value = power.value.copy(powerAwake = false, powerRevision = 3L)
                        reply.writeInt(95_450)
                    }
                    8 -> seeks++
                    6, 32 -> { metadataReads++; reply.writeInt(1) }
                    22 -> { metadataReads++; data.readInt(); reply.writeString("Station") }
                    else -> error("Unexpected tuner transaction: $code")
                }
                return true
            }
        }
        try {
            power.value = McuState()
            source.value = 1
            unsafe.putObject(scopeBase, scopeOffset, backgroundScope)
            binderValueField.set(binderSession, tuner)
            client.javaClass.getDeclaredMethod("startPolling").apply { isAccessible = true }.invoke(client)
            runCurrent()
            assertEquals(1, reads)
            assertTrue(client.requestSeek(forward = true))
            power.value = power.value.copy(powerAwake = false, powerRevision = 1L)
            assertFalse(client.requestSeek(forward = true))
            power.value = power.value.copy(powerAwake = true)
            runCurrent()
            assertEquals(0, seeks)

            power.value = power.value.copy(powerAwake = false, powerRevision = 2L)
            runCurrent()
            val readsBeforeSleep = reads
            advanceTimeBy(60_000); runCurrent()
            assertEquals(readsBeforeSleep, reads)
            client.javaClass.getDeclaredMethod("readRadio").apply { isAccessible = true }.invoke(client)
            assertEquals(readsBeforeSleep, reads)
            power.value = power.value.copy(powerAwake = true)
            runCurrent()
            assertEquals(readsBeforeSleep + 1, reads)
            assertTrue(client.requestSeek(forward = true))
            runCurrent()
            assertEquals(1, seeks)
            source.value = -1
            runCurrent()
            val inactiveReads = reads
            advanceTimeBy(60_000); runCurrent()
            assertEquals(inactiveReads, reads)

            val metadataReadsBeforeSleep = metadataReads
            sleepDuringFrequency = true
            client.javaClass.getDeclaredMethod("readRadio").apply { isAccessible = true }.invoke(client)
            assertEquals(inactiveReads + 1, reads)
            assertEquals(metadataReadsBeforeSleep, metadataReads)
        } finally {
            (field(client, "pollJob").get(null) as? Job)?.cancel()
            field(client, "pollJob").set(null, null)
            binderValueField.set(binderSession, oldBinder)
            snapshot.value = oldSnapshot
            unsafe.putObject(scopeBase, scopeOffset, oldScope)
            source.value = savedSource
            power.value = savedPower
        }
    }
}
