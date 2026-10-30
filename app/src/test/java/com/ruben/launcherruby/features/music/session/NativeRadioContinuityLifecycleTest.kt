package com.ruben.launcherruby.features.music.session

import android.app.Application
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NativeRadioContinuityLifecycleTest {
    @Test fun aQuickReturnToHomeKeepsTheBoundedRetry() = scenario(changeSource = false)
    @Test fun anotherSourceCancelsTheDelayedRetry() = scenario(changeSource = true)

    private fun scenario(changeSource: Boolean) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = MutableStateFlow(1)
        var attempts = 0
        val coordinator = MusicNativeSourceCoordinator(
            scopeProvider = { backgroundScope }, isCurrentGeneration = { true }, mediaSource = source,
            mediaMetadata = { MutableStateFlow(JancarMediaSourceClient.MediaMetadataSnapshot()) },
            radioSnapshot = MutableStateFlow(JancarRadioClient.RadioSnapshot(freqRaw = 100_300)),
            bluetoothSnapshot = MutableStateFlow(JancarBluetoothClient.BtSnapshot()),
            isRadioSource = { it == 1 }, isNoMediaSource = { it == 0 }, isBluetoothMusicSource = { it == 2 },
            isNativeRadioPackage = { it == "com.jancar.radio" }, onStateRefreshRequested = {},
            onNativeRadioReady = {}, onNativeRadioContinuityRequired = { _, _ -> attempts++; false },
            onDiagnostic = {}, nowMs = { 1_000L + testScheduler.currentTime }
        )
        try {
            NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", true, "test", 1_000L)
            coordinator.start(1L)
            coordinator.onHomeForegroundChanged(true)
            runCurrent()
            source.value = 0
            runCurrent()
            assertEquals(1, attempts)
            if (changeSource) {
                source.value = 2
                runCurrent()
                source.value = 0
                runCurrent()
                advanceTimeBy(1_000L)
                runCurrent()
                assertEquals(1, attempts)
            } else {
                coordinator.onHomeForegroundChanged(false)
                runCurrent()
                advanceTimeBy(100L)
                coordinator.onHomeForegroundChanged(true)
                runCurrent()
                advanceTimeBy(399L)
                runCurrent()
                assertEquals(1, attempts)
                advanceTimeBy(1L)
                runCurrent()
                assertEquals(2, attempts)
                advanceTimeBy(2_000L)
                runCurrent()
                assertEquals(2, attempts)
            }
        } finally {
            coordinator.stop()
            NativeRadioContinuityProcess.recordLaunch("other.app", true, "test", 4_000L)
            Dispatchers.resetMain()
        }
    }
}
