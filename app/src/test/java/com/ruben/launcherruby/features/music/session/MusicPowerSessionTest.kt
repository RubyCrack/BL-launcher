package com.ruben.launcherruby.features.music.session

import android.app.Application
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MusicPowerSessionTest {
    @Test fun twentySleepWakeCyclesDiscardPendingPlaybackAndAllowANewChoice() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val power = MutableStateFlow(McuState())
        var sessionAvailable = false
        var plays = 0
        var invalidations = 0
        val decisions = MusicAutoResumeController(MusicAutoResumeCoordinator(30_000L, 3_000L, 5),
            { testScheduler.currentTime }, { null }, {}, {}, 60_000L)
        val wait = MusicAutoResumeWaitController(decisions, { backgroundScope }, {
            if (sessionAvailable) MusicAutoResumeSession("spotify", false, true, false) { plays++ } else null
        })
        val native = MusicNativeSourceCoordinator(
            scopeProvider = { backgroundScope }, isCurrentGeneration = { true },
            mediaSource = MutableStateFlow(0),
            mediaMetadata = { MutableStateFlow(JancarMediaSourceClient.MediaMetadataSnapshot()) },
            radioSnapshot = MutableStateFlow(JancarRadioClient.RadioSnapshot()),
            bluetoothSnapshot = MutableStateFlow(JancarBluetoothClient.BtSnapshot()),
            isRadioSource = { it == 1 }, isNoMediaSource = { it == 0 }, isBluetoothMusicSource = { it == 2 },
            isNativeRadioPackage = { false }, onStateRefreshRequested = {}, onNativeRadioReady = {},
            onNativeRadioContinuityRequired = { _, _ -> fail("No radio request expected"); false },
            onDiagnostic = {}, powerState = power,
            onPowerSessionInvalidated = { invalidations++; wait.clear() }
        )
        try {
            native.start(1L)
            runCurrent()
            repeat(20) { index ->
                sessionAvailable = false
                decisions.mark("spotify")
                wait.ensureRunning()
                runCurrent()
                assertTrue(decisions.hasPendingRequests())
                val revision = index + 1L
                power.value = McuState(powerAwake = false, powerRevision = revision)
                if (index % 2 == 0) runCurrent()
                power.value = McuState(powerRevision = revision)
                native.powerSessionRevision()
                sessionAvailable = true
                runCurrent(); advanceTimeBy(1_000L); runCurrent()
                assertEquals(0, plays)
                assertFalse(decisions.hasPendingRequests())
            }
            assertEquals(20, invalidations)
            decisions.mark("spotify")
            wait.ensureRunning()
            runCurrent()
            assertEquals(1, plays)
        } finally {
            wait.clear()
            native.stop()
            NativeRadioContinuityProcess.clear()
            Dispatchers.resetMain()
        }
    }
}
