package com.ruben.launcherruby.core.diagnostics.performance

import android.app.Application
import com.ruben.launcherruby.core.diagnostics.crash.AppErrorLog
import com.ruben.launcherruby.utils.McuState
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainThreadWatchdogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun parksWithoutPollingDuringAccOffAndAppliesGracePeriodAfterAccOn() {
        val dir = tmp.newFolder()
        var nowMs = 1_000L
        val power = MutableStateFlow(McuState(powerAwake = false, powerRevision = 1))
        var beatsPosted = 0
        val sleepLog = java.util.concurrent.CopyOnWriteArrayList<Long>()

        val watchdog = MainThreadWatchdog(
            context = RuntimeEnvironment.getApplication(),
            checkIntervalMs = 2_000L,
            stallThresholdMs = 1_800L,
            power = power,
            accOnGraceMs = 3_000L,
            uptimeMs = { nowMs },
            sleepMs = { ms ->
                sleepLog += ms
                nowMs += ms
                sleepLog.size >= 2
            },
            postBeat = { beat ->
                beatsPosted++
                beat.run()
            },
            targetThread = Thread.currentThread(),
            dumpDir = dir
        )

        val result = FutureTask<Unit>(watchdog::loop)
        val watcher = Thread(result).apply { isDaemon = true; start() }
        try {
            runBlocking { withTimeout(5_000) { power.subscriptionCount.first { it > 0 } } }
            assertTrue(sleepLog.isEmpty())
            power.value = power.value.copy(powerAwake = true)
            result.get(5, TimeUnit.SECONDS)
        } finally {
            watcher.interrupt()
            watcher.join(5_000)
        }

        assertEquals(listOf(3_000L, 2_000L), sleepLog)
        assertEquals(1, beatsPosted)
        assertEquals(0, AppErrorLog.count(dir))
    }

    @Test
    fun staleBeatFromPreviousCycleDoesNotSatisfyNextCycleAndStallDumpsOnce() {
        val dir = tmp.newFolder()
        var nowMs = 0L
        val power = MutableStateFlow(McuState())
        val postedBeats = mutableListOf<Runnable>()
        var step = 0

        val watchdog = MainThreadWatchdog(
            context = RuntimeEnvironment.getApplication(),
            checkIntervalMs = 2_000L,
            stallThresholdMs = 1_000L,
            power = power,
            accOnGraceMs = 3_000L,
            uptimeMs = { nowMs },
            sleepMs = { ms ->
                nowMs += ms
                step++
                when (step) {
                    1 -> {
                        // The complete OFF/ON cycle happens between watchdog checks.
                        power.value = power.value.copy(powerAwake = false, powerRevision = 1)
                        power.value = power.value.copy(powerAwake = true)
                        false
                    }
                    2 -> {
                        assertEquals(3_000L, ms)
                        // The old beat arrives during the grace period.
                        postedBeats.first().run()
                        false
                    }
                    in 3..8 -> false // Cycle 2 beat never runs -> exceeds 1000ms stall threshold.
                    else -> true // Stop loop.
                }
            },
            postBeat = { beat -> postedBeats += beat },
            targetThread = Thread.currentThread(),
            dumpDir = dir
        )

        watchdog.loop()

        assertEquals(2, postedBeats.size)
        val entries = AppErrorLog.list(dir)
        assertEquals(1, entries.size)
        val content = AppErrorLog.read(entries.single())
        assertTrue(content.contains("Tick: 2"))
        assertTrue(content.contains("MAIN_THREAD_STALL"))
    }

    @Test
    fun interruptWhileParkedInAccOffExitsCleanlyWithoutSleepingOrPosting() {
        val dir = tmp.newFolder()
        val power = MutableStateFlow(McuState(powerAwake = false, powerRevision = 1))
        var beatsPosted = 0
        val sleepLog = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val watchdog = MainThreadWatchdog(
            context = RuntimeEnvironment.getApplication(),
            checkIntervalMs = 2_000L,
            stallThresholdMs = 1_800L,
            power = power,
            accOnGraceMs = 3_000L,
            sleepMs = { ms -> sleepLog += ms; false },
            postBeat = { beatsPosted++ },
            targetThread = Thread.currentThread(),
            dumpDir = dir
        )
        val interruptedAfterReturn = java.util.concurrent.atomic.AtomicBoolean(false)
        val result = FutureTask<Unit> {
            watchdog.loop()
            interruptedAfterReturn.set(Thread.currentThread().isInterrupted)
        }
        val watcher = Thread(result).apply { isDaemon = true; start() }
        try {
            runBlocking { withTimeout(5_000) { power.subscriptionCount.first { it > 0 } } }
            watcher.interrupt()
            result.get(5, TimeUnit.SECONDS)
        } finally {
            watcher.interrupt()
            watcher.join(5_000)
        }
        assertTrue(interruptedAfterReturn.get())
        assertTrue(sleepLog.isEmpty())
        assertEquals(0, beatsPosted)
    }

    @Test
    fun rapidOffOnDuringGracePeriodRestartsGraceBeforePostingBeat() {
        val dir = tmp.newFolder()
        var nowMs = 0L
        val power = MutableStateFlow(McuState(powerAwake = false, powerRevision = 1))
        var beatsPosted = 0
        val sleepLog = mutableListOf<Long>()
        val watchdog = MainThreadWatchdog(
            context = RuntimeEnvironment.getApplication(),
            checkIntervalMs = 2_000L,
            stallThresholdMs = 1_800L,
            power = power,
            accOnGraceMs = 3_000L,
            uptimeMs = { nowMs },
            sleepMs = { ms ->
                sleepLog += ms
                nowMs += ms
                if (sleepLog.size == 1) {
                    power.value = power.value.copy(powerAwake = false, powerRevision = 2)
                    power.value = power.value.copy(powerAwake = true)
                    false
                } else {
                    sleepLog.size >= 3
                }
            },
            postBeat = { beat ->
                beatsPosted++
                beat.run()
            },
            targetThread = Thread.currentThread(),
            dumpDir = dir
        )
        val result = FutureTask<Unit>(watchdog::loop)
        val watcher = Thread(result).apply { isDaemon = true; start() }
        try {
            runBlocking { withTimeout(5_000) { power.subscriptionCount.first { it > 0 } } }
            power.value = power.value.copy(powerAwake = true)
            result.get(5, TimeUnit.SECONDS)
        } finally {
            watcher.interrupt()
            watcher.join(5_000)
        }
        assertEquals(listOf(3_000L, 3_000L, 2_000L), sleepLog)
        assertEquals(1, beatsPosted)
    }
}
