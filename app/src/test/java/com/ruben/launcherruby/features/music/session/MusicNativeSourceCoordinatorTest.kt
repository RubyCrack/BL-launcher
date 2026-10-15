package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicNativeSourceCoordinatorTest {

    @Test fun radioDiagnosticTimestampsDoNotRefreshMusicButTuningAndSeekingDo() {
        val callbacks = RecordingCallbacks()
        val coordinator = coordinator(callbacks, source = RADIO_SOURCE)
        val station = JancarRadioClient.RadioSnapshot(freqRaw = 95_450, lastSampleAtMs = 100L)
        coordinator.onRadioSnapshotChanged(1L, station, 100L)
        coordinator.onRadioSnapshotChanged(1L, station.copy(lastSampleAtMs = 200L, lastEvent = "poll"), 200L)
        assertEquals(1, callbacks.refreshRequests)
        coordinator.onRadioSnapshotChanged(1L, station.copy(seeking = true), 300L)
        coordinator.onRadioSnapshotChanged(1L, station.copy(freqRaw = 95_500), 400L)
        assertEquals(3, callbacks.refreshRequests)
    }

    @Test fun repeatedSourceValueDoesNotRefreshAgain() {
        val callbacks = RecordingCallbacks()
        val coordinator = coordinator(callbacks)
        coordinator.onMediaSourceChanged(1L, RADIO_SOURCE)
        coordinator.onMediaSourceChanged(1L, RADIO_SOURCE)
        assertEquals(1, callbacks.refreshRequests)
        assertEquals(listOf(RADIO_SOURCE), callbacks.sources)
    }

    @Test fun sourceTransitionReselectsButMetadataDoesNot() {
        val callbacks = RecordingCallbacks()
        val coordinator = coordinator(callbacks, source = BLUETOOTH_SOURCE)
        coordinator.onMediaSourceChanged(1L, BLUETOOTH_SOURCE)
        coordinator.onBluetoothSnapshotChanged(1L)
        coordinator.onMediaSourceChanged(1L, RADIO_SOURCE)
        coordinator.onRadioSnapshotChanged(1L, JancarRadioClient.RadioSnapshot(), 1_000L)
        assertEquals(listOf(BLUETOOTH_SOURCE, RADIO_SOURCE), callbacks.sources)
    }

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
        assertEquals(emptyList<Int>(), callbacks.sources)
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
        onDiagnostic = {},
        onSourceChanged = { callbacks.sources += it },
        nowMs = { 1_000L }
    )

    private class RecordingCallbacks {
        var refreshRequests = 0
        var continuityRequests = 0
        val sources = mutableListOf<Int>()
        val readyPackages = mutableListOf<String>()
    }

    private companion object {
        const val NO_MEDIA_SOURCE = 0
        const val RADIO_SOURCE = 1
        const val BLUETOOTH_SOURCE = 2
    }
}
