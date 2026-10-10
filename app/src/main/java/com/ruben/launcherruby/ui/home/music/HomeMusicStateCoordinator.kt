package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicManager.MusicState
import com.ruben.launcherruby.features.music.policy.playbackIdentity

internal class HomeMusicStateCoordinator(
    private val output: Output
) {

    data class Output(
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

        output.updateControls(state)
        output.updateNativeRadio(state)
        if (allowRadioWave) {
            output.manageRadioWave(state)
        } else {
            output.hideRadioWave()
        }
        output.updateAppIcon(state)
        output.updateProgress(state)
        output.updateAnimatedBackground()
        output.updateModes(state)
        output.updateVinyl(state)
        output.updateCruisePanel(state)
        output.recordControlsLayout(state)
    }
}
