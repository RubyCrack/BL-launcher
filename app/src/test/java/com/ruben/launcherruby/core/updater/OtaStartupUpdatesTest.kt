package com.ruben.launcherruby.core.updater

import android.app.Application
import android.content.Context
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaStartupUpdatesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val state = OtaUpdater.state as MutableStateFlow<OtaState>
    private val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)
    private val available get() = OtaState(OtaState.Phase.AVAILABLE, release = release)

    @Before fun setup() {
        mockkObject(OtaUpdater, OtaUpdateNotifications)
        prefs.edit().clear().commit()
        state.value = OtaState()
        every { OtaUpdater.state } returns state
        every { OtaUpdater.channel } returns OtaChannel.STABLE
        every { OtaUpdater.selectChannel(any()) } returns true
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { available.also { state.value = it } }
        every { OtaUpdater.startDownload(any(), any()) } just Runs
        every { OtaUpdateNotifications.showStatus(any(), any(), any()) } just Runs
    }

    @After fun teardown() {
        unmockkObject(OtaUpdater, OtaUpdateNotifications)
        OtaUpdater.clearPendingDownload(release.sha256)
        state.value = OtaState()
        prefs.edit().clear().commit()
    }

    private fun enable() { prefs.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, true).commit() }

    @Test fun queuedCheckDoesNotRunAfterAccOffAndWake() = runTest {
        enable()
        val power = MutableStateFlow(McuState())
        OtaStartupUpdates(this, power).start(context)
        power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, awake = false)
        power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, awake = true)
        runCurrent()

        coVerify(exactly = 0) { OtaUpdater.check(any(), any()) }
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun disablingAutomaticUpdatesBeforeDispatchSkipsNetworkCheck() = runTest {
        enable()
        OtaStartupUpdates(this, MutableStateFlow(McuState())).start(context)
        prefs.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, false).commit()
        runCurrent()

        coVerify(exactly = 0) { OtaUpdater.check(any(), any()) }
    }

    @Test fun disabledOpportunityIsConsumedAndEnablingWaitsForNextProcess() = runTest {
        val startup = OtaStartupUpdates(this)
        startup.start(context)
        enable()
        startup.start(context)
        runCurrent()
        coVerify(exactly = 0) { OtaUpdater.check(any(), any()) }
        OtaStartupUpdates(this).start(context)
        runCurrent()
        coVerify(exactly = 1) { OtaUpdater.check(any(), OtaChannel.STABLE) }
    }

    @Test fun repeatedHomeStartsCheckAndReserveDownloadOnlyOnce() = runTest {
        enable()
        val startup = OtaStartupUpdates(this)
        repeat(5) { startup.start(context) }
        runCurrent()
        coVerify(exactly = 1) { OtaUpdater.check(any(), any()) }
        verify(exactly = 1) { OtaUpdater.startDownload(any(), any()) }
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), match { it.phase == OtaState.Phase.AVAILABLE }, any()) }
    }

    @Test fun manualOperationAlreadyPresentIsLeftAlone() = runTest {
        enable()
        for (phase in listOf(OtaState.Phase.AVAILABLE, OtaState.Phase.PAUSED, OtaState.Phase.DOWNLOADING, OtaState.Phase.READY)) {
            state.value = OtaState(phase, release = release)
            OtaStartupUpdates(this).start(context)
        }
        runCurrent()
        coVerify(exactly = 0) { OtaUpdater.check(any(), any()) }
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun preferenceAndManualStateChangesDiscardLateAutomaticResult() = runTest {
        enable()
        val gate = CompletableDeferred<OtaState?>()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { gate.await() }
        OtaStartupUpdates(this).start(context)
        runCurrent()
        val result = available
        state.value = result
        prefs.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, false).commit()
        gate.complete(result)
        runCurrent()
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun manuallyPausedReleaseCannotBeResumedByLateResult() = runTest {
        enable()
        val gate = CompletableDeferred<OtaState?>()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { gate.await() }
        OtaStartupUpdates(this).start(context)
        runCurrent()
        val result = available
        state.value = result.copy(phase = OtaState.Phase.PAUSED)
        gate.complete(result)
        runCurrent()
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun changedChannelDiscardsLateResult() = runTest {
        enable()
        val gate = CompletableDeferred<OtaState?>()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { gate.await() }
        OtaStartupUpdates(this).start(context)
        runCurrent()
        val result = available
        state.value = result
        prefs.edit().putString(Prefs.Key.OTA_CHANNEL, "beta").commit()
        gate.complete(result)
        runCurrent()
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun failedCheckDoesNotLoopOrStartDownload() = runTest {
        enable()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { OtaState(OtaState.Phase.ERROR).also { state.value = it } }
        val startup = OtaStartupUpdates(this)
        startup.start(context)
        runCurrent()
        startup.start(context)
        runCurrent()
        coVerify(exactly = 1) { OtaUpdater.check(any(), any()) }
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun verifiedCachedResultNotifiesReadyWithoutDownloadingAgain() = runTest {
        enable()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { OtaState(OtaState.Phase.READY, release = release).also { state.value = it } }
        OtaStartupUpdates(this).start(context)
        runCurrent()
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), match { it.phase == OtaState.Phase.READY }, any()) }
    }

    @Test fun rejectedServiceStartNotifiesRetryWithoutAnotherAttempt() = runTest {
        enable()
        every { OtaUpdater.startDownload(any(), any()) } answers { state.value = available.copy(phase = OtaState.Phase.ERROR) }
        val startup = OtaStartupUpdates(this)
        startup.start(context)
        runCurrent()
        startup.start(context)
        runCurrent()
        verify(exactly = 1) { OtaUpdater.startDownload(any(), any()) }
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), match { it.phase == OtaState.Phase.ERROR }, any()) }
    }

    @Test fun accOffDuringCheckLeavesUpdateAvailableWithoutReservingEvenAfterWake() = runTest {
        enable()
        val power = MutableStateFlow(McuState())
        val gate = CompletableDeferred<Unit>()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers {
            state.value = OtaState(OtaState.Phase.CHECKING)
            gate.await()
            available.also { state.value = it }
        }
        every { OtaUpdater.startDownload(any(), any()) } answers { callOriginal() }

        OtaStartupUpdates(this, power).start(context)
        runCurrent()
        assertEquals(OtaState.Phase.CHECKING, state.value.phase)

        power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, awake = false)
        OtaUpdater.pauseActiveDownload()
        power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, awake = true)
        gate.complete(Unit)
        runCurrent()

        assertEquals(available, state.value)
        assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        assertNull(shadowOf(context).nextStartedService)
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), available, any()) }
    }

    @Test fun accOffAfterPublishingAvailabilityBlocksReservation() = runTest {
        enable()
        val power = MutableStateFlow(McuState())
        every { OtaUpdateNotifications.showStatus(any(), available, any()) } answers {
            power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, awake = false)
            OtaUpdater.pauseActiveDownload()
        }
        every { OtaUpdater.startDownload(any(), any()) } answers { callOriginal() }

        OtaStartupUpdates(this, power).start(context)
        runCurrent()

        assertEquals(available, state.value)
        assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        assertNull(shadowOf(context).nextStartedService)
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), available, any()) }
    }
    @Test fun startupDoesNotReserveAnAvailableReleaseFromALaterCheck() = runTest {
        enable()
        val newer = available.copy(message = "Resultado de otra comprobación")
        every { OtaUpdateNotifications.showStatus(any(), available, any()) } answers { state.value = newer }
        every { OtaUpdater.startDownload(any(), any()) } answers { callOriginal() }

        OtaStartupUpdates(this, MutableStateFlow(McuState())).start(context)
        runCurrent()

        assertEquals(newer, state.value)
        assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        assertNull(shadowOf(context).nextStartedService)
    }

    @Test fun startupStatusBecomesInvalidWhenItsResultIsReplaced() = runTest {
        enable()
        lateinit var isCurrent: () -> Boolean
        every { OtaUpdateNotifications.showStatus(any(), available, any()) } answers { isCurrent = thirdArg() }

        OtaStartupUpdates(this, MutableStateFlow(McuState())).start(context)
        runCurrent()
        assertTrue(isCurrent())

        state.value = state.value.copy(phase = OtaState.Phase.DOWNLOADING)
        assertFalse(isCurrent())
    }

    @Test fun startupFailureRecoversLocalApkEvenWhenNoObserverSawChecking() = runTest {
        enable()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers {
            state.value = OtaState(OtaState.Phase.CHECKING)
            prefs.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, false).commit()
            OtaState(message = "Sin conexión").also { state.value = it }
        }
        val recovered = available.copy(phase = OtaState.Phase.PAUSED, progress = 42)
        coEvery { OtaUpdater.restoreVerifiedApk(any()) } coAnswers { state.value = recovered }

        OtaStartupUpdates(this, MutableStateFlow(McuState())).start(context)
        runCurrent()

        assertEquals(recovered, state.value)
        coVerify(exactly = 1) { OtaUpdater.restoreVerifiedApk(context) }
        verify(exactly = 0) { OtaUpdater.startDownload(any(), any()) }
    }

    @Test fun manualDownloadAndResumeCannotReserveUntilAccOn() {
        mockkObject(JancarMcuEventMonitor)
        val power = MutableStateFlow(McuState(accActive = false))
        every { JancarMcuEventMonitor.state } returns power
        every { OtaUpdater.startDownload(any(), any()) } answers { callOriginal() }
        try {
            for (phase in listOf(OtaState.Phase.AVAILABLE, OtaState.Phase.PAUSED, OtaState.Phase.ERROR)) {
                val before = available.copy(phase = phase)
                state.value = before
                OtaUpdater.startDownload(context)
                assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
                assertEquals(before, state.value)
                assertNull(shadowOf(context).nextStartedService)
            }
            power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, awake = true)
            OtaUpdater.startDownload(context)
            assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
            assertNotNull(shadowOf(context).nextStartedService)
        } finally {
            unmockkObject(JancarMcuEventMonitor)
        }
    }

}
