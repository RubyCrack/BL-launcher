package com.ruben.launcherruby.core.updater

import android.content.ContextWrapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test

class OtaDownloadReservationTest {
    private val release = OtaRelease(99, "3.9.0", "", "https://github.com/update.apk", 100, "a".repeat(64), false)
    @Suppress("UNCHECKED_CAST")
    private val state = OtaUpdater::class.java.getDeclaredField("mutableState").apply {
        isAccessible = true
    }.get(null) as MutableStateFlow<OtaState>

    @Before fun setUp() {
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
    }

    @After fun tearDown() {
        OtaUpdater.reportDownloadFailure(release.sha256, "test cleanup")
        state.value = OtaState()
        OtaUpdater.selectChannel(OtaChannel.STABLE)
    }

    @Test fun reservationBlocksDuplicateStartAndChannelChangeBeforeServiceRuns() {
        var starts = 0
        OtaUpdater.requestDownload { assertEquals(release, it); starts++ }
        OtaUpdater.requestDownload { starts++ }
        assertEquals(1, starts)
        assertFalse(OtaUpdater.selectChannel(OtaChannel.BETA))
        assertEquals(release, state.value.release)
    }

    @Test fun checkCannotReplaceReservedReleaseBeforeServiceRuns() = runTest {
        val context = ContextWrapper(null)
        OtaUpdater.requestDownload { }
        val reserved = state.value
        OtaUpdater.check(context) // Must return before touching Context or starting network I/O.
        assertEquals(reserved, state.value)
    }

    @Test fun pauseBeforeWorkerStartsReleasesReservationAndAllowsOneResume() {
        OtaUpdater.requestDownload { }
        OtaUpdater.pauseActiveDownload()
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        var resumes = 0
        OtaUpdater.requestDownload { resumes++ }
        OtaUpdater.requestDownload { resumes++ }
        assertEquals(1, resumes)
    }

    @Test fun failedServiceStartReleasesReservationAndRetainsReleaseForRetry() {
        OtaUpdater.requestDownload { error("service unavailable") }
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertEquals(release, state.value.release)
        var retries = 0
        OtaUpdater.requestDownload { retries++ }
        assertEquals(1, retries)
    }

    @Test fun pausedAndFailedDownloadsCanReserveOneResume() {
        for (phase in listOf(OtaState.Phase.PAUSED, OtaState.Phase.ERROR)) {
            state.value = OtaState(phase, release = release)
            var starts = 0
            OtaUpdater.requestDownload { starts++ }
            OtaUpdater.requestDownload { starts++ }
            assertEquals(1, starts)
            // The service uses this phase to queue resume while the old job is closing.
            assertEquals(phase, state.value.phase)
            OtaUpdater.reportDownloadFailure(release.sha256, "close")
        }
    }

    @Test fun failedServiceStartWithConcurrentStateChangeStillReleasesReservation() {
        OtaUpdater.requestDownload {
            state.value = OtaState(OtaState.Phase.PAUSED, release = release)
            error("service rejected")
        }
        assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        var retried = 0
        OtaUpdater.requestDownload { retried++ }
        assertEquals(1, retried)
    }

    @Test fun failedOldStartDoesNotReleaseNewReservationForSameRelease() {
        OtaUpdater.requestDownload {
            OtaUpdater.pauseActiveDownload()
            OtaUpdater.requestDownload { }
            throw IllegalStateException("old start failed")
        }
        assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
    }

    @Test fun retriesOfSameReleaseHaveDistinctGenerations() {
        val generations = mutableListOf<Long>()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        OtaUpdater.pauseActiveDownload()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        assertEquals(2, generations.size)
        assertNotEquals(generations[0], generations[1])
    }

    @Test fun supersededAttemptCannotActOnTheNewReservation() {
        val generations = mutableListOf<Long>()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        OtaUpdater.pauseActiveDownload()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        var actions = 0
        OtaUpdater.withCurrentDownload(release.sha256, generations[0]) { actions++ }
        assertEquals(0, actions)
        OtaUpdater.withCurrentDownload(release.sha256, generations[1]) { actions++ }
        assertEquals(1, actions)
    }
    @Test fun obsoleteAttemptCannotPauseFailOrClearNewReservation() {
        val generations = mutableListOf<Long>()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        OtaUpdater.pauseActiveDownload()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        OtaUpdater.pauseActiveDownload(release.sha256, generations[0])
        OtaUpdater.reportDownloadFailure(release.sha256, generations[0], "old failure")
        OtaUpdater.clearPendingDownload(release.sha256, generations[0])
        assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
    }

}
