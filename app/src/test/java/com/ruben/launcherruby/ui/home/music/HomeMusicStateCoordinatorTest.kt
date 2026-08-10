package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HomeMusicStateCoordinatorTest {

    private val state = MusicManager.MusicState(titulo = "Track", reproduciendo = true)

    @Test
    fun stateIsPublishedBeforeCallbacksRunInLegacyOrder() {
        val events = mutableListOf<String>()
        lateinit var coordinator: HomeMusicStateCoordinator
        coordinator = HomeMusicStateCoordinator(output(events) {
            assertSame(state, coordinator.currentState)
            assertEquals(42L, coordinator.lastTimestampMs)
        })
        coordinator.onMusicStateChanged(state, 42L, allowRadioWave = true)
        assertEquals(
            listOf(
                "controls", "nativeRadio", "wave", "icon", "progress", "background",
                "modes", "glow", "vinyl", "cruise", "diagnostic"
            ),
            events
        )
    }

    @Test
    fun deniedRadioWaveBudgetHidesInsteadOfManaging() {
        val events = mutableListOf<String>()
        HomeMusicStateCoordinator(output(events))
            .onMusicStateChanged(state, 7L, allowRadioWave = false)
        assertEquals("waveHidden", events[2])
    }

    @Test
    fun repeatedPausedStatesAreDeliveredWithoutDeduplication() {
        val events = mutableListOf<String>()
        val coordinator = HomeMusicStateCoordinator(output(events))
        val paused = state.copy(reproduciendo = false)
        coordinator.onMusicStateChanged(paused, 10L, allowRadioWave = true)
        coordinator.onMusicStateChanged(paused, 11L, allowRadioWave = true)
        assertEquals(22, events.size)
        assertSame(paused, coordinator.currentState)
        assertEquals(11L, coordinator.lastTimestampMs)
    }

    private fun output(
        events: MutableList<String>,
        assertPublished: () -> Unit = {}
    ) = HomeMusicStateCoordinator.Output(
        updateControls = { events += "controls"; assertPublished() },
        updateNativeRadio = { events += "nativeRadio" },
        manageRadioWave = { events += "wave" },
        hideRadioWave = { events += "waveHidden" },
        updateAppIcon = { events += "icon" },
        updateProgress = { events += "progress" },
        updateAnimatedBackground = { events += "background" },
        updateModes = { events += "modes" },
        updateGlow = { events += "glow" },
        updateVinyl = { events += "vinyl" },
        updateCruisePanel = { events += "cruise" },
        recordControlsLayout = { events += "diagnostic" }
    )
}
