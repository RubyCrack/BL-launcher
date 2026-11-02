package com.ruben.launcherruby.core.updater

import android.app.Application
import android.content.Context
import com.ruben.launcherruby.core.prefs.Prefs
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
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaStartupUpdatesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(OtaState())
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
        every { OtaUpdater.startDownload(any()) } just Runs
        every { OtaUpdateNotifications.showStatus(any(), any()) } just Runs
    }

    @After fun teardown() {
        unmockkObject(OtaUpdater, OtaUpdateNotifications)
        prefs.edit().clear().commit()
    }

    private fun enable() { prefs.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, true).commit() }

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
        verify(exactly = 1) { OtaUpdater.startDownload(any()) }
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), match { it.phase == OtaState.Phase.AVAILABLE }) }
    }

    @Test fun manualOperationAlreadyPresentIsLeftAlone() = runTest {
        enable()
        for (phase in listOf(OtaState.Phase.AVAILABLE, OtaState.Phase.PAUSED, OtaState.Phase.DOWNLOADING, OtaState.Phase.READY)) {
            state.value = OtaState(phase, release = release)
            OtaStartupUpdates(this).start(context)
        }
        runCurrent()
        coVerify(exactly = 0) { OtaUpdater.check(any(), any()) }
        verify(exactly = 0) { OtaUpdater.startDownload(any()) }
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
        verify(exactly = 0) { OtaUpdater.startDownload(any()) }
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
        verify(exactly = 0) { OtaUpdater.startDownload(any()) }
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
        verify(exactly = 0) { OtaUpdater.startDownload(any()) }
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
        verify(exactly = 0) { OtaUpdater.startDownload(any()) }
    }

    @Test fun verifiedCachedResultNotifiesReadyWithoutDownloadingAgain() = runTest {
        enable()
        coEvery { OtaUpdater.check(any(), any()) } coAnswers { OtaState(OtaState.Phase.READY, release = release).also { state.value = it } }
        OtaStartupUpdates(this).start(context)
        runCurrent()
        verify(exactly = 0) { OtaUpdater.startDownload(any()) }
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), match { it.phase == OtaState.Phase.READY }) }
    }

    @Test fun rejectedServiceStartNotifiesRetryWithoutAnotherAttempt() = runTest {
        enable()
        every { OtaUpdater.startDownload(any()) } answers { state.value = available.copy(phase = OtaState.Phase.ERROR) }
        val startup = OtaStartupUpdates(this)
        startup.start(context)
        runCurrent()
        startup.start(context)
        runCurrent()
        verify(exactly = 1) { OtaUpdater.startDownload(any()) }
        verify(exactly = 1) { OtaUpdateNotifications.showStatus(any(), match { it.phase == OtaState.Phase.ERROR }) }
    }
}
