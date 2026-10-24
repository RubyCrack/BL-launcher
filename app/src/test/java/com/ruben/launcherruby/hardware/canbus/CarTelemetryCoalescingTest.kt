package com.ruben.launcherruby.hardware.canbus

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Test
import sun.misc.Unsafe
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CarTelemetryCoalescingTest {
    @Test fun concurrentReducersPreserveBothSourcesAcrossCoalescedFrames() = runBlocking {
        val fixture = Fixture()
        try {
            val start = CountDownLatch(1)
            val workers = (0..3).map { source ->
                thread {
                    check(start.await(5, TimeUnit.SECONDS))
                    repeat(500) {
                        fixture.update { state ->
                            if (source % 2 == 0) state.copy(canRpm = state.canRpm + 1)
                            else state.copy(obdRpm = state.obdRpm + 1)
                        }
                    }
                }
            }
            start.countDown()
            workers.forEach { it.join(5_000L); check(!it.isAlive) }
            val published = withTimeout(5_000L) {
                fixture.state.first { it.canRpm == 1_000 && it.obdRpm == 1_000 }
            }
            assertEquals(1_000, published.canRpm)
            assertEquals(1_000, published.obdRpm)
        } finally { fixture.close() }
    }

    @Test fun updateDuringPublicationSchedulesAnotherFrame() = runBlocking {
        val fixture = Fixture()
        val observer = launch(Dispatchers.Unconfined) {
            fixture.state.collect { state ->
                if (state.canRpm == 1 && state.obdRpm == 0) {
                    fixture.update { it.copy(obdRpm = 2) }
                }
            }
        }
        try {
            fixture.update { it.copy(canRpm = 1) }
            val published = withTimeout(5_000L) { fixture.state.first { it.obdRpm == 2 } }
            assertEquals(1, published.canRpm)
        } finally { observer.cancel(); fixture.close() }
    }

    // Only the coalescer is under test; avoid starting Android receivers or OEM clients.
    private class Fixture {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(CarTelemetryManager.CarState(canRpm = 0, obdRpm = 0))
        private val manager = (Unsafe::class.java.getDeclaredField("theUnsafe").apply {
            isAccessible = true
        }.get(null) as Unsafe).allocateInstance(CarTelemetryManager::class.java) as CarTelemetryManager
        private val update = CarTelemetryManager::class.java.getDeclaredMethod("updateState", Function1::class.java)
            .apply { isAccessible = true }
        init {
            for ((name, value) in mapOf("stateLock" to Any(), "_state" to state, "scope" to scope, "EMIT_FRAME_MS" to 10L,
                "cachedTelemetrySource" to CarTelemetryManager.SOURCE_AUTOAI, "elapsedRealtime" to { 10_000L })) {
                CarTelemetryManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
            }
        }
        fun update(reduce: (CarTelemetryManager.CarState) -> CarTelemetryManager.CarState) {
            update.invoke(manager, reduce)
        }
        fun close() = scope.cancel()
    }
}
