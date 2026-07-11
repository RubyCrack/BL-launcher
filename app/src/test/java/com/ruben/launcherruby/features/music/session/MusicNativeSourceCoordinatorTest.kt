package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicNativeSourceCoordinatorTest {

    @Test
    fun bluetoothEvent_refreshesOnlyWhenBluetoothSourceIsActive() {
        val callbacks = RecordingCallbacks()
        val coordinator = coordinator(callbacks, source = BLUETOOTH_SOURCE)

        coordinator.onBluetoothSnapshotChanged(generation = 1L)

        assertEquals(1, callbacks.refreshRequests)
    }

    @Test
    fun staleGeneration_doesNotDeliverSourceCallbacks() {
        val callbacks = RecordingCallbacks()
        val coordinator = coordinator(callbacks, isCurrentGeneration = { false })

        coordinator.onMediaSourceChanged(generation = 1L, source = RADIO_SOURCE)

        assertEquals(0, callbacks.refreshRequests)
        assertEquals(0, callbacks.continuityRequests)
    }

    @Test
    fun radioReadiness_deliversPackageToAutoResumeCallback() {
        val callbacks = RecordingCallbacks()
        val coordinator = coordinator(callbacks, source = RADIO_SOURCE)

        coordinator.armNativeRadioAutoReturn("com.jancar.radio", nowMs = 1_000L)
        coordinator.onRadioSnapshotChanged(
            generation = 1L,
            snapshot = JancarRadioClient.RadioSnapshot(freqRaw = 100_300),
            nowMs = 1_001L
        )

        assertEquals(listOf("com.jancar.radio"), callbacks.readyPackages)
        assertEquals(1, callbacks.refreshRequests)
    }

    private fun coordinator(
        callbacks: RecordingCallbacks,
        source: Int = NO_MEDIA_SOURCE,
        isCurrentGeneration: (Long) -> Boolean = { true }
    ): MusicNativeSourceCoordinator = MusicNativeSourceCoordinator(
        scopeProvider = { CoroutineScope(SupervisorJob()) },
        isCurrentGeneration = isCurrentGeneration,
        mediaSource = MutableStateFlow(source),
        radioSnapshot = MutableStateFlow(JancarRadioClient.RadioSnapshot()),
        bluetoothSnapshot = MutableStateFlow(JancarBluetoothClient.BtSnapshot()),
        isRadioSource = { it == RADIO_SOURCE },
        isNoMediaSource = { it == NO_MEDIA_SOURCE },
        isBluetoothMusicSource = { it == BLUETOOTH_SOURCE },
        isNativeRadioPackage = { it == "com.jancar.radio" },
        onStateRefreshRequested = { callbacks.refreshRequests++ },
        onNativeRadioReady = { callbacks.readyPackages += it },
        onNativeRadioContinuityRequired = { _, _ -> callbacks.continuityRequests++; false },
        onDiagnostic = {}
    )

    private class RecordingCallbacks {
        var refreshRequests = 0
        var continuityRequests = 0
        val readyPackages = mutableListOf<String>()
    }

    private companion object {
        const val NO_MEDIA_SOURCE = 0
        const val RADIO_SOURCE = 1
        const val BLUETOOTH_SOURCE = 2
    }
}
