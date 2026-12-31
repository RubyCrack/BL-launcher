package com.ruben.launcherruby.features.music.session

import android.app.Application
import com.ruben.launcherruby.features.music.MusicAppLaunchCoordinator
import com.ruben.launcherruby.features.music.MusicAppLaunchMode
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    @Test fun callCancelsFmRetryBeforeCollectorAndHangupDoesNotRearmIt() = scenario(changeSource = false, call = true)

    @Test fun disconnectedNoneNeedsFreshConfirmationAndManualChoiceCancelsRetry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = MutableStateFlow(1)
        val power = MutableStateFlow(McuState(powerRevision = 7L))
        val sample = MutableStateFlow(JancarMediaSourceClient.MediaSourceSnapshot(
            source = 1, lastSampleAtMs = 1_000L, powerRevision = 7L
        ))
        var attempts = 0
        val coordinator = MusicNativeSourceCoordinator(
            scopeProvider = { backgroundScope }, isCurrentGeneration = { true },
            mediaSource = source, sourceSnapshot = sample, powerState = power,
            mediaMetadata = { MutableStateFlow(JancarMediaSourceClient.MediaMetadataSnapshot()) },
            radioSnapshot = MutableStateFlow(JancarRadioClient.RadioSnapshot(freqRaw = 100_300)),
            bluetoothSnapshot = MutableStateFlow(JancarBluetoothClient.BtSnapshot()),
            isRadioSource = { it == 1 }, isNoMediaSource = { it == -1 }, isBluetoothMusicSource = { it == 7 },
            isNativeRadioPackage = { it == "com.jancar.radio" }, onStateRefreshRequested = {},
            onNativeRadioReady = {}, onNativeRadioContinuityRequired = { _, _ -> attempts++; false },
            onDiagnostic = {}, nowMs = { 10_000L + testScheduler.currentTime }
        )
        try {
            coordinator.start(1L)
            coordinator.onHomeForegroundChanged(true)
            runCurrent()
            coordinator.recordNativeRadioLaunch("com.jancar.radio", 10_000L)
            sample.value = sample.value.copy(lastSampleAtMs = 10_000L)
            runCurrent()
            sample.value = sample.value.copy(source = -1, powerRevision = null)
            source.value = -1
            runCurrent()
            assertEquals(0, attempts)
            sample.value = sample.value.copy(powerRevision = 6L)
            runCurrent()
            assertEquals(0, attempts)
            sample.value = sample.value.copy(powerRevision = 7L, lastSampleAtMs = 1_000L)
            runCurrent()
            assertEquals(0, attempts)
            sample.value = sample.value.copy(lastSampleAtMs = 10_000L)
            runCurrent()
            assertEquals(1, attempts)
            val launcher = MusicAppLaunchCoordinator(
                selectPackage = {}, launchPackage = { true }, armAutoResume = { error("manual launch") },
                cancelAutoResume = {}, onManualLaunch = { coordinator.recordNativeRadioLaunch(it, 10_001L) }
            )
            launcher.launch("com.spotify.music", MusicAppLaunchMode.MANUAL_OPEN)
            advanceTimeBy(2_000L)
            coordinator.onHomeForegroundChanged(true)
            runCurrent()
            assertEquals(1, attempts)
        } finally {
            coordinator.stop()
            NativeRadioContinuityProcess.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun returningAfterCancellingBeforeLaunchStillRecoversRadio() = runTest {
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
            coordinator.start(1L)
            coordinator.onHomeForegroundChanged(true)
            runCurrent()
            coordinator.recordNativeRadioLaunch("com.jancar.radio", 1_000L)
            source.value = 0
            coordinator.onHomeForegroundChanged(true)
            coordinator.onHomeForegroundChanged(false)
            runCurrent()
            assertEquals(0, attempts)
            coordinator.onHomeForegroundChanged(true)
            runCurrent()
            assertEquals(1, attempts)
        } finally {
            coordinator.stop()
            NativeRadioContinuityProcess.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun powerOffAndConflatedWakeRetireOldRadioAndPlaybackRequests() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = MutableStateFlow(1)
        val power = MutableStateFlow(McuState())
        var attempts = 0
        var invalidations = 0
        val coordinator = MusicNativeSourceCoordinator(
            scopeProvider = { backgroundScope }, isCurrentGeneration = { true }, mediaSource = source,
            mediaMetadata = { MutableStateFlow(JancarMediaSourceClient.MediaMetadataSnapshot()) },
            radioSnapshot = MutableStateFlow(JancarRadioClient.RadioSnapshot(freqRaw = 100_300)),
            bluetoothSnapshot = MutableStateFlow(JancarBluetoothClient.BtSnapshot()),
            isRadioSource = { it == 1 }, isNoMediaSource = { it == 0 }, isBluetoothMusicSource = { it == 2 },
            isNativeRadioPackage = { it == "com.jancar.radio" }, onStateRefreshRequested = {},
            onNativeRadioReady = {}, onNativeRadioContinuityRequired = { _, _ -> attempts++; false },
            onDiagnostic = {}, nowMs = { 1_000L + testScheduler.currentTime },
            powerState = power, onPowerSessionInvalidated = { invalidations++ }
        )
        try {
            coordinator.start(1L)
            coordinator.onHomeForegroundChanged(true)
            runCurrent()
            coordinator.recordNativeRadioLaunch("com.jancar.radio", 1_000L)
            source.value = 0
            runCurrent()
            assertEquals(1, attempts)
            power.value = McuState(powerAwake = false, powerRevision = 1)
            runCurrent()
            advanceTimeBy(2_000L); runCurrent()
            assertEquals(1, attempts)
            assertEquals(null, coordinator.powerSessionRevision())
            power.value = McuState(powerRevision = 1)
            runCurrent()
            advanceTimeBy(2_000L); runCurrent()
            assertEquals(1, attempts)
            assertEquals(1, invalidations)
            NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", true, "test", 5_000L)
            source.value = 1; runCurrent()
            source.value = 0
            power.value = McuState(powerAwake = false, powerRevision = 2)
            power.value = McuState(powerRevision = 2)
            // Validate synchronously before either collector can observe the conflated wake.
            assertEquals(2L, coordinator.powerSessionRevision())
            runCurrent(); advanceTimeBy(2_000L); runCurrent()
            assertEquals(1, attempts)
            assertEquals(2, invalidations)
            coordinator.recordNativeRadioLaunch("com.jancar.radio", 7_000L)
            source.value = 1; runCurrent()
            source.value = 0; runCurrent()
            assertEquals(2, attempts)
        } finally {
            coordinator.stop()
            NativeRadioContinuityProcess.recordLaunch("other.app", true, "test", 10_000L)
            Dispatchers.resetMain()
        }
    }

    @Test fun processAuthorizationCannotSurviveAPowerRevisionWithoutCollectors() {
        val monitor = com.ruben.launcherruby.utils.JancarMcuEventMonitor
        @Suppress("UNCHECKED_CAST")
        val power = monitor.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(monitor) as MutableStateFlow<McuState>
        val original = power.value
        try {
            power.value = McuState(powerRevision = 100)
            assertEquals(true, NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", true, "test", 1_000L))
            NativeRadioContinuityProcess.evaluate(true, true, false, 1_001L)
            power.value = McuState(powerAwake = false, powerRevision = 101)
            assertEquals(null, NativeRadioContinuityProcess.evaluate(true, false, true, 1_002L))
            assertEquals(false, NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", true, "test", 1_003L))
            power.value = McuState(powerRevision = 101)
            assertEquals(null, NativeRadioContinuityProcess.evaluate(true, false, true, 1_004L))
            assertEquals(true, NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", true, "test", 1_005L))
            NativeRadioContinuityProcess.evaluate(true, true, false, 1_006L)
            org.junit.Assert.assertNotNull(NativeRadioContinuityProcess.evaluate(true, false, true, 1_007L))
        } finally {
            NativeRadioContinuityProcess.clear()
            power.value = original
        }
    }

    @Test fun onlySuccessfulNativeLaunchArmsAndAnotherAppCancelsProcessContinuity() {
        try {
            assertFalse(NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", launched = false, route = "test", nowMs = 1_000L))
            assertFalse(NativeRadioContinuityProcess.recordLaunch("com.spotify.music", launched = true, route = "test", nowMs = 2_000L))

            assertTrue(NativeRadioContinuityProcess.recordLaunch("com.jancar.radio", launched = true, route = "test", nowMs = 3_000L))
            assertNull(NativeRadioContinuityProcess.evaluate(false, true, false, 4_000L))
            assertFalse(NativeRadioContinuityProcess.recordLaunch("com.spotify.music", launched = true, route = "test", nowMs = 4_500L))
            assertNull(NativeRadioContinuityProcess.evaluate(true, false, true, 5_000L))
        } finally {
            NativeRadioContinuityProcess.clear()
        }
    }

    private fun scenario(changeSource: Boolean, call: Boolean = false) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = MutableStateFlow(1)
        val bluetooth = MutableStateFlow(JancarBluetoothClient.BtSnapshot())
        var attempts = 0
        val coordinator = MusicNativeSourceCoordinator(
            scopeProvider = { backgroundScope }, isCurrentGeneration = { true }, mediaSource = source,
            mediaMetadata = { MutableStateFlow(JancarMediaSourceClient.MediaMetadataSnapshot()) },
            radioSnapshot = MutableStateFlow(JancarRadioClient.RadioSnapshot(freqRaw = 100_300)),
            bluetoothSnapshot = bluetooth,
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
            if (call) {
                bluetooth.value = bluetooth.value.copy(callStatus = 1)
                // Check the live state before the Bluetooth collector receives this event.
                coordinator.onHomeForegroundChanged(true)
                runCurrent()
                advanceTimeBy(1_000L); runCurrent()
                assertEquals(1, attempts)
                bluetooth.value = bluetooth.value.copy(callStatus = 0)
                runCurrent()
                coordinator.onHomeForegroundChanged(true)
                advanceTimeBy(1_000L); runCurrent()
                assertEquals(1, attempts)
                coordinator.recordNativeRadioLaunch("com.jancar.radio", 1_000L + testScheduler.currentTime)
                source.value = 1; runCurrent()
                source.value = 0; runCurrent()
                assertEquals(2, attempts)
            } else if (changeSource) {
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
