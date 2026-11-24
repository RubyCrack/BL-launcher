package com.ruben.launcherruby.core.diagnostics.performance

import android.app.Application
import com.ruben.launcherruby.core.diagnostics.crash.AppErrorLog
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
    fun parksDuringAccOffAndAppliesGracePeriodAfterAccOn() {
        val dir = tmp.newFolder()
        var nowMs = 1_000L
        var awake = false
        var beatsPosted = 0
        val sleepLog = mutableListOf<Long>()
        var cycles = 0

        lateinit var watchdog: MainThreadWatchdog
        watchdog = MainThreadWatchdog(
            context = RuntimeEnvironment.getApplication(),
            checkIntervalMs = 2_000L,
            stallThresholdMs = 1_800L,
            isPowerAwake = { awake },
            accOnGraceMs = 3_000L,
            uptimeMs = { nowMs },
            sleepMs = { ms ->
                sleepLog += ms
                nowMs += ms
                cycles++
                if (cycles == 2) awake = true
                cycles >= 4
            },
            postBeat = { beat ->
                beatsPosted++
                beat.run()
            },
            targetThread = Thread.currentThread(),
            dumpDir = dir
        )

        watchdog.loop()

        // Two sleeps while ACC_OFF (200ms each), then 3000ms grace on ACC_ON, then 1 beat + 2000ms checkInterval.
        assertEquals(listOf(200L, 200L, 3_000L, 2_000L), sleepLog)
        assertEquals(1, beatsPosted)
        assertEquals(0, AppErrorLog.count(dir))
    }

    @Test
    fun staleBeatFromPreviousCycleDoesNotSatisfyNextCycleAndStallDumpsOnce() {
        val dir = tmp.newFolder()
        var nowMs = 0L
        var awake = true
        val postedBeats = mutableListOf<Runnable>()
        var step = 0

        val watchdog = MainThreadWatchdog(
            context = RuntimeEnvironment.getApplication(),
            checkIntervalMs = 2_000L,
            stallThresholdMs = 1_000L,
            isPowerAwake = { awake },
            accOnGraceMs = 0L,
            uptimeMs = { nowMs },
            sleepMs = { ms ->
                nowMs += ms
                step++
                when (step) {
                    1 -> {
                        // Cycle 1 stalls during ACC_OFF transition without dumping.
                        awake = false
                        false
                    }
                    2 -> {
                        // ACC_ON resumes; old beat from cycle 1 runs late.
                        awake = true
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
}
