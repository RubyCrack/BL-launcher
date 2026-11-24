package com.ruben.launcherruby.ui.home.startup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class StartupAppSequenceTest {
    private class Fixture {
        var now = 0L
        var current = true
        var foreground = true
        var staysInApp: Boolean? = true
        var resume = false
        var playing = false
        var completed = 0
        var foregroundQueries = 0
        val opened = mutableListOf<Pair<String, Long>>()
        val waits = mutableListOf<Long>()
        var onWait: () -> Unit = {}
        val sequence = StartupAppSequence(
            canRun = { current }, isHomeForeground = { foreground },
            stillInApp = { foregroundQueries++; staysInApp },
            isAlreadyPlaying = { false }, tryResumeInBackground = { resume && it == "music" },
            isPlaybackActive = { playing },
            openPackage = { pkg -> opened += pkg to now; foreground = false; true },
            nowMs = { now }, epochMs = { now }, wait = { waits += it; now += it; onWait() }
        )
        suspend fun run(vararg packages: String) = sequence.run(packages.toList()) { completed++ }
    }

    @Test fun secondAppFinishesBeforeTheSequenceCanScheduleItsReturn() = runTest {
        val f = Fixture()
        val target = f.run("music", "maps")
        assertEquals(listOf("music" to 0L, "maps" to 12_000L), f.opened)
        assertEquals(AutoLaunchTarget("maps", 12_000L), target)
        assertEquals(2, f.completed)
    }

    @Test fun singleAppDoesNotNeedSecondLaunchUsageAccessOrTwelveSecondTimer() = runTest {
        val f = Fixture().apply { staysInApp = false }
        assertEquals(AutoLaunchTarget("maps", 0L), f.run("maps"))
        assertEquals(0, f.foregroundQueries)
        assertTrue(f.waits.isEmpty())
    }

    @Test fun unknownForegroundKeepsFirstReturnTargetWithoutOpeningTheSecondApp() = runTest {
        val f = Fixture().apply { staysInApp = null }
        assertEquals(AutoLaunchTarget("music", 0L), f.run("music", "maps"))
        assertEquals(listOf("music" to 0L), f.opened)
        assertEquals(1, f.completed)
    }

    @Test fun unknownForegroundDuringPlaybackConfirmationKeepsFirstReturnTarget() = runTest {
        val f = Fixture().apply { resume = true; onWait = { if (now >= 15_000L) staysInApp = null } }
        assertEquals(AutoLaunchTarget("maps", 0L), f.run("maps", "music"))
        assertEquals(listOf("maps" to 0L), f.opened)
        assertEquals(1, f.completed)
    }

    @Test fun failedBackgroundPlayIsConfirmedBeforeOpeningAndKeepsSecondAppTiming() = runTest {
        val f = Fixture().apply { resume = true }
        assertEquals(AutoLaunchTarget("maps", 12_000L), f.run("music", "maps"))
        assertEquals(listOf(3_000L, 9_000L), f.waits)
        assertEquals(listOf("music" to 3_000L, "maps" to 12_000L), f.opened)
    }

    @Test fun confirmedBackgroundPlaybackDoesNotOpenMusicOrReturnByItself() = runTest {
        val f = Fixture().apply { resume = true; playing = true }
        assertNull(f.run("music"))
        assertTrue(f.opened.isEmpty())
        assertEquals(1, f.completed)
    }

    @Test fun secondBackgroundPlaybackKeepsTheFirstAppAsReturnTarget() = runTest {
        val f = Fixture().apply { resume = true; playing = true }
        assertEquals(AutoLaunchTarget("maps", 0L), f.run("maps", "music"))
        assertEquals(listOf("maps" to 0L), f.opened)
        assertEquals(2, f.completed)
    }

    @Test fun failedSecondBackgroundPlaybackCanOpenMusicWhileTheFirstAppRemainsVisible() = runTest {
        val f = Fixture().apply { resume = true }
        assertEquals(AutoLaunchTarget("music", 15_000L), f.run("maps", "music"))
        assertEquals(listOf("maps" to 0L, "music" to 15_000L), f.opened)
    }

    @Test fun leavingTheFirstAppDuringBackgroundConfirmationPreventsSecondOpeningAndReturn() = runTest {
        val f = Fixture().apply { resume = true; onWait = { if (now >= 15_000L) staysInApp = false } }
        assertNull(f.run("maps", "music"))
        assertEquals(listOf("maps" to 0L), f.opened)
    }

    @Test fun disablingOrChangingThePlanWhileWaitingStopsTheSecondAppAndReturn() = runTest {
        val f = Fixture().apply { onWait = { current = false } }
        assertNull(f.run("music", "maps"))
        assertEquals(listOf("music" to 0L), f.opened)
    }

    @Test fun interveningExternalAppPreventsSecondOpeningAndReturn() = runTest {
        val f = Fixture().apply { staysInApp = false }
        assertNull(f.run("music", "maps"))
        assertEquals(listOf("music" to 0L), f.opened)
    }

    @Test fun userReturningHomeCancelsTheWholeSuspendedSequence() = runTest {
        val waiting = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val opened = mutableListOf<String>()
        var completed = 0
        val sequence = StartupAppSequence(
            { true }, { true }, { true }, { false }, { false }, { false },
            { opened += it; true }, nowMs = { 0L }, wait = { waiting.complete(Unit); release.await() }
        )
        val job = async { sequence.run(listOf("music", "maps")) { completed++ } }
        waiting.await()
        assertEquals(1, completed)
        job.cancel()
        job.join()
        assertEquals(listOf("music"), opened)
        assertEquals(1, completed)
        assertTrue(job.isCancelled)
    }

    @Test fun slowHeadUnitTimingConstantsArePreserved() {
        assertEquals(12_000L, StartupAppSequence.BETWEEN_APPS_DELAY_MS)
        assertEquals(3_000L, StartupAppSequence.AUTO_RESUME_CONFIRM_DELAY_MS)
    }
}
