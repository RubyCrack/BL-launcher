package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicManager.MusicState
import com.ruben.launcherruby.features.music.policy.playbackIdentity

internal class HomeMusicStateCoordinator(
    private val output: Output
) {

    data class Output(
        val updateText: (MusicState) -> Unit,
        val updateControls: (MusicState) -> Unit,
        val updateNativeRadio: (MusicState) -> Unit,
        val manageRadioWave: (MusicState) -> Unit,
        val hideRadioWave: () -> Unit,
        val updateAppIcon: (MusicState) -> Unit,
        val updateProgress: (MusicState) -> Unit,
        val updateAnimatedBackground: () -> Unit,
        val updateModes: (MusicState) -> Unit,
        val updateVinyl: (MusicState) -> Unit,
        val updateCruisePanel: (MusicState) -> Unit,
        val recordControlsLayout: (MusicState) -> Unit
    )

    var currentState: MusicState? = null
        private set

    var lastTimestampMs: Long = 0L
        private set

    private var lastPresentation: MusicState? = null
    private var lastRadioWaveAllowed: Boolean? = null

    fun invalidatePresentation() { lastPresentation = null }

    fun onMusicStateChanged(
        state: MusicState,
        timestampMs: Long,
        allowRadioWave: Boolean
    ) {
        val previous = currentState
        if (previous == null || previous.playbackIdentity() != state.playbackIdentity() ||
            previous.posicion != state.posicion || previous.playbackStatus != state.playbackStatus ||
            previous.playbackSpeed != state.playbackSpeed || previous.positionUpdatedAtMs != state.positionUpdatedAtMs
        ) lastTimestampMs = timestampMs
        currentState = state

        val presentation = state.copy(posicion = 0L, positionUpdatedAtMs = 0L, playbackSpeed = 0f)
        val presentationChanged = presentation != lastPresentation
        val timingChanged = previous != state
        if (presentationChanged) {
            output.updateText(state)
            output.updateControls(state)
            output.updateNativeRadio(state)
        }
        if (presentationChanged || allowRadioWave != lastRadioWaveAllowed) {
            if (allowRadioWave) output.manageRadioWave(state) else output.hideRadioWave()
        }
        // The icon owner deduplicates packages and retries failed loads on later states.
        if (presentationChanged || timingChanged) output.updateAppIcon(state)
        if (presentationChanged || timingChanged) output.updateProgress(state)
        if (presentationChanged) {
            output.updateAnimatedBackground()
            output.updateModes(state)
        }
        if (presentationChanged || timingChanged) output.updateVinyl(state)
        if (presentationChanged) {
            output.updateCruisePanel(state)
            output.recordControlsLayout(state)
        }
        lastPresentation = presentation
        lastRadioWaveAllowed = allowRadioWave
    }
}
