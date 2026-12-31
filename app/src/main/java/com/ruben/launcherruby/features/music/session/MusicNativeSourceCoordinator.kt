package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Owns OEM source observers while MusicManager keeps session and UI policy. */
internal class MusicNativeSourceCoordinator(
    private val scopeProvider: () -> CoroutineScope,
    private val isCurrentGeneration: (Long) -> Boolean,
    private val mediaSource: StateFlow<Int> = JancarMediaSourceClient.source,
    private val mediaMetadata: () -> StateFlow<JancarMediaSourceClient.MediaMetadataSnapshot> = { JancarMediaSourceClient.metadata },
    private val radioSnapshot: StateFlow<JancarRadioClient.RadioSnapshot> = JancarRadioClient.snapshot,
    private val bluetoothSnapshot: StateFlow<JancarBluetoothClient.BtSnapshot> = JancarBluetoothClient.snapshot,
    private val isRadioSource: (Int) -> Boolean = JancarMediaSourceClient::isRadioSource,
    private val isNoMediaSource: (Int) -> Boolean = JancarMediaSourceClient::isNoMediaSource,
    private val isBluetoothMusicSource: (Int) -> Boolean = JancarMediaSourceClient::isBluetoothMusicSource,
    private val isNativeRadioPackage: (String) -> Boolean,
    private val onStateRefreshRequested: () -> Unit,
    private val onNativeRadioReady: (String) -> Unit,
    private val onNativeRadioContinuityRequired: suspend (String, Int) -> Boolean,
    private val onDiagnostic: (String) -> Unit,
    private val onSourceChanged: (Int) -> Unit = {},
    private val nowMs: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val powerState: StateFlow<McuState> = JancarMcuEventMonitor.state,
    private val onPowerSessionInvalidated: () -> Unit = {},
    private val onCallActive: () -> Unit = {},
    private val sourceSnapshot: StateFlow<JancarMediaSourceClient.MediaSourceSnapshot>? = null
) {
    private val autoReturnGate = NativeRadioAutoReturnGate(AUTO_RETURN_WINDOW_MS)
    private var lastCallActive = false
    private var powerJob: Job? = null
    private val powerLock = Any()
    private var observedPower = powerState.value
    private var sourceJob: Job? = null
    private var radioJob: Job? = null
    private var bluetoothJob: Job? = null
    private var metadataJob: Job? = null
    private var continuityJob: Job? = null
    private var observerGeneration: Long? = null
    private var homeForeground = false
    private var lastSource: Int? = null
    private var lastRadioSnapshot: JancarRadioClient.RadioSnapshot? = null

    fun start(generation: Long) {
        stopCollectors()
        observerGeneration = generation
        powerSessionRevision()
        powerJob = scopeProvider().launch(DispatcherProvider.main) {
            powerState.collect { if (isCurrentGeneration(generation)) powerSessionRevision() }
        }
        sourceJob = scopeProvider().launch(DispatcherProvider.main) {
            val samples = sourceSnapshot
            if (samples == null) {
                mediaSource.collect { source -> onMediaSourceChanged(generation, source) }
            } else {
                combine(mediaSource, samples) { source, sample -> source to sample }
                    .collect { (source, sample) ->
                        if (source != sample.source || !isCurrentGeneration(generation)) return@collect
                        if (lastSource != source) onMediaSourceChanged(generation, source)
                        // Tras STR o reconexión puede renovarse la muestra sin cambiar el identificador.
                        else if (isNoMediaSource(source) || isRadioSource(source)) evaluateContinuity(source)
                    }
            }
        }
        radioJob = scopeProvider().launch(DispatcherProvider.main) {
            combine(mediaSource, radioSnapshot) { source, snapshot -> source to snapshot }
                .distinctUntilChanged()
                .collect { (source, snapshot) -> onRadioSnapshotChanged(generation, source, snapshot) }
        }
        metadataJob = scopeProvider().launch(DispatcherProvider.main) {
            mediaMetadata().collect {
                if (isCurrentGeneration(generation) && mediaSource.value == MediaSourceCatalog.SOURCE_MUSIC)
                    onStateRefreshRequested()
            }
        }
        bluetoothJob = scopeProvider().launch(DispatcherProvider.main) {
            bluetoothSnapshot
                .map { snapshot ->
                    BluetoothMusicSignal(
                        connected = snapshot.a2dpConnected,
                        title = snapshot.musicTitle,
                        artist = snapshot.musicArtist,
                        album = snapshot.musicAlbum,
                        durationMs = snapshot.musicDurationMs,
                        callActive = snapshot.isCallActive
                    )
                }
                .distinctUntilChanged()
                .collect { signal -> onBluetoothSnapshotChanged(generation, signal.callActive) }
        }
    }

    fun automaticPlaybackBlocked(nativeRadioLaunch: Boolean = false): Boolean =
        (!nativeRadioLaunch && isRadioSource(mediaSource.value)) ||
            bluetoothSnapshot.value.isCallActive

    fun supersedesAutoResume(launchSource: Int?, source: Int = mediaSource.value): Boolean =
        source != launchSource && when (source) {
            MediaSourceCatalog.SOURCE_BT_MUSIC, MediaSourceCatalog.SOURCE_AUX,
            MediaSourceCatalog.SOURCE_VIDEO, MediaSourceCatalog.SOURCE_DVD -> true
            else -> false
        }

    fun stop() {
        stopCollectors()
        autoReturnGate.clear()
        homeForeground = false
    }

    /** Read live state too: StateFlow may conflate a complete OFF/ON cycle. */
    fun powerSessionRevision(): Long? {
        val (current, invalidated) = synchronized(powerLock) {
            val live = powerState.value
            val changed = live.powerRevision != observedPower.powerRevision ||
                (!live.powerAwake && observedPower.powerAwake)
            observedPower = live
            live to changed
        }
        if (invalidated) {
            continuityJob?.cancel()
            autoReturnGate.clear()
            NativeRadioContinuityProcess.clear()
            onPowerSessionInvalidated()
        }
        return current.powerRevision.takeIf { current.powerAwake }
    }

    fun onHomeForegroundChanged(foreground: Boolean) {
        homeForeground = foreground
        if (!foreground) continuityJob?.cancel()
        if (foreground) evaluateContinuity(mediaSource.value)
    }

    fun recordNativeRadioLaunch(packageName: String, nowMs: Long) {
        if (powerSessionRevision() == null) return
        continuityJob?.cancel()
        if (!NativeRadioContinuityProcess.recordLaunch(
                packageName = packageName,
                launched = true,
                route = "music_manager",
                nowMs = nowMs
            )
        ) return
        evaluateContinuity(mediaSource.value)
    }

    fun armNativeRadioAutoReturn(packageName: String, nowMs: Long): Boolean {
        if (powerSessionRevision() == null) return false
        val armed = autoReturnGate.arm(packageName, isNativeRadioPackage(packageName), nowMs)
        if (!armed) return false
        onDiagnostic("RADIO_AUTO_RETURN_ARMED package=$packageName elapsedMs=$nowMs")
        consumeNativeRadioAutoReturn(mediaSource.value, radioSnapshot.value, nowMs)
        return true
    }

    fun cancelNativeRadioAutoReturn() {
        autoReturnGate.clear()
    }

    internal fun onMediaSourceChanged(generation: Long, source: Int) {
        if (!isCurrentGeneration(generation) || lastSource == source) return
        lastSource = source
        onSourceChanged(source)
        if (!isRadioSource(source) && !isNoMediaSource(source)) continuityJob?.cancel()
        evaluateContinuity(source)
        onStateRefreshRequested()
    }

    internal fun onRadioSnapshotChanged(
        generation: Long,
        snapshot: JancarRadioClient.RadioSnapshot,
        nowMs: Long = this.nowMs()
    ) = onRadioSnapshotChanged(generation, mediaSource.value, snapshot, nowMs)

    internal fun onBluetoothSnapshotChanged(
        generation: Long,
        callActive: Boolean = bluetoothSnapshot.value.isCallActive
    ) {
        if (!isCurrentGeneration(generation)) return
        val callStarted = callActive && !lastCallActive
        lastCallActive = callActive
        if (callStarted) {
            continuityJob?.cancel()
            NativeRadioContinuityProcess.clear()
            onCallActive()
        }
        if (isBluetoothMusicSource(mediaSource.value)) {
            onStateRefreshRequested()
        }
    }

    private fun onRadioSnapshotChanged(
        generation: Long?,
        source: Int,
        snapshot: JancarRadioClient.RadioSnapshot,
        nowMs: Long = this.nowMs()
    ) {
        if (generation != null && !isCurrentGeneration(generation)) return
        consumeNativeRadioAutoReturn(source, snapshot, nowMs)
        val changed = lastRadioSnapshot?.samePresentationAs(snapshot) != true
        lastRadioSnapshot = snapshot
        if (isRadioSource(source) && changed) onStateRefreshRequested()
    }

    private fun consumeNativeRadioAutoReturn(
        source: Int,
        snapshot: JancarRadioClient.RadioSnapshot,
        nowMs: Long
    ) {
        if (powerSessionRevision() == null) return
        autoReturnGate.consumeIfReady(
            radioSourceActive = isRadioSource(source),
            frequencyKnown = snapshot.hasKnownFrequency,
            nowMs = nowMs
        )?.let { ready ->
            onDiagnostic(
                "RADIO_READY package=${ready.packageName} source=RADIO freqRaw=${snapshot.freqRaw} " +
                    "band=${snapshot.band} station=${snapshot.stationName.ifBlank { "--" }} " +
                    "pendingAgeMs=${ready.ageMs} elapsedMs=$nowMs"
            )
            onNativeRadioReady(ready.packageName)
        }
    }

    private fun sourceConfirmed(source: Int, revision: Long): Boolean {
        val sample = sourceSnapshot?.value ?: return true
        return sample.source == source && sample.isCurrent(nowMs(), revision)
    }

    private fun evaluateContinuity(source: Int) {
        if (automaticPlaybackBlocked(nativeRadioLaunch = true)) {
            continuityJob?.cancel()
            NativeRadioContinuityProcess.clear()
            return
        }
        val powerRevision = powerSessionRevision() ?: return
        if (!sourceConfirmed(source, powerRevision)) {
            continuityJob?.cancel()
            return
        }
        val generation = observerGeneration ?: return
        if (!isCurrentGeneration(generation)) return
        val nowMs = nowMs()
        val recovery = NativeRadioContinuityProcess.evaluate(
            homeForeground = homeForeground,
            radioActive = isRadioSource(source),
            noMediaActive = isNoMediaSource(source),
            nowMs = nowMs
        ) ?: run {
            if (homeForeground && isNoMediaSource(source) && continuityJob?.isActive != true) {
                NativeRadioContinuityProcess.recheckDelayMs(nowMs)?.let { scheduleContinuityRecheck(generation, it) }
            }
            return
        }
        val frequency = radioSnapshot.value.freqRaw
        onDiagnostic(
            "IRADIO_CONTINUITY_TRIGGER package=${recovery.packageName} freq=$frequency " +
                "ageMs=${recovery.ageMs} attempt=${recovery.attempt} elapsedMs=$nowMs"
        )
        // El backend OEM cambia a IO internamente; volver a Main antes de refrescar
        // la caché de perfil mantiene el mismo hilo que las callbacks MediaSession.
        continuityJob?.cancel()
        val job = scopeProvider().launch(DispatcherProvider.main) {
            var reopened = false
            var attempted = false
            try {
                if (automaticPlaybackBlocked(nativeRadioLaunch = true) || powerSessionRevision() != powerRevision || !homeForeground || !isCurrentGeneration(generation) ||
                    !isNoMediaSource(mediaSource.value) || !sourceConfirmed(source, powerRevision) ||
                    !NativeRadioContinuityProcess.isCurrent(recovery)) return@launch
                attempted = true
                reopened = onNativeRadioContinuityRequired(recovery.packageName, frequency)
                onDiagnostic("IRADIO_CONTINUITY_RESULT package=${recovery.packageName} reopened=$reopened attempt=${recovery.attempt}")
                if (reopened && powerSessionRevision() == powerRevision && isCurrentGeneration(generation)) onStateRefreshRequested()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onDiagnostic("IRADIO_CONTINUITY_FAILURE type=${error.javaClass.simpleName} attempt=${recovery.attempt}")
            } finally {
                if (attempted) {
                    NativeRadioContinuityProcess.completed(recovery, reopened, this@MusicNativeSourceCoordinator.nowMs())?.let {
                        if (!automaticPlaybackBlocked(nativeRadioLaunch = true) && powerSessionRevision() == powerRevision && homeForeground && observerGeneration == generation && isCurrentGeneration(generation) &&
                            isNoMediaSource(mediaSource.value)) scheduleContinuityRecheck(generation, it)
                    }
                }
            }
        }
        job.invokeOnCompletion { NativeRadioContinuityProcess.abandon(recovery) }
        continuityJob = job
    }

    private fun scheduleContinuityRecheck(generation: Long, delayMs: Long) {
        continuityJob?.cancel()
        continuityJob = scopeProvider().launch(DispatcherProvider.main) {
            delay(delayMs)
            if (homeForeground && observerGeneration == generation && isCurrentGeneration(generation)) {
                evaluateContinuity(mediaSource.value)
            }
        }
    }

    private fun stopCollectors() {
        lastCallActive = false
        powerJob?.cancel()
        powerJob = null
        observerGeneration = null
        continuityJob?.cancel()
        continuityJob = null
        lastSource = null
        lastRadioSnapshot = null
        sourceJob?.cancel()
        sourceJob = null
        radioJob?.cancel()
        radioJob = null
        bluetoothJob?.cancel()
        bluetoothJob = null
        metadataJob?.cancel()
        metadataJob = null
    }

    private data class BluetoothMusicSignal(
        val connected: Boolean?,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val callActive: Boolean
    )

    private companion object {
        const val AUTO_RETURN_WINDOW_MS = 30_000L
    }
}
